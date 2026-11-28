package com.filemind.smartmanager.core

import java.util.Calendar
import java.util.TimeZone

/**
 * At most [MAX_PER_DAY] full-screen ads per local day, spread over the day: one per window
 * (06:00-11:59, 12:00-17:59, 18:00-23:59), never at night, and at least [MIN_GAP_MS] apart.
 * Pure logic so it can be unit-tested; persistence and showing live in AppViewModel / AdsManager.
 */
object AdSchedule {
    const val MAX_PER_DAY = 3
    const val MIN_GAP_MS = 3L * 60 * 60 * 1000
    /** Never ambush the user right after launch. */
    const val MIN_SESSION_MS = 60_000L
    /** The user must have spent at least this long on the screen they are leaving; a quick back-press never triggers an ad. */
    const val MIN_DWELL_MS = 10_000L

    data class State(val day: Int = 0, val mask: Int = 0, val lastMs: Long = 0L)

    fun dayKey(now: Long, zone: TimeZone): Int {
        val c = Calendar.getInstance(zone).apply { timeInMillis = now }
        return c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH)
    }

    fun slotOf(hour: Int): Int = when (hour) { in 6..11 -> 0; in 12..17 -> 1; in 18..23 -> 2; else -> -1 }

    private fun hourOf(now: Long, zone: TimeZone) = Calendar.getInstance(zone).apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)

    private fun today(s: State, now: Long, zone: TimeZone): State { val d = dayKey(now, zone); return if (s.day == d) s else State(d, 0, s.lastMs) }

    fun canShow(now: Long, zone: TimeZone, s: State): Boolean {
        val st = today(s, now, zone)
        val slot = slotOf(hourOf(now, zone))
        if (slot < 0) return false
        if ((st.mask shr slot) and 1 == 1) return false
        if (Integer.bitCount(st.mask) >= MAX_PER_DAY) return false
        return now - st.lastMs >= MIN_GAP_MS
    }

    fun record(now: Long, zone: TimeZone, s: State): State {
        val st = today(s, now, zone)
        val slot = slotOf(hourOf(now, zone))
        return st.copy(mask = if (slot >= 0) st.mask or (1 shl slot) else st.mask, lastMs = now)
    }

    fun encode(s: State) = "${s.day}|${s.mask}|${s.lastMs}"

    fun parse(text: String?): State {
        val p = text?.split('|') ?: return State()
        if (p.size != 3) return State()
        return State(p[0].toIntOrNull() ?: 0, p[1].toIntOrNull() ?: 0, p[2].toLongOrNull() ?: 0L)
    }
}
