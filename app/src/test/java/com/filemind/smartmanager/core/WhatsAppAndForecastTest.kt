package com.filemind.smartmanager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppAndForecastTest {
    private val now = 1_800_000_000_000L
    private fun f(name: String, parent: String, size: Long, ageDays: Long) = FileEntry("/x/$name", name, size, now - ageDays * DAY_MS, parent = parent)
    private val base = "Android/media/com.whatsapp/WhatsApp/Media/"

    @Test fun groupsSentAndOld() {
        val files = listOf(
            f("a.jpg", base + "WhatsApp Images/", 10, 1),
            f("b.jpg", base + "WhatsApp Images/Sent/", 20, 400),
            f("v.mp4", base + "WhatsApp Video/", 100, 400),
            f("n.opus", base + "WhatsApp Voice Notes/2026-11/", 5, 2),
            f("biz.jpg", "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Images/", 7, 3),
            f("db.crypt", "Android/media/com.whatsapp/WhatsApp/Databases/", 999, 1),
            f("other.jpg", "DCIM/Camera/", 50, 1),
        )
        val r = WhatsAppCleaner.analyze(files, now, 6)
        assertEquals(5, r.count); assertEquals(142L, r.bytes)
        assertEquals(1, r.sentCount); assertEquals(20L, r.sentBytes)
        assertEquals(2, r.oldCount); assertEquals(120L, r.oldBytes)
        val images = r.groups.first { it.key == "images" }
        assertEquals(3, images.count); assertEquals("الصور", images.title)   // normal + Sent + Business merge
        assertEquals("الملاحظات الصوتية", r.groups.first { it.key == "voice notes" }.title)
        assertTrue(WhatsAppCleaner.isSent(files[1])); assertFalse(WhatsAppCleaner.isSent(files[0]))
        assertFalse(WhatsAppCleaner.isWhatsApp(files[5])); assertFalse(WhatsAppCleaner.isWhatsApp(files[6]))
    }

    @Test fun forecastNeedsHistory() {
        assertNull(StorageForecast.forecast(listOf(StorageForecast.Point(1, 10), StorageForecast.Point(2, 20)), 100))
        assertNull(StorageForecast.forecast((1..3).map { StorageForecast.Point(it, it * 1_000_000_000L) }, 100))   // spans 2 days only
    }

    @Test fun forecastLinearGrowth() {
        val gb = 1_000_000_000L
        val pts = (0..5).map { StorageForecast.Point(100 + it, 50 * gb + it * gb) }   // +1 GB per day
        val r = StorageForecast.forecast(pts, 10 * gb)!!
        assertEquals(gb.toDouble(), r.bytesPerDay.toDouble(), gb / 100.0); assertEquals(10, r.daysToFull)
    }

    @Test fun forecastStableUsage() {
        val pts = (0..5).map { StorageForecast.Point(100 + it, 50_000_000_000L) }
        val r = StorageForecast.forecast(pts, 10_000_000_000L)!!
        assertNull(r.daysToFull)
    }

    @Test fun recordKeepsOnePointPerDayAndRoundTrips() {
        var p = StorageForecast.record(emptyList(), 5, 100)
        p = StorageForecast.record(p, 5, 120); p = StorageForecast.record(p, 6, 130)
        assertEquals(listOf(StorageForecast.Point(5, 120), StorageForecast.Point(6, 130)), p)
        assertEquals(p, StorageForecast.parse(StorageForecast.encode(p)))
        assertNotNull(StorageForecast.parse("garbage,1:2:3,4:5"))
    }
}
