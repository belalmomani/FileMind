package com.filemind.smartmanager.core

/** Groups the WhatsApp / WhatsApp Business media found in the index (Media/WhatsApp Images, Video, Voice Notes...). Nothing here deletes anything. */
object WhatsAppCleaner {
    data class Group(val key: String, val title: String, val count: Int, val bytes: Long)
    data class Result(
        val groups: List<Group>, val count: Int, val bytes: Long,
        val sentCount: Int, val sentBytes: Long, val oldCount: Int, val oldBytes: Long,
    )

    private class Info(val key: String, val sent: Boolean)

    private val TITLES = mapOf(
        "images" to "الصور", "video" to "الفيديو", "video notes" to "ملاحظات الفيديو", "voice notes" to "الملاحظات الصوتية",
        "audio" to "الصوتيات", "documents" to "المستندات", "animated gifs" to "صور GIF", "stickers" to "الملصقات", ".statuses" to "الحالات المخزّنة",
    )

    private fun info(e: FileEntry): Info? {
        val p = e.parent
        if (!p.contains("whatsapp", ignoreCase = true)) return null
        val segs = p.replace('\\', '/').replace(':', '/').split('/').filter { it.isNotEmpty() }
        // The Media folder must come right after the app folder. Searching for "Media" alone is wrong: the path
        // Android/media/com.whatsapp/... already contains a "media" segment (this made every file land in a bogus group).
        val w = segs.indexOfFirst { it.equals("WhatsApp", ignoreCase = true) || it.equals("WhatsApp Business", ignoreCase = true) }
        if (w < 0 || !segs.getOrNull(w + 1).equals("Media", ignoreCase = true)) return null
        val m = w + 1
        val sub = segs.getOrNull(m + 1) ?: return null
        val key = sub.lowercase().removePrefix("whatsapp ").removePrefix("business ").trim()
        return Info(key, segs.getOrNull(m + 2).equals("Sent", ignoreCase = true))
    }

    fun isWhatsApp(e: FileEntry) = info(e) != null
    fun inGroup(e: FileEntry, key: String) = info(e)?.key == key
    fun isSent(e: FileEntry) = info(e)?.sent == true
    fun isOld(e: FileEntry, now: Long, months: Int): Boolean =
        info(e) != null && e.modifiedMs?.let { now - it > months.coerceAtLeast(1) * 30L * DAY_MS } == true

    fun analyze(files: List<FileEntry>, now: Long, oldMonths: Int = 6): Result {
        val count = HashMap<String, Int>(); val bytes = HashMap<String, Long>()
        var n = 0; var b = 0L; var sn = 0; var sb = 0L; var on = 0; var ob = 0L
        val oldMs = oldMonths.coerceAtLeast(1) * 30L * DAY_MS
        for (e in files) {
            val i = info(e) ?: continue
            n++; b += e.size
            count[i.key] = (count[i.key] ?: 0) + 1; bytes[i.key] = (bytes[i.key] ?: 0L) + e.size
            if (i.sent) { sn++; sb += e.size }
            if (e.modifiedMs != null && now - e.modifiedMs > oldMs) { on++; ob += e.size }
        }
        val groups = count.keys.map { k -> Group(k, TITLES[k] ?: k, count[k] ?: 0, bytes[k] ?: 0L) }.sortedByDescending { it.bytes }
        return Result(groups, n, b, sn, sb, on, ob)
    }
}
