package com.ontime.battery

import com.ontime.battery.core.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

/**
 * Plays days of random use, then lets the app see only a few random moments of it, as when vivo
 * freezes it. The screen log is always complete, because Android keeps that itself.
 */
class VivoRulesTest {
    private class Truth(val at: Long, val level: Int, val uah: Long, val plugged: Boolean, val on: Boolean)

    private fun day(rnd: Random, hours: Int, mah: Int): List<Truth> {
        var charge = mah * 1000.0
        var on = true
        var plugged = false
        return (0..hours * 360).map { i ->
            if (rnd.nextInt(60) == 0) on = !on
            if (charge < mah * 100 && !plugged) plugged = true
            if (plugged && charge >= mah * 1000.0 && rnd.nextInt(200) == 0) plugged = false
            charge = (charge + when {
                plugged -> mah * 1.4
                on -> -mah * 0.35
                else -> -mah * 0.03
            }).coerceIn(0.0, mah * 1000.0)
            Truth(i * 10_000L, (charge / mah / 10).toInt(), charge.toLong(), plugged, on)
        }
    }

    private fun reading(t: Truth) =
        Reading(t.at, 1_700_000_000_000 + t.at, 1, t.level, t.plugged, t.plugged && t.level >= 100, t.on, t.uah)

    private fun screenOn(all: List<Truth>, from: Int, to: Int): Long {
        val log = ScreenLog(all[from].at, all[from].on)
        for (i in from + 1..to) if (all[i].on != all[i - 1].on) {
            log.add(if (all[i].on) ScreenLog.Kind.ON else ScreenLog.Kind.OFF, all[i].at)
        }
        return log.total(all[to].at)
    }

    @Test fun screenTimeIsExactHoweverLittleTheAppSees() {
        repeat(300) { seed ->
            val rnd = Random(seed)
            val all = day(rnd, 8, 5200)
            val end = all.indexOfFirst { it.plugged }.let { if (it < 0) all.lastIndex else it - 1 }
            var s = Engine.startManual(Engine.step(EngineState(), reading(all[0])).state, reading(all[0])).state
            var seen = 0
            for (i in 1..end) if (i == end || rnd.nextInt(400) == 0) {
                s = Engine.step(s, reading(all[i]), Span(screenOn(all, seen, i))).state
                seen = i
            }
            val x = s.session!!
            val on = (0 until end).count { all[it].on } * 10_000L
            assertEquals("seed $seed on", on, x.onMs)
            assertEquals("seed $seed total", all[end].at, x.totalMs)
            assertEquals("seed $seed drain", (all[0].level - all[end].level).toDouble(), x.used, 1e-6)
        }
    }

    @Test fun capacityIsFoundWhenTheAppSleepsThroughCharges() {
        var found = 0
        repeat(200) { seed ->
            val rnd = Random(seed)
            val all = day(rnd, 48, 5200)
            var s = EngineState()
            var seen = 0
            val caps = ArrayList<CapacitySample>()
            for (i in all.indices) if (i < 3 || rnd.nextInt(120) == 0) {
                val step = Engine.step(s, reading(all[i]), Span(screenOn(all, seen, i)))
                s = step.state
                caps += step.capacity
                seen = i
            }
            Estimates.capacity(caps)?.let {
                found++
                assertEquals("seed $seed", 5200.0, it, 5200 * 0.05)
            }
        }
        assertTrue("found in $found of 200", found > 190)
    }
}
