package com.filemind.smartmanager.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Random
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class VaultTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun bytes(n: Int) = ByteArray(n).also { Random(42).nextBytes(it) }
    private fun enc(k: SecretKey, d: ByteArray) = VaultCrypto.encryptBytes(k, d)

    @Test fun roundTripSmallEmptyAndMultiChunk() {
        val k = newKey()
        for (n in listOf(0, 1, 65535, 65536, 65537, 200_000)) {
            val d = bytes(n)
            assertArrayEquals("size $n", d, VaultCrypto.decryptBytes(k, enc(k, d)))
        }
    }

    @Test fun ciphertextDoesNotContainThePlaintext() {
        val k = newKey(); val d = "سر شخصي جداً - top secret".toByteArray()
        assertFalse(String(enc(k, d), Charsets.ISO_8859_1).contains("top secret"))
    }

    @Test fun wrongKeyFails() {
        val c = enc(newKey(), bytes(1000))
        try { VaultCrypto.decryptBytes(newKey(), c); fail() } catch (e: IOException) { }
    }

    @Test fun tamperingIsDetected() {
        val k = newKey(); val c = enc(k, bytes(100_000))
        c[c.size / 2] = (c[c.size / 2].toInt() xor 1).toByte()
        try { VaultCrypto.decryptBytes(k, c); fail() } catch (e: IOException) { }
    }

    @Test fun truncationIsDetected() {
        val k = newKey(); val c = enc(k, bytes(200_000))
        try { VaultCrypto.decryptBytes(k, c.copyOf(c.size - 20)); fail() } catch (e: IOException) { } catch (e: java.io.EOFException) { }
        // cutting exactly at a chunk boundary (dropping the final marker) must fail too
        val noFinal = c.copyOf(c.size - (4 + 16))
        try { VaultCrypto.decryptBytes(k, noFinal); fail() } catch (e: IOException) { }
    }

    @Test fun notAVaultFile() {
        try { VaultCrypto.decryptBytes(newKey(), "hello world, not encrypted".toByteArray()); fail() } catch (e: IOException) { }
    }

    @Test fun storeAddListOpenRemove() {
        val k = newKey(); val dir = File(tmp.root, "vault")
        val s = VaultStore(dir, k)
        val data = bytes(150_000)
        val item = s.add("صورة\tسرية.jpg", "/x/a.jpg", ByteArrayInputStream(data), 123L)
        assertEquals(data.size.toLong(), item.size)
        // a fresh store with the same key sees it (index persisted and encrypted)
        val again = VaultStore(dir, k).list().single()
        assertEquals("صورة سرية.jpg", again.name)
        val out = ByteArrayOutputStream(); VaultStore(dir, k).open(again, out)
        assertArrayEquals(data, out.toByteArray())
        // nothing readable on disk
        val needle = String("سرية".toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)
        assertTrue(dir.listFiles().orEmpty().none { f -> String(f.readBytes(), Charsets.ISO_8859_1).contains(needle) })
        s.remove(again)
        assertTrue(VaultStore(dir, k).list().isEmpty())
        assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".vlt") })
    }

    @Test fun failedAddLeavesNothingBehind() {
        val k = newKey(); val dir = File(tmp.root, "vault"); val s = VaultStore(dir, k)
        val bad = object : java.io.InputStream() { override fun read(): Int = throw IOException("disk error") }
        try { s.add("a", "/a", bad, 1L); fail() } catch (e: IOException) { }
        assertTrue(s.list().isEmpty()); assertTrue(dir.listFiles().orEmpty().none { it.name.contains(".vlt") })
    }

    @Test fun wrongKeyCannotReadTheIndex() {
        val dir = File(tmp.root, "vault"); VaultStore(dir, newKey()).add("a", "/a", ByteArrayInputStream(bytes(10)), 1L)
        try { VaultStore(dir, newKey()).list(); fail() } catch (e: IOException) { }
    }
}
