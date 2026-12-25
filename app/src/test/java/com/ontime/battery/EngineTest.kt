package com.ontime.battery

import com.ontime.battery.core.*
import com.ontime.battery.data.StateCodec
import org.junit.Assert.*
import org.junit.Test

class EngineTest {
    private val min = 60_000L
    private fun r(
        m: Long, level: Int, on: Boolean = true, plug: Boolean = false,
        full: Boolean = false, uah: Long? = null, boot: Int = 1,
    ) = Reading(m * min, 1_000_000 + m * min, boot, level, plug, full, on, uah)

    private fun run(vararg rs: Reading, from: EngineState = EngineState()): EngineState =
        rs.fold(from) { s, x -> Engine.step(s, x).state }

    @Test fun startsOnUnplugAfterFull() {
        val s = run(r(0, 99, plug = true), r(5, 100, plug = true), r(60, 100, plug = true), r(61, 100))
        assertEquals(Trigger.FULL, s.session!!.trigger)
        assertEquals(100, s.session!!.startLevel)
        assertEquals(0L, s.session!!.onMs)
    }

    @Test fun partialChargeDoesNotStart() {
        assertNull(run(r(0, 40, plug = true), r(30, 80, plug = true), r(31, 80)).session)
    }

    @Test fun drainingWhilePluggedCancelsFullStart() {
        assertNull(run(r(0, 100, plug = true), r(60, 72, plug = true), r(61, 72)).session)
        assertEquals(98, run(r(0, 100, plug = true), r(60, 98, plug = true), r(61, 98)).session!!.startLevel)
    }

    @Test fun countsOnlyScreenOn() {
        val s0 = Engine.startManual(run(r(0, 56)), r(0, 56)).state
        val s = run(r(30, 56, on = false), r(150, 56, on = true), r(160, 56), from = s0)
        assertEquals(40 * min, s.session!!.onMs)
        assertEquals(120 * min, s.session!!.offMs)
        assertEquals(56, s.session!!.startLevel)
    }

    @Test fun pausesWhilePluggedThenContinues() {
        val s0 = Engine.startManual(run(r(0, 50)), r(0, 50)).state
        val s = run(r(20, 40, plug = true), r(80, 70, plug = true), r(80, 70), r(90, 65), from = s0)
        assertEquals(30 * min, s.session!!.onMs)
        assertEquals(15.0, s.session!!.used, 1e-9)
        assertEquals(50, s.session!!.startLevel)
        assertEquals(30.0, s.chargedPct, 1e-9)
    }

    @Test fun overnightDropGoesToScreenOff() {
        val s0 = Engine.startManual(run(r(0, 80)), r(0, 80)).state
        val s = run(r(0, 80, on = false), r(480, 74, on = true), from = s0)
        assertEquals(6.0, s.session!!.offDrop, 1e-9)
        assertEquals(0.0, s.session!!.onDrop, 1e-9)
    }

    @Test fun chargeCounterSplitsDrop() {
        val s0 = Engine.startManual(run(r(0, 80, uah = 4_000_000)), r(0, 80, uah = 4_000_000)).state
        val s = run(
            r(5, 80, on = false, uah = 3_970_000), // 30 mAh with the screen on
            r(60, 80, on = true, uah = 3_960_000), // 10 mAh with it off
            r(60, 79, on = true, uah = 3_960_000), from = s0,
        )
        assertEquals(0.75, s.session!!.onDrop, 1e-9)
        assertEquals(0.25, s.session!!.offDrop, 1e-9)
    }

    @Test fun manualStartKeepsOldSessionAndDropsTrivial() {
        val s0 = Engine.startManual(run(r(0, 90)), r(0, 90))
        assertNull(s0.finished)
        val b = Engine.startManual(s0.state, r(60, 78))
        assertEquals(60 * min, b.finished!!.onMs)
        assertEquals(78, b.state.session!!.startLevel)
        assertNull(Engine.startManual(b.state, r(60, 78)).finished)
    }

