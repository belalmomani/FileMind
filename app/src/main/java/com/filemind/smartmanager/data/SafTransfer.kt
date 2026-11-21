package com.filemind.smartmanager.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.webkit.MimeTypeMap
import com.filemind.smartmanager.core.ConflictDecision
import com.filemind.smartmanager.core.ConflictRelation
import com.filemind.smartmanager.core.FileEntry
import com.filemind.smartmanager.core.TransferStatus
import java.io.IOException
import java.security.MessageDigest

data class UiConflict(
    val name: String, val oldSize: Long, val newSize: Long, val oldModified: Long?, val newModified: Long?,
    val oldLocation: String, val newLocation: String, val relation: ConflictRelation,
)
data class OpResult(val entry: FileEntry, val status: TransferStatus, val reason: String?, val newPath: String)

private data class Existing(val uri: Uri, val size: Long, val modified: Long?)

/**
 * Copy/move into a SAF folder. Replace = write temp doc → verify size+SHA-256 → delete old → rename temp.
 * NOT atomic (SAF gives no guarantee). If the final rename fails, the new copy is kept under a temp name — no data is lost.
 */
class SafTransfer(ctx: Context, private val ask: suspend (UiConflict) -> ConflictDecision, private val backupOnReplace: Boolean = false) {
    private val cr = ctx.contentResolver

    suspend fun run(sources: List<FileEntry>, destTree: Uri, move: Boolean): List<OpResult> =
        runInDir(sources, destTree, DocumentsContract.getTreeDocumentId(destTree), move)

    suspend fun runInDir(sources: List<FileEntry>, destTree: Uri, destId: String, move: Boolean, shouldStop: () -> Boolean = { false }, onResult: suspend (OpResult) -> Unit = {}): List<OpResult> {
        val destDir = DocumentsContract.buildDocumentUriUsingTree(destTree, destId)
        val out = ArrayList<OpResult>()
        val names = children(destTree, destId).toMutableMap()   // listed ONCE per run, kept in sync below (was: one full listing per file)
        for ((i, s) in sources.withIndex()) {
            if (shouldStop()) {
                sources.drop(i).forEach { out += OpResult(it, TransferStatus.CANCELLED, "أُوقفت العملية", "") }
                break
            }
            val r = one(s, destId, destDir, move, names)
            out += r
            onResult(r)
            if (r.status == TransferStatus.CANCELLED) {
                sources.drop(i + 1).forEach { out += OpResult(it, TransferStatus.CANCELLED, "أُلغيت العملية", "") }
                break
            }
        }
        return out
    }

