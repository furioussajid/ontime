package com.ontime.battery.core

import kotlin.math.abs

object Estimates {
    private const val HOUR = 3_600_000.0

    /** Percent per hour, or null until there is enough data to mean anything. */
    fun rate(ms: Long, drop: Double, minMs: Long = 10 * 60_000, minDrop: Double = 1.5): Double? =
        if (ms >= minMs && drop >= minDrop) drop / (ms / HOUR) else null

    fun onRate(s: EngineState): Double? =
        blend(s.session?.onMs ?: 0, s.session?.onDrop ?: 0.0, s.lifeOnMs, s.lifeOnDrop)

    fun offRate(s: EngineState): Double? =
        blend(s.session?.offMs ?: 0, s.session?.offDrop ?: 0.0, s.lifeOffMs, s.lifeOffDrop)

    /** Recent use counts for more than the long-term pattern. */
    private fun blend(ms: Long, drop: Double, lifeMs: Long, lifeDrop: Double): Double? {
        val now = rate(ms, drop)
        val life = rate(lifeMs, lifeDrop)
        return if (now != null && life != null) now * 0.6 + life * 0.4 else now ?: life
    }

    fun msLeft(level: Int, ratePerHour: Double?): Long? =
        if (ratePerHour == null || ratePerHour <= 0) null else (level / ratePerHour * HOUR).toLong()

    /** Phones report the charge counter in µAh or mAh. Returns µAh, or null if implausible. */
    fun normalizeUah(raw: Long, level: Int): Long? {
        if (raw <= 0 || level <= 0) return null
        val implied = raw * 100.0 / level
        return when (implied) {
            in 1_000_000.0..30_000_000.0 -> raw
            in 1_000.0..30_000.0 -> raw * 1000
            else -> null
        }
    }

    /** Phones report current in µA or mA, with either sign. Returns the size in mA. */
    fun normalizeMa(raw: Int): Int? {
        if (raw == 0 || raw == Int.MIN_VALUE) return null
        val a = abs(raw)
        return if (a >= 15_000) a / 1000 else a
    }

    /** A first guess from the charge held right now. Low levels are too coarse to use. */
    fun roughCapacity(s: EngineState): Double? {
        val r = s.last ?: return null
        if (!s.fineCounter || r.uah == null || r.level !in 20..99) return null
        return r.uah / 10.0 / r.level
    }

    /** Weighted average of recent measurements, ignoring any far from the median. Full charges win. */
    fun capacity(all: List<CapacitySample>): Double? {
        val samples = all.filter { it.weight == CapacitySample.FULL }.ifEmpty { all }
        if (samples.isEmpty()) return null
        val good = nearMedian(samples)
        return good.sumOf { it.mah * it.weight } / good.sumOf { it.weight }
    }

    /** The same battery measured by counting charge on the way up, as a check on the reading at full. */
    fun countedCapacity(all: List<CapacitySample>): Double? {
        val long = all.filter { it.weight in 50 until CapacitySample.FULL }
        return if (long.isEmpty()) null else capacity(long)
    }

    /**
     * Likely error as a fraction. It cannot go below 3%, because the phone's own battery chip is the only
     * source and is itself about that far off.
     */
    fun capacityError(all: List<CapacitySample>): Double {
        val full = all.filter { it.weight == CapacitySample.FULL }
        if (all.isEmpty()) return 0.08
        if (full.isEmpty()) return 0.06
        val good = nearMedian(full).map { it.mah }
        val spread = (good.max() - good.min()) / 2 / good.average()
        return maxOf(if (full.size >= 3) 0.03 else 0.04, spread)
    }

    private fun nearMedian(samples: List<CapacitySample>): List<CapacitySample> {
        val median = samples.map { it.mah }.sorted()[samples.size / 2]
        return samples.filter { abs(it.mah - median) <= median * 0.15 }
    }
}
