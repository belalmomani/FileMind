package com.filemind.smartmanager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeStatsTest {
    private val now = 1_800_000_000_000L
    private fun f(name: String, size: Long, ageDays: Long?, parent: String = "", exif: Long? = null) =
        FileEntry("/x/$parent$name", name, size, ageDays?.let { now - it * DAY_MS }, exif, parent = parent)

    private val files = listOf(
        f("a.jpg", 2 * MB, 1), f("b.PNG", 8 * MB, 400), f("Screenshot_1.png", MB, 3), f("c.mp4", 300 * MB, 5), f("d.mkv", 10 * MB, 1000),
        f("e.mp3", 4 * MB, 2), f("f.pdf", MB, 40), f("g.docx", MB, 9), f("h.zip", 50 * MB, 200), f("i.apk", 30 * MB, 10), f(".hidden.jpg", MB, 1),
        f("noext", MB, null), f("j.jpg", MB, 20, parent = "DCIM/Screenshots/"), f("k.jpg", 3 * MB, 8, exif = now - 999 * DAY_MS),
    )

    @Test fun onePassCountsEqualTheNaiveCounts() {
        val s = HomeStatsCalc.basic(files, now, 6)
        for (c in Category.entries) {
            val naive = if (c == Category.STALE) files.count { it.modifiedMs != null && now - it.modifiedMs > 6 * 30L * DAY_MS } else files.count { c.test(it, now) }
            assertEquals(c.name, naive, s.counts[c])
        }
        assertEquals(files.sumOf { it.size }, s.totalSize); assertEquals(files.size, s.fileCount)
    }

    @Test fun coversEqualTheOldCalculation() {
        val s = HomeStatsCalc.basic(files, now, 6)
        val media = files.filter { (it.type == FileType.IMAGE || it.type == FileType.VIDEO) && !it.isHidden }
        for (c in Category.entries) {
            val naive = media.filter { if (c == Category.STALE) it.modifiedMs != null && now - it.modifiedMs > 6 * 30L * DAY_MS else c.test(it, now) }
                .maxByOrNull { it.exifDateMs ?: it.modifiedMs ?: 0L }
            if (naive == null) assertNull(c.name, s.covers[c]) else assertSame(c.name, naive, s.covers[c])
        }
    }

    @Test fun typeIsCachedAndStillCorrect() {
        val e = f("Photo.JPG", 1, 1)
        assertEquals(FileType.IMAGE, e.type); assertSame(e.type, e.type)
        assertEquals("jpg", e.extension); assertEquals(null, f("noext", 1, 1).extension)
        assertEquals(FileType.UNKNOWN, f("x.weird", 1, 1).type)
        assertEquals(e, e.copy())   // the caches are not part of equality
    }

    @Test fun extrasAreBuilt() {
        val x = HomeStatsCalc.extras(files, emptyList(), now)
        assertTrue(x.tree.totalFiles > 0)
    }
}
