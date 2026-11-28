package com.filemind.smartmanager.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The vault's data key is random, stored only in WRAPPED form (encrypted by a hardware-backed Android Keystore key that never leaves
 * the device). Opening the vault screen additionally requires the fingerprint / device lock (see Biometrics).
 */
object VaultKeys {
    private const val ALIAS = "filemind_vault_master"
    @Volatile private var cached: SecretKey? = null

    fun dataKey(ctx: Context): SecretKey = cached ?: synchronized(this) { cached ?: load(ctx).also { cached = it } }

    private fun load(ctx: Context): SecretKey {
        val dir = File(ctx.filesDir, "vault").apply { mkdirs() }
        val f = File(dir, "key.bin")
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!ks.containsAlias(ALIAS)) {
            val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            g.init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build()
            )
            g.generateKey()
        }
        val master = ks.getKey(ALIAS, null) as SecretKey
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        if (f.exists()) {
            val b = f.readBytes(); val ivLen = b[0].toInt() and 0xFF
            c.init(Cipher.DECRYPT_MODE, master, GCMParameterSpec(128, b, 1, ivLen))
            return SecretKeySpec(c.doFinal(b, 1 + ivLen, b.size - 1 - ivLen), "AES")
        }
        val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
        c.init(Cipher.ENCRYPT_MODE, master)
        val iv = c.iv; val ct = c.doFinal(raw)
        f.writeBytes(byteArrayOf(iv.size.toByte()) + iv + ct)
        return SecretKeySpec(raw, "AES")
    }
}
