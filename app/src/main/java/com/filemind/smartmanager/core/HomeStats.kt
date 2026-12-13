package com.filemind.smartmanager.core

/** Everything the home screen shows about the whole index. Computed once in the background (see AppViewModel), never while the screen is drawing. */
class HomeStats(
    val counts: Map<Category, Int>, val covers: Map<Category, FileEntry?>, val totalSize: Long, val fileCount: Int,
    val recent: List<FileEntry>, val smart: SmartSuggestions.Result,
)

/** Slower extras (folder tree, WhatsApp), published after the basic numbers so the category tiles appear first. */
class HomeExtras(val tree: FolderNode, val whatsApp: WhatsAppCleaner.Result)

object HomeStatsCalc {
    /**
     * One pass over the files for all category counts AND cover images (the old code ran each category's test over every file on the main thread,
     * then filtered the media list once more per category).
     */
    fun basic(files: List<FileEntry>, now: Long, reviewMonths: Int): HomeStats {
        val cats = Category.entries.toTypedArray()
        val counts = IntArray(cats.size)
        val best = arrayOfNulls<FileEntry>(cats.size)
        val bestKey = LongArray(cats.size) { Long.MIN_VALUE }
        val staleMs = reviewMonths.coerceAtLeast(1) * 30L * DAY_MS
        var total = 0L
        for (e in files) {
            total += e.size
            val t = e.type
            val media = (t == FileType.IMAGE || t == FileType.VIDEO) && !e.isHidden
            val modified = e.modifiedMs
            for (i in cats.indices) {
                val c = cats[i]
                val ok = if (c == Category.STALE) modified != null && now - modified > staleMs else c.test(e, now)
                if (!ok) continue
                counts[i]++
                if (media) {
                    val k = e.exifDateMs ?: modified ?: 0L
                    if (k > bestKey[i]) { bestKey[i] = k; best[i] = e }
                }
            }
        }
        val countMap = LinkedHashMap<Category, Int>(); val coverMap = LinkedHashMap<Category, FileEntry?>()
        for (i in cats.indices) { countMap[cats[i]] = counts[i]; coverMap[cats[i]] = best[i] }
        return HomeStats(countMap, coverMap, total, files.size, SmartSuggestions.recent(files, 10), SmartSuggestions.build(files, now, reviewMonths))
    }

    fun extras(files: List<FileEntry>, empties: Collection<String>, now: Long): HomeExtras =
        HomeExtras(FolderTree.build(files, empties), WhatsAppCleaner.analyze(files, now, 6))
}
