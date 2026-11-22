package com.filemind.smartmanager.core

import kotlin.math.roundToInt

/** Once a day the app notes how much storage is used; a straight-line fit over those days says when the phone will be full. */
object StorageForecast {
    data class Point(val day: Int, val usedBytes: Long)
    /** [daysToFull] == null means usage is stable (under 1 MB/day). */
    data class Result(val bytesPerDay: Long, val daysToFull: Int?, val points: Int)

    const val MAX_POINTS = 90
    private const val STABLE_BELOW = 1_000_000.0

    fun parse(text: String): List<Point> = text.split(',').mapNotNull { p ->
        val a = p.split(':')
        val d = a.getOrNull(0)?.toIntOrNull(); val u = a.getOrNull(1)?.toLongOrNull()
        if (a.size == 2 && d != null && u != null) Point(d, u) else null
    }.sortedBy { it.day }

    fun encode(points: List<Point>): String = points.joinToString(",") { "${it.day}:${it.usedBytes}" }

    fun record(points: List<Point>, day: Int, used: Long): List<Point> =
        (points.filter { it.day != day } + Point(day, used)).sortedBy { it.day }.takeLast(MAX_POINTS)

    /** Needs 3 points spanning at least [minSpanDays] days, otherwise null (not enough history yet). */
    fun forecast(points: List<Point>, freeBytes: Long, minSpanDays: Int = 3): Result? {
        if (points.size < 3 || points.last().day - points.first().day < minSpanDays) return null
        val x0 = points.first().day
        var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0
        for (p in points) { val x = (p.day - x0).toDouble(); val y = p.usedBytes.toDouble(); sx += x; sy += y; sxx += x * x; sxy += x * y }
        val n = points.size.toDouble()
        val den = n * sxx - sx * sx
        if (den == 0.0) return null
        val slope = (n * sxy - sx * sy) / den
        if (slope < STABLE_BELOW) return Result(0L, null, points.size)
        return Result(slope.toLong(), (freeBytes / slope).roundToInt().coerceAtLeast(0), points.size)
    }
}
