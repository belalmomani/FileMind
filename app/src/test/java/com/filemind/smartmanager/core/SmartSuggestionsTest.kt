package com.filemind.smartmanager.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SmartSuggestionsTest {
    private val now = 1_800_000_000_000L
    private fun f(name: String, size: Long, ageDays: Long?) = FileEntry("/x/$name", name, size, ageDays?.let { now - it * DAY_MS })

    @Test fun freeableCountsAFileOnlyOnce() {
        val files = listOf(
            f("big_old.mkv", 200 * MB, 400),   // large AND stale
            f("big_new.mkv", 150 * MB, 1),     // large only
            f("small_old.txt", 1 * MB, 400),   // stale only
            f("small_new.txt", 1 * MB, 1),
        )
        val r = SmartSuggestions.build(files, now, 6)
        assertEquals(2, r.items.first { it.category == Category.LARGE }.count)
        assertEquals(2, r.items.first { it.category == Category.STALE }.count)
        assertEquals(351 * MB, r.freeableBytes)
    }

    @Test fun nothingToSuggestOnFreshSmallFiles() {
        val r = SmartSuggestions.build(listOf(f("a.txt", MB, 1)), now, 6)
        assertEquals(0, r.items.size); assertEquals(0L, r.freeableBytes)
    }

    @Test fun recentReturnsNewestFirstAndSkipsUnknownDates() {
        val files = (1..50).map { f("f$it", 1, it.toLong()) } + f("nodate", 1, null)
        val r = SmartSuggestions.recent(files, 5)
        assertEquals(listOf("f1", "f2", "f3", "f4", "f5"), r.map { it.name })
    }
}
