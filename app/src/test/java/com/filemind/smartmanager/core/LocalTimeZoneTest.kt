package com.filemind.smartmanager.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** Files are grouped by the user's local calendar, not UTC (Jordan is UTC+3). */
class LocalTimeZoneTest {
    private val saved = TimeZone.getDefault()
    @Before fun setZone() { TimeZone.setDefault(TimeZone.getTimeZone("Asia/Amman")) }
    @After fun restore() { TimeZone.setDefault(saved) }

    private fun local(y: Int, m: Int, d: Int, h: Int) =
        Calendar.getInstance(TimeZone.getTimeZone("Asia/Amman")).apply { clear(); set(y, m - 1, d, h, 0) }.timeInMillis

    @Test fun newYearAfterMidnightLocalStaysInTheNewYear() {
        // 2026-01-01 01:00 in Amman is still 2025-12-31 in UTC; the folder must be 2026.
        val e = FileEntry("/x/a.jpg", "a.jpg", 1, local(2026, 1, 1, 1))
        val plan = Organizer.plan(listOf(e), OrganizeRule(setOf(FileType.IMAGE), GroupBy.YEAR_MONTH, destRoot = "/r"))
        assertEquals(setOf("/r/صور 2026/يناير"), plan.newFolders)
    }

    @Test fun yearFromNameDoesNotInventAMonth() {
        val e = FileEntry("/x/trip_2021.jpg", "trip_2021.jpg", 1, null)
        val rule = OrganizeRule(setOf(FileType.IMAGE), GroupBy.YEAR_MONTH, dateSource = DateSource.NAME, destRoot = "/r")
        assertEquals(setOf("/r/صور 2021"), Organizer.plan(listOf(e), rule).newFolders)
    }
}