    private fun children(tree: Uri, id: String): Map<String, Existing> {
        val m = HashMap<String, Existing>()
        val cols = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
        cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                m[c.getString(1) ?: continue] = Existing(DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)),
                    if (c.isNull(2)) 0 else c.getLong(2), if (c.isNull(3)) null else c.getLong(3))
            }
        }
        return m
    }

    private fun sha(uri: Uri): String {
        val md = MessageDigest.getInstance("SHA-256")
        (cr.openInputStream(uri) ?: throw IOException("تعذر فتح الملف")).use { s ->
            val b = ByteArray(64 * 1024)
            while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** The same physical file can be reached through different URIs (other tree grant, MediaStore). Compare authority + document id, never URI text. */
    private fun sameDocument(a: Uri, b: Uri): Boolean {
        if (a == b) return true
        if (a.authority != b.authority) return false
        return try { DocumentsContract.getDocumentId(a) == DocumentsContract.getDocumentId(b) } catch (e: Exception) { false }
    }

    private fun sizeOf(uri: Uri): Long =
        cr.query(uri, arrayOf(Document.COLUMN_SIZE), null, null, null)?.use { if (it.moveToFirst()) it.getLong(0) else -1 } ?: -1

    private fun mime(name: String) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

    private fun deleteAny(uri: Uri): Boolean = try {
        DocumentsContract.deleteDocument(cr, uri)
    } catch (e: Exception) { try { cr.delete(uri, null, null) > 0 } catch (e2: Exception) { false } }

    /**
     * Same-volume move without copying: one atomic rename done by the provider. Returns the new document URI, or null when it is not possible
     * (other volume/provider, media URI, missing permission...) — the caller then falls back to the verified copy + delete path.
     */
    private fun nativeMove(s: FileEntry, src: Uri, destDir: Uri): Uri? {
        if (s.parent.isEmpty() || src.authority != destDir.authority || !src.pathSegments.contains("tree")) return null
        return try {
            val parent = DocumentsContract.buildDocumentUriUsingTree(src, s.parent)
            DocumentsContract.moveDocument(cr, src, parent, destDir)
        } catch (e: Exception) { null }
    }

    private suspend fun one(s: FileEntry, destId: String, destDir: Uri, move: Boolean, names: MutableMap<String, Existing>): OpResult {
        val src = Uri.parse(s.path)
        val existing = names[s.name]
        if (existing != null && sameDocument(existing.uri, src)) return OpResult(s, TransferStatus.SKIPPED, "المصدر والوجهة هما الملف نفسه", s.path)
        if (existing != null) {
            if (s.parent.isNotEmpty() && existing.uri.toString().contains(Uri.encode(s.parent.trim('/') + "/" + s.name)) && src.authority == "media")
                return OpResult(s, TransferStatus.SKIPPED, "يبدو أن المصدر والوجهة هما الملف نفسه؛ لم يُنفَّذ شيء", s.path)
            val rel = try {
                if (existing.size != s.size) ConflictRelation.DIFFERENT_CONTENT
                else if (sha(existing.uri) == sha(src)) ConflictRelation.IDENTICAL_CONTENT else ConflictRelation.DIFFERENT_CONTENT
            } catch (e: Exception) { ConflictRelation.UNREADABLE }
            val d = ask(UiConflict(s.name, existing.size, s.size, existing.modified, s.modifiedMs, destId, s.parent, rel))
            if (d == ConflictDecision.KEEP_EXISTING) return OpResult(s, TransferStatus.SKIPPED, "تم الاحتفاظ بالملف الموجود", existing.uri.toString())
            if (d == ConflictDecision.CANCEL) return OpResult(s, TransferStatus.CANCELLED, null, "")
        }
        if (move && existing == null) nativeMove(s, src, destDir)?.let { moved ->
            names[s.name] = Existing(moved, s.size, s.modifiedMs)
            return OpResult(s, TransferStatus.DONE, "تم النقل مباشرة (بدون نسخ)", moved.toString())
        }
        var tmpDoc: Uri? = null; var oldDeleted = false
        return try {
            val tmpName = if (existing != null) ".${s.name}.filemind.tmp" else s.name
            val doc = DocumentsContract.createDocument(cr, destDir, mime(s.name), tmpName) ?: throw IOException("تعذر إنشاء الملف في الوجهة (صلاحيات؟)")
            tmpDoc = doc
            (cr.openInputStream(src) ?: throw IOException("تعذر قراءة المصدر")).use { i ->
                (cr.openOutputStream(doc, "w") ?: throw IOException("تعذر الكتابة في الوجهة")).use { o -> i.copyTo(o) }
            }
            if (sizeOf(doc) != s.size || sha(doc) != sha(src)) throw IOException("فشل التحقق من الملف المكتوب")
            var finalUri = doc
            if (existing != null) {
                if (backupOnReplace) {
                    // Old file is renamed aside (not deleted); if that fails nothing is replaced.
                    DocumentsContract.renameDocument(cr, existing.uri, "${s.name}.filemind-backup") ?: throw IOException("تعذر حفظ نسخة احتياطية؛ لم يتم الاستبدال")
                    oldDeleted = true
                } else {
                    oldDeleted = deleteAny(existing.uri)
                    if (!oldDeleted) throw IOException("تعذر حذف الملف القديم؛ لم يتم الاستبدال")
                }
                finalUri = DocumentsContract.renameDocument(cr, doc, s.name)
                    ?: return OpResult(s, TransferStatus.FAILED, "اكتمل التحقق لكن تعذرت إعادة التسمية؛ النسخة الجديدة محفوظة باسم مؤقت", doc.toString()).also { names.remove(s.name) }
            }
            val note = if (move && !deleteAny(src)) "تم النسخ لكن تعذر حذف المصدر" else if (existing != null) "تم الاستبدال" + (if (backupOnReplace) " (القديم محفوظ باسم .filemind-backup)" else "") else null
            names[s.name] = Existing(finalUri, s.size, s.modifiedMs)
            OpResult(s, TransferStatus.DONE, note, finalUri.toString())
        } catch (e: Exception) {
            if (tmpDoc != null && !oldDeleted) deleteAny(tmpDoc) // old file untouched
            if (oldDeleted) names.remove(s.name)
            OpResult(s, TransferStatus.FAILED, e.message ?: "خطأ غير معروف", "")
        }
    }
}
