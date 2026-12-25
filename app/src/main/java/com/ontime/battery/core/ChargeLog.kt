package com.ontime.battery.core

/** What the charger is doing at one moment. */
data class Plug(val tempC: Float, val volts: Double, val type: Int)

/** One charge from plugging in to unplugging. Power is what reaches the battery, after what the phone uses. */
data class ChargeLog(
    val start: Long,
    val startLevel: Int,
    val type: Int,
    val end: Long = start,
    val endLevel: Int = startLevel,
    val maxTempC: Float = 0f,
    val hotMs: Long = 0,
    val peakW: Double = 0.0,
    val nowW: Double? = null,
    /** Energy added, and the time it took, up to 100%. */
    val wh: Double = 0.0,
    val chargeMs: Long = 0,
    // Start of the current speed reading.
    val markWall: Long = start,
    val markUah: Long? = null,
    val fullAt: Long? = null,
    val alarmed: Boolean = false,
    val reminded: Boolean = false,
) {
    val avgW: Double? get() = if (chargeMs >= 60_000) wh / (chargeMs / 3_600_000.0) else null
    val worthKeeping: Boolean get() = endLevel > startLevel || end - start >= 300_000

    /** A deep, complete charge is the only kind precise enough for the capacity test. */
    val countsForTest: Boolean get() = startLevel <= TEST_START && fullAt != null

    /** Why a finished charge does not count, or null when it does or was only a short top-up. */
    fun testMiss(measured: Boolean): String? = when {
        countsForTest && measured -> null
        countsForTest -> "The phone gave no usable charge reading."
        startLevel <= TEST_START && endLevel >= 100 -> "OnTime was not running to see it finish. Set its background power usage to High."
        startLevel <= TEST_START -> "It stopped at $endLevel%, and the test needs 100%."
        endLevel >= 95 -> "It started at $startLevel%, and the test needs $TEST_START% or lower."
        else -> null
    }

    companion object {
        const val HOT_C = 38f
        const val TEST_START = 20
        const val TEST_CHARGES = 3
        private const val WINDOW_MS = 45_000L

        /** Returns the charge still running, if any, and the one that just ended, if any. */
        fun next(cur: ChargeLog?, last: Reading?, r: Reading, plug: Plug): Pair<ChargeLog?, ChargeLog?> {
            if (!r.plugged) {
                if (cur != null) return null to cur.copy(end = r.wall, endLevel = maxOf(cur.endLevel, r.level))
                // The app slept through the whole charge: keep what the two ends show.
                if (last != null && r.level > last.level) {
                    return null to ChargeLog(last.wall, last.level, 0, end = r.wall, endLevel = r.level)
                }
                return null to null
            }
            val slept = last != null && !last.plugged && r.level > last.level
            var c = cur ?: ChargeLog(
                if (slept) last!!.wall else r.wall, if (slept) last!!.level else r.level, plug.type,
                markWall = r.wall, markUah = r.uah,
            )
            val dt = if (cur != null) (r.wall - cur.end).coerceIn(0, 300_000) else 0
            c = c.copy(
                end = r.wall, endLevel = maxOf(c.endLevel, r.level), type = plug.type,
                maxTempC = maxOf(c.maxTempC, plug.tempC),
                hotMs = c.hotMs + if (plug.tempC >= HOT_C) dt else 0,
                fullAt = c.fullAt ?: if (r.full) r.wall else null,
            )
            val ms = r.wall - c.markWall
            val from = c.markUah
            if (r.uah != null && from != null && ms >= WINDOW_MS) {
                val wh = (r.uah - from) / 1_000_000.0 * plug.volts
                val w = wh / (ms / 3_600_000.0)
                c = c.copy(nowW = w, markWall = r.wall, markUah = r.uah)
                if (c.fullAt == null && r.level < 100) {
                    c = c.copy(wh = c.wh + wh, chargeMs = c.chargeMs + ms, peakW = maxOf(c.peakW, w))
                }
            } else if (from == null || ms < 0) {
                c = c.copy(markWall = r.wall, markUah = r.uah)
            }
            return c to null
        }
    }
}