    @Test fun manualStartWhileChargingUsesUnplugLevel() {
        val s0 = Engine.startManual(run(r(0, 56, plug = true)), r(0, 56, plug = true)).state
        val s = run(r(30, 75, plug = true), r(31, 75), from = s0)
        assertEquals(75, s.session!!.startLevel)
        assertEquals(Trigger.MANUAL, s.session!!.trigger)
    }

    @Test fun gapUsesUsageHistoryOrStaysUnknown() {
        val s0 = Engine.startManual(run(r(0, 80)), r(0, 80)).state
        val known = Engine.step(s0, r(100, 70), Span(40 * min)).state.session!!
        assertEquals(40 * min, known.onMs)
        assertEquals(60 * min, known.offMs)
        val unknown = Engine.step(s0, r(100, 70), Span(null)).state.session!!
        assertEquals(0L, unknown.onMs)
        assertEquals(10.0, unknown.gapDrop, 1e-9)
        // After a reboot elapsed time restarts, and powered-off time is not standby.
        val reboot = Reading(min, 1_000_000 + 100 * min, 2, 70, false, false, true, null)
        val rb = Engine.step(s0, reboot, Span(40 * min)).state.session!!
        assertEquals(40 * min, rb.onMs)
        assertEquals(0L, rb.offMs)
    }

    /** 20% to 80% on a battery holding [mah]; the counter moves between levels only if [fine]. */
    private fun charge(mah: Int, fine: Boolean): CapacitySample? {
        var s = run(r(0, 20, plug = true, uah = mah * 200L))
        for (l in 21..80) {
            if (fine) s = Engine.step(s, r(l.toLong(), l - 1, plug = true, uah = mah * 10L * l - mah * 5L)).state
            s = Engine.step(s, r(l.toLong(), l, plug = true, uah = mah * 10L * l)).state
        }
        return Engine.step(s, r(90, 80, uah = mah * 800L)).capacity.firstOrNull()
    }

    @Test fun measuresCapacity() {
        assertEquals(4000.0, charge(4000, fine = true)!!.mah, 1.0)
        assertNull("counter derived from level is not a measurement", charge(5000, fine = false))
    }

    @Test fun lateEventsDoNotCountScreenOff() {
        // The phone froze the app: 60 minutes pass between readings, and Android's log says 5 were on.
        val s0 = Engine.startManual(run(r(0, 50)), r(0, 50)).state
        val s = Engine.step(s0, r(60, 48), Span(5 * min)).state.session!!
        assertEquals(5 * min, s.onMs)
        assertEquals(55 * min, s.offMs)
    }

    @Test fun fullChargeReadsCapacityDirectly() {
        val c = run(
            r(0, 60, plug = true, uah = 3_000_000), r(1, 60, plug = true, uah = 3_010_000),
            r(40, 100, plug = true, uah = 5_050_000), r(60, 100, plug = true, full = true, uah = 5_197_000),
        )
        val sample = Engine.step(c, r(90, 99, uah = 5_100_000)).capacity.single()
        assertEquals(5197.0, sample.mah, 0.1)
        assertEquals(CapacitySample.FULL, sample.weight)
    }

    @Test fun chargeSleptThroughStillMeasures() {
        // Nothing seen between unplugged at 20% and unplugged at 80%.
        val s = run(r(0, 20, uah = 1_010_000), r(1, 20, uah = 1_000_000))
        assertEquals(5000.0, Engine.step(s, r(200, 80, uah = 4_000_000)).capacity.single().mah, 1.0)
        assertTrue("too short", Engine.step(s, r(200, 30, uah = 1_500_000)).capacity.isEmpty())
    }

    @Test fun repairsMiscountedSession() {
        val bad = Session(Trigger.FULL, 0, 100, onMs = 940 * min, offMs = 220 * min, onDrop = 73.0, offDrop = 5.0)
        val x = Engine.repair(EngineState(session = bad), 380 * min).session!!
        assertEquals(380 * min, x.onMs)
        assertEquals(780 * min, x.offMs)
        assertEquals(78.0, x.used, 1e-9)
        assertTrue(x.onDrop < 73.0)
    }

