package com.ontime.battery.core

/** A long stretch with the screen off, such as a night's sleep, at whatever hour it happens. */
data class Rest(val start: Long, val end: Long, val startLevel: Double, val endLevel: Double, val charged: Boolean) {
    val ms: Long get() = end - start
    val drop: Double get() = (startLevel - endLevel).coerceAtLeast(0.0)
    val perHour: Double get() = drop / (ms / 3_600_000.0)
}

object Rests {
    private const val MIN_MS = 4L * 3_600_000
    /** Looking at the clock does not end a night. */
    private const val GLANCE_MS = 5L * 60_000

    /** Finished stretches of at least four hours. [changes] are screen on/off moments in time order. */
    fun find(changes: List<Pair<Long, Boolean>>, now: Long): List<Pair<Long, Long>> {
        val out = ArrayList<Pair<Long, Long>>()
        var off = -1L
        var wokeAt = -1L
        fun finish(at: Long) {
            if (off >= 0 && at - off >= MIN_MS) out += off to at
            off = -1
            wokeAt = -1
        }
        for ((at, on) in changes) {
            if (wokeAt >= 0 && at - wokeAt > GLANCE_MS) finish(wokeAt)
            if (on) {
                if (off >= 0 && wokeAt < 0) wokeAt = at
            } else {
                if (off < 0) off = at
                wokeAt = -1
            }
        }
        if (wokeAt >= 0 && now - wokeAt > GLANCE_MS) finish(wokeAt)
        return out
    }

    /** Level at a moment, read between the nearest known points. [points] are (time, level) in order. */
    fun levelAt(points: List<Pair<Long, Int>>, at: Long): Double? {
        val before = points.lastOrNull { it.first <= at }
        val after = points.firstOrNull { it.first > at }
        if (before == null) return after?.second?.toDouble()
        if (after == null) return before.second.toDouble()
        val f = (at - before.first).toDouble() / (after.first - before.first)
        return before.second + (after.second - before.second) * f
    }
}
