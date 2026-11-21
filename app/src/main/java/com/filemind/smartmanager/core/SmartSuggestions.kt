package com.filemind.smartmanager.core

/** What the home screen shows beyond the plain categories: the newest files and "what could I clean up" hints. Nothing here deletes anything. */
object SmartSuggestions {
    data class Item(val category: Category, val title: String, val count: Int, val bytes: Long)
    data class Result(val items: List<Item>, val freeableBytes: Long)

    /** Large files (100MB+) and files untouched for [reviewMonths]; [freeableBytes] counts a file once even if it is both. */
    fun build(files: List<FileEntry>, now: Long, reviewMonths: Int): Result {
        var largeN = 0; var largeB = 0L; var staleN = 0; var staleB = 0L; var union = 0L
        val staleMs = reviewMonths.coerceAtLeast(1) * 30L * DAY_MS
        for (e in files) {
            val large = Category.LARGE.test(e, now)
            val stale = e.modifiedMs != null && now - e.modifiedMs > staleMs
            if (large) { largeN++; largeB += e.size }
            if (stale) { staleN++; staleB += e.size }
            if (large || stale) union += e.size
        }
        val items = buildList {
            if (largeN > 0) add(Item(Category.LARGE, "ملفات كبيرة (100MB+)", largeN, largeB))
            if (staleN > 0) add(Item(Category.STALE, "لم تُعدَّل منذ $reviewMonths أشهر", staleN, staleB))
        }
        return Result(items, union)
    }

    /** Newest [n] visible files without sorting the whole index (the index can hold hundreds of thousands of files). */
    fun recent(files: List<FileEntry>, n: Int): List<FileEntry> {
        val best = ArrayList<FileEntry>(n + 1)
        for (e in files) {
            val t = e.modifiedMs ?: continue
            if (e.isHidden) continue
            if (best.size == n && t <= (best.last().modifiedMs ?: 0L)) continue
            var i = best.size
            while (i > 0 && (best[i - 1].modifiedMs ?: 0L) < t) i--
            best.add(i, e)
            if (best.size > n) best.removeAt(best.lastIndex)
        }
        return best
    }
}
