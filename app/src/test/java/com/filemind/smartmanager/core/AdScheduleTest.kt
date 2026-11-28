package com.filemind.smartmanager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class AdScheduleTest {
    private val z = TimeZone.getTimeZone("Asia/Amman")
    private fun at(day: Int, h: Int, m: Int = 0) = Calendar.getInstance(z).apply { clear(); set(2026, Calendar.NOVEMBER, day, h, m) }.timeInMillis

    @Test fun neverAtNight() {
        assertFalse(AdSchedule.canShow(at(20, 3), z, AdSchedule.State()))
        assertFalse(AdSchedule.canShow(at(20, 5, 59), z, AdSchedule.State()))
        assertTrue(AdSchedule.canShow(at(20, 6), z, AdSchedule.State()))
    }

    @Test fun oneAdPerWindowAndThreePerDay() {
        var s = AdSchedule.State()
        val t1 = at(20, 8); assertTrue(AdSchedule.canShow(t1, z, s)); s = AdSchedule.record(t1, z, s)
        assertFalse("same window", AdSchedule.canShow(at(20, 11, 30), z, s))
        val t2 = at(20, 13); assertTrue(AdSchedule.canShow(t2, z, s)); s = AdSchedule.record(t2, z, s)
        val t3 = at(20, 19); assertTrue(AdSchedule.canShow(t3, z, s)); s = AdSchedule.record(t3, z, s)
        assertFalse("limit reached", AdSchedule.canShow(at(20, 23), z, s))
    }

    @Test fun minimumGapBetweenAdsAcrossWindows() {
        var s = AdSchedule.State()
        val t1 = at(20, 11, 50); s = AdSchedule.record(t1, z, s)
        assertFalse("only 20 minutes later, next window", AdSchedule.canShow(at(20, 12, 10), z, s))
        assertTrue(AdSchedule.canShow(at(20, 14, 50), z, s))
    }

    @Test fun newDayResetsCounters() {
        var s = AdSchedule.State()
        for (h in listOf(8, 13, 19)) s = AdSchedule.record(at(20, h), z, s)
        assertFalse(AdSchedule.canShow(at(20, 22), z, s))
        assertTrue(AdSchedule.canShow(at(21, 8), z, s))
    }

    @Test fun safetyConstantsStayConservative() {
        assertTrue(AdSchedule.MAX_PER_DAY <= 3); assertTrue(AdSchedule.MIN_SESSION_MS >= 60_000L); assertTrue(AdSchedule.MIN_DWELL_MS >= 10_000L)
    }

    @Test fun encodeParseRoundTripAndGarbage() {
        val s = AdSchedule.State(20261120, 5, 123456789L)
        assertEquals(s, AdSchedule.parse(AdSchedule.encode(s)))
        assertEquals(AdSchedule.State(), AdSchedule.parse("garbage"))
        assertEquals(AdSchedule.State(), AdSchedule.parse(null))
    }
}
