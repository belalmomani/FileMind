package com.filemind.smartmanager.core

import java.io.File

/**
 * Copy / move of files AND folders for the direct storage explorer (java.io, no SAF).
 * Files go through [FileTransfer] (temp file + size/hash check, source deleted only after verification).
 * Name clashes are never overwritten: the existing file is kept and counted as skipped.
 */
object FileTreeOps {
    data class Summary(val done: Int, val skipped: Int, val failed: Int, val notes: List<String>)

    /** [dir] is [folder] itself or lies inside it (canonical paths). */
    fun isInside(dir: File, folder: File): Boolean {
        val d = dir.canonicalPath; val f = folder.canonicalPath
        return d == f || d.startsWith(f + File.separator)
    }

    fun transfer(sources: List<File>, destDir: File, move: Boolean): Summary {
        var done = 0; var skipped = 0; var failed = 0
        val notes = ArrayList<String>()
        fun note(s: String) { if (notes.size < 5) notes += s }
        val ft = FileTransfer { ConflictDecision.KEEP_EXISTING }

        fun one(src: File, dir: File) {
            if (src.isDirectory) {
                if (isInside(dir, src)) { failed++; note("لا يمكن نقل أو نسخ المجلد «${src.name}» إلى داخله"); return }
                val target = File(dir, src.name)
                if (!target.isDirectory && !target.mkdirs()) { failed++; note("تعذر إنشاء المجلد «${target.name}»"); return }
                for (c in src.listFiles().orEmpty()) one(c, target)
                if (move && src.listFiles().orEmpty().isEmpty()) src.delete()   // only an empty folder is ever removed
            } else {
                for (r in ft.transfer(listOf(src), dir, move)) when (r.status) {
                    TransferStatus.DONE -> { done++; r.reason?.let { note("${r.source.name}: $it") } }
                    TransferStatus.SKIPPED, TransferStatus.CANCELLED -> skipped++
                    TransferStatus.FAILED -> { failed++; note("${r.source.name}: ${r.reason ?: "فشل"}") }
                }
            }
        }
        if (!destDir.isDirectory) return Summary(0, 0, sources.size, listOf("الوجهة ليست مجلداً"))
        for (s in sources) one(s, destDir)
        return Summary(done, skipped, failed, notes)
    }
}
