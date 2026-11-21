package com.filemind.smartmanager.core

import java.io.File

/**
 * Recycle bin for the direct storage explorer. Each deleted item is MOVED (a rename on the same volume, so it is instant and
 * nothing is copied) into <trashRoot>/<timestamp>/ together with a small ".origin" file that remembers where it came from.
 * If the move is not possible the caller deletes nothing.
 */
object FileTrash {
    class Entry(val dir: File, val stored: File, val originalPath: String, val trashedMs: Long)

    private const val META = ".origin"

    fun trash(trashRoot: File, file: File, now: Long): Boolean {
        if (!file.exists()) return false
        return try {
            var batch = File(trashRoot, now.toString()); var n = 0
            while (batch.exists()) { n++; batch = File(trashRoot, "$now-$n") }
            if (!batch.mkdirs()) return false
            File(batch, META).writeText(file.absolutePath + "\n" + now)
            if (file.renameTo(File(batch, file.name))) true
            else { File(batch, META).delete(); batch.delete(); false }
        } catch (e: Exception) { false }
    }

    fun list(trashRoot: File): List<Entry> = trashRoot.listFiles().orEmpty().filter { it.isDirectory }.mapNotNull { b ->
        val stored = b.listFiles().orEmpty().firstOrNull { it.name != META } ?: return@mapNotNull null
        val lines = runCatching { File(b, META).readText().lines() }.getOrDefault(emptyList())
        val orig = lines.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        Entry(b, stored, orig, lines.getOrNull(1)?.toLongOrNull() ?: b.lastModified())
    }.sortedByDescending { it.trashedMs }

    /** Moves the item back. If the original name is taken a "(استرجاع n)" name is used; nothing is ever overwritten. Returns the restored file or null. */
    fun restore(e: Entry): File? {
        val orig = File(e.originalPath)
        val parent = orig.parentFile ?: return null
        if (!parent.isDirectory && !parent.mkdirs()) return null
        var target = orig; var n = 1
        while (target.exists()) target = File(parent, uniqueName(orig.name, n++))
        return if (e.stored.renameTo(target)) { File(e.dir, META).delete(); e.dir.delete(); target } else null
    }

    fun uniqueName(name: String, n: Int): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(0, dot) + " (استرجاع $n)" + name.substring(dot) else "$name (استرجاع $n)"
    }

    fun deleteForever(e: Entry): Boolean = e.dir.deleteRecursively()

    fun purge(trashRoot: File, olderThanMs: Long, now: Long): Int =
        list(trashRoot).filter { now - it.trashedMs > olderThanMs }.count { deleteForever(it) }
}