    @Test fun fullChargesOutweighPartialOnes() {
        val c = listOf(CapacitySample(0, 5200.0, CapacitySample.FULL), CapacitySample(1, 4900.0, 60), CapacitySample(2, 4900.0, 60))
        assertEquals(5200.0, Estimates.capacity(c)!!, 0.1)
        val s = run(r(0, 22, uah = 1_146_000), r(1, 22, uah = 1_144_000))
        assertEquals(5200.0, Estimates.roughCapacity(s)!!, 1.0)
    }

    @Test fun fullChargeGivesTwoIndependentResults() {
        var s = run(r(0, 10, plug = true, uah = 520_000), r(1, 10, plug = true, uah = 530_000))
        for (l in 11..99) s = Engine.step(s, r(l.toLong(), l, plug = true, uah = 52_000L * l)).state
        s = Engine.step(s, r(120, 100, plug = true, full = true, uah = 5_200_000)).state
        val c = Engine.step(s, r(130, 100, uah = 5_195_000)).capacity
        assertEquals(2, c.size)
        assertEquals(5200.0, c[0].mah, 0.1)
        assertEquals(5200.0, c[1].mah, 1.0)
        assertEquals(5200.0, Estimates.countedCapacity(c)!!, 1.0)
        assertEquals(0.04, Estimates.capacityError(c), 1e-9)
    }

    @Test fun wearModel() {
        assertEquals(1.0, Wear.heatFactor(30f), 1e-9)
        assertEquals(2.0, Wear.heatFactor(40f), 1e-9)
        assertEquals(9.0 / 515, Wear.lossPerCycle(91.0, 515), 1e-9)
        assertEquals(0.02, Wear.lossPerCycle(91.0, 5), 1e-9)
        // Half a cycle a day at 0.02 points per cycle.
        assertEquals(3.65, Wear.lossPerYear(500.0, 10.0, 0.02), 1e-9)
    }

    @Test fun estimates() {
        assertEquals(4_000_000L, Estimates.normalizeUah(4_000_000, 80))
        assertEquals(4_000_000L, Estimates.normalizeUah(4_000, 80))
        assertNull(Estimates.normalizeUah(80, 80))
        assertEquals(450, Estimates.normalizeMa(-450_000))
        assertEquals(450, Estimates.normalizeMa(450))
        assertEquals(5 * 60 * min, Estimates.msLeft(50, 10.0))
        val c = listOf(4000.0, 4100.0, 4050.0, 9000.0).map { CapacitySample(0, it, 50) }
        assertEquals(4050.0, Estimates.capacity(c)!!, 1.0)
    }

    @Test fun suddenPowerOffIsNotScreenTime() {
        fun total(on: Boolean, vararg e: Pair<ScreenLog.Kind, Long>) =
            ScreenLog(0, on).apply { e.forEach { add(it.first, it.second) } }.total(1000)
        // Battery died after the last event at 50; the phone came back at 900.
        assertEquals(150L, total(true, ScreenLog.Kind.OTHER to 50L, ScreenLog.Kind.STARTUP to 900L))
        assertEquals(100L, total(true, ScreenLog.Kind.STARTUP to 900L, ScreenLog.Kind.ON to 900L))
        assertEquals(300L, total(true, ScreenLog.Kind.OFF to 200L, ScreenLog.Kind.STARTUP to 900L))
        assertEquals(500L, total(false, ScreenLog.Kind.ON to 100L, ScreenLog.Kind.OFF to 600L))
    }

    @Test fun stateSurvivesSaving() {
        val s = run(r(0, 100, plug = true, uah = 5_000_000), r(1, 100), r(30, 91, uah = 4_500_000), r(40, 91, plug = true, uah = 4_500_000),
            r(50, 92, plug = true, uah = 4_550_000), r(60, 100, plug = true, full = true, uah = 5_000_000))
        assertEquals(s, StateCodec.decode(StateCodec.encode(s)))
        assertFalse(StateCodec.needsRepair(StateCodec.encode(s)))
        assertTrue(StateCodec.needsRepair("{}"))
        assertEquals(EngineState(), StateCodec.decode(StateCodec.encode(EngineState())))
    }
}
