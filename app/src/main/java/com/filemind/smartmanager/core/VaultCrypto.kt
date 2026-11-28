package com.filemind.smartmanager.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Streaming authenticated encryption for the private vault (AES-256-GCM, 64 KB chunks).
 * Format: "FMV"+version, 12-byte random base IV, then [int length][ciphertext+tag] per chunk, then one empty "final" chunk.
 * Every chunk has its own IV (base IV xor chunk counter) and the final chunk is authenticated separately, so tampering,
 * reordering AND truncation are all detected, and a multi-GB video never has to fit in memory.
 */
object VaultCrypto {
    private val MAGIC = byteArrayOf(0x46, 0x4D, 0x56, 0x01)
    private const val CHUNK = 64 * 1024
    private const val IV_LEN = 12
    private const val TAG_BITS = 128

    private fun ivFor(base: ByteArray, index: Long): ByteArray {
        val iv = base.copyOf()
        for (i in 0 until 8) iv[IV_LEN - 1 - i] = (iv[IV_LEN - 1 - i].toInt() xor ((index ushr (8 * i)) and 0xFF).toInt()).toByte()
        return iv
    }

    private fun fill(input: InputStream, buf: ByteArray): Int {
        var n = 0
        while (n < buf.size) { val r = input.read(buf, n, buf.size - n); if (r < 0) break; n += r }
        return n
    }

    private fun crypt(mode: Int, key: SecretKey, base: ByteArray, index: Long, last: Int, data: ByteArray, len: Int): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(mode, key, GCMParameterSpec(TAG_BITS, ivFor(base, index)))
        c.updateAAD(byteArrayOf(last.toByte()))
        return c.doFinal(data, 0, len)
    }

    /** Encrypts [input] to [output]; returns the number of plaintext bytes. */
    fun encrypt(key: SecretKey, input: InputStream, output: OutputStream): Long {
        val base = ByteArray(IV_LEN).also { SecureRandom().nextBytes(it) }
        val out = DataOutputStream(output)
        out.write(MAGIC); out.write(base)
        val buf = ByteArray(CHUNK)
        var index = 0L; var total = 0L
        while (true) {
            val n = fill(input, buf)
            if (n == 0) break
            val ct = crypt(Cipher.ENCRYPT_MODE, key, base, index, 0, buf, n)
            out.writeInt(ct.size); out.write(ct)
            index++; total += n
            if (n < CHUNK) break
        }
        val fin = crypt(Cipher.ENCRYPT_MODE, key, base, index, 1, ByteArray(0), 0)
        out.writeInt(fin.size); out.write(fin)
        out.flush()
        return total
    }

    /** Decrypts to [output]; returns the number of plaintext bytes. Throws [IOException] if the data is not a vault file, was modified or is truncated. */
    fun decrypt(key: SecretKey, input: InputStream, output: OutputStream): Long {
        val inp = DataInputStream(input)
        val magic = ByteArray(MAGIC.size)
        try { inp.readFully(magic) } catch (e: IOException) { throw IOException("ليس ملف خزنة", e) }
        if (!magic.contentEquals(MAGIC)) throw IOException("ليس ملف خزنة")
        val base = ByteArray(IV_LEN); inp.readFully(base)
        var index = 0L; var total = 0L
        while (true) {
            val len = inp.readInt()
            if (len < TAG_BITS / 8 || len > CHUNK + TAG_BITS / 8) throw IOException("ملف الخزنة تالف")
            val ct = ByteArray(len); inp.readFully(ct)
            val plain = try { crypt(Cipher.DECRYPT_MODE, key, base, index, 0, ct, len) } catch (e: AEADBadTagException) {
                val fin = try { crypt(Cipher.DECRYPT_MODE, key, base, index, 1, ct, len) } catch (e2: Exception) { throw IOException("ملف الخزنة تالف أو عُدّل", e2) }
                if (fin.isNotEmpty()) throw IOException("ملف الخزنة تالف")
                return total
            }
            output.write(plain); total += plain.size; index++
        }
    }

    fun encryptBytes(key: SecretKey, data: ByteArray): ByteArray = ByteArrayOutputStream().also { encrypt(key, ByteArrayInputStream(data), it) }.toByteArray()
    fun decryptBytes(key: SecretKey, data: ByteArray): ByteArray = ByteArrayOutputStream().also { decrypt(key, ByteArrayInputStream(data), it) }.toByteArray()
}
