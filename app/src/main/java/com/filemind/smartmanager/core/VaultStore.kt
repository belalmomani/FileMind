package com.filemind.smartmanager.core

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import javax.crypto.SecretKey

/** Encrypted files + an encrypted index (names stay secret too). Original files are never touched here: the caller deletes them only after [add] succeeded. */
class VaultStore(private val dir: File, private val key: SecretKey) {
    data class Item(val id: String, val name: String, val size: Long, val addedMs: Long, val originalPath: String)

    private val indexFile = File(dir, "index.bin")
    private object NullOut : OutputStream() {
        override fun write(b: Int) {}
        override fun write(b: ByteArray, off: Int, len: Int) {}
    }

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
    private fun fileFor(id: String) = File(dir, "$id.vlt")

    @Synchronized fun list(): List<Item> {
        if (!indexFile.exists()) return emptyList()
        val text = try { String(VaultCrypto.decryptBytes(key, indexFile.readBytes()), Charsets.UTF_8) } catch (e: Exception) { throw IOException("فهرس الخزنة تالف أو مفتاحه مفقود", e) }
        return text.lines().mapNotNull { l ->
            val p = l.split('\t')
            if (p.size == 5) Item(p[0], p[1], p[2].toLongOrNull() ?: 0L, p[3].toLongOrNull() ?: 0L, p[4]) else null
        }
    }

    private fun save(items: List<Item>) {
        val text = items.joinToString("\n") { listOf(it.id, clean(it.name), it.size, it.addedMs, clean(it.originalPath)).joinToString("\t") }
        val tmp = File(dir, "index.tmp")
        tmp.writeBytes(VaultCrypto.encryptBytes(key, text.toByteArray(Charsets.UTF_8)))
        if (!tmp.renameTo(indexFile)) { indexFile.delete(); if (!tmp.renameTo(indexFile)) throw IOException("تعذر حفظ فهرس الخزنة") }
    }

    /** Encrypts [input], verifies the encrypted copy by decrypting it once, then records it. Throws (and leaves nothing behind) on any problem. */
    @Synchronized fun add(name: String, original: String, input: InputStream, now: Long): Item {
        dir.mkdirs()
        val id = UUID.randomUUID().toString().replace("-", "")
        val part = File(dir, "$id.vlt.part"); val fin = fileFor(id)
        val plain = try {
            val n = part.outputStream().buffered().use { VaultCrypto.encrypt(key, input, it) }
            val check = part.inputStream().buffered().use { VaultCrypto.decrypt(key, it, NullOut) }
            if (check != n) throw IOException("فشل التحقق من النسخة المشفّرة")
            if (!part.renameTo(fin)) throw IOException("تعذر حفظ ملف الخزنة")
            n
        } catch (e: Exception) { part.delete(); fin.delete(); throw e }
        val item = Item(id, clean(name), plain, now, clean(original))
        try { save(list() + item) } catch (e: Exception) { fin.delete(); throw e }
        return item
    }

    fun open(item: Item, output: OutputStream): Long = fileFor(item.id).inputStream().buffered().use { VaultCrypto.decrypt(key, it, output) }

    @Synchronized fun remove(item: Item) {
        val rest = list().filter { it.id != item.id }
        save(rest)
        fileFor(item.id).delete()
    }
}
