package com.filemind.smartmanager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ArabicQueryYearsTest {
    private fun at(y: Int) = Calendar.getInstance(TimeZone.getDefault()).apply { clear(); set(y, Calendar.MARCH, 10, 12, 0) }.timeInMillis

    @Test fun bareYearWithoutTheWordYear() {
        val q = ArabicQueryParser.parse("اعرض لي ملفات Zip 2025")
        assertEquals(setOf("zip"), q.extensions); assertEquals(2025, q.year); assertTrue(q.isConfident)
    }

    @Test fun twoYearsJoinedWithWaw() {
        val q = ArabicQueryParser.parse("اعرض لي 2026 و2025 كله")
        assertEquals(setOf(2025, 2026), q.years); assertTrue(q.isConfident)
        val f = q.toFileFilter(0L)
        val inYear = FileEntry("/a/x.txt", "x.txt", 1, at(2026)); val other = FileEntry("/a/y.txt", "y.txt", 1, at(2024))
        assertTrue(f.matches(inYear)); assertFalse(f.matches(other))
    }

    @Test fun zipOfSeveralYears() {
        val q = ArabicQueryParser.parse("ملفات zip 2024 و 2025")
        assertEquals(setOf("zip"), q.extensions); assertEquals(setOf(2024, 2025), q.years)
        val f = q.toFileFilter(0L)
        assertTrue(f.matches(FileEntry("/a/b.zip", "b.zip", 1, at(2025))))
        assertFalse(f.matches(FileEntry("/a/b.zip", "b.zip", 1, at(2023))))
        assertFalse(f.matches(FileEntry("/a/b.txt", "b.txt", 1, at(2025))))
    }

    @Test fun yearsSurviveSavingTheFilter() {
        val f = FileFilter(years = setOf(2025, 2026), extensions = setOf("zip"))
        assertEquals(f, FileFilter.fromJson(f.toJson()))
        assertTrue(f.describe().any { it.contains("2025") && it.contains("2026") })
    }

    @Test fun unknownWordsStillMakeItNotConfident() {
        assertFalse(ArabicQueryParser.parse("اعرض لي غرابيب 2025").isConfident)
    }
}
