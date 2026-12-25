package com.ontime.battery.core

import kotlin.math.pow

/**
 * Estimates which use ages the battery. Two things apps control drive ageing: charge used (cycles) and
 * heat. Nothing on a phone measures health loss per app, so these are shares of a modelled total.
 */
object Wear {
    /** Assumed when the phone has too little history: 20% lost over 1000 cycles. */
    private const val TYPICAL_LOSS_PER_CYCLE = 0.02

    /** Ageing roughly doubles for every 10°C. A drop at 30°C counts once. */
    fun heatFactor(tempC: Float): Double = 2.0.pow((tempC - 30) / 10.0).coerceIn(0.5, 4.0)

    /** Health points lost per cycle, from this battery's own past when it has enough of one. */
    fun lossPerCycle(healthPct: Double?, cycles: Int?): Double =
        if (healthPct != null && cycles != null && cycles >= 100 && healthPct in 50.0..99.0) (100 - healthPct) / cycles
        else TYPICAL_LOSS_PER_CYCLE

    /** Health points per year if use stays the same. [wear] is percent of charge used, weighted by heat. */
    fun lossPerYear(wear: Double, days: Double, perCycle: Double): Double =
        wear / 100 * perCycle * 365 / days.coerceAtLeast(1.0)
}
