package com.ontime.battery

import com.ontime.battery.core.*
import com.ontime.battery.data.Export
import com.ontime.battery.data.StateCodec
import org.junit.Assert.*
import org.junit.Test

class ChargeTest {
    private val min = 60_000L
    private val h = 60 * min
    private fun r(m: Long, level: Int, plug: Boolean, uah: Long? = null, full: Boolean = false) =
        Reading(m * min, 1_000_000 + m * min, 1, level, plug, full, false, uah)

    private fun play(vararg rs: Reading, temp: Float = 30f): Pair<ChargeLog?, List<ChargeLog>> {
        var cur: ChargeLog? = null
        var last: Reading? = null
        val done = ArrayList<ChargeLog>()
        for (x in rs) {
            val (now, end) = ChargeLog.next(cur, last, x, Plug(temp, 4.0, 1))
            cur = now
            end?.let { done += it }
            last = x
        }
        return cur to done
    }

    @Test fun speedIsMeasuredFromChargeAdded() {
        // 1000 mAh in 30 minutes at 4 V is 8 W.
        val (now, _) = play(r(0, 20, true, 1_000_000), r(30, 40, true, 2_000_000))
        assertEquals(8.0, now!!.nowW!!, 1e-6)
        assertEquals(8.0, now.avgW!!, 1e-6)
        assertEquals(8.0, now.peakW, 1e-6)
    }

    @Test fun topUpAtFullDoesNotLowerAverage() {
        val (now, _) = play(
            r(0, 20, true, 1_000_000), r(30, 60, true, 3_000_000),
            r(40, 100, true, 5_000_000, full = true), r(100, 100, true, 5_000_000, full = true),
        )
        assertEquals(16.0, now!!.avgW!!, 1e-6)
        assertTrue(now.countsForTest)
    }

    @Test fun testNeedsDeepAndCompleteCharge() {
        assertFalse(play(r(0, 45, true), r(60, 100, true, full = true)).first!!.countsForTest)
        assertFalse(play(r(0, 10, true), r(60, 90, true)).first!!.countsForTest)
    }

    @Test fun testSaysWhyAChargeDidNotCount() {
        val c = ChargeLog(0, 10, 1, endLevel = 100, fullAt = 5)
        assertNull(c.testMiss(true))
        assertNotNull(c.testMiss(false))
        assertTrue(c.copy(fullAt = null).testMiss(true)!!.contains("not running"))
        assertTrue(c.copy(fullAt = null, endLevel = 80).testMiss(true)!!.contains("80%"))
        assertTrue(c.copy(startLevel = 50).testMiss(true)!!.contains("50%"))
        assertNull("short top-up", ChargeLog(0, 50, 1, endLevel = 70).testMiss(true))
    }

    @Test fun chargeSleptThroughIsKept() {
        val (now, done) = play(r(0, 20, false), r(300, 95, false))
        assertNull(now)
        assertEquals(20, done.single().startLevel)
        assertEquals(95, done.single().endLevel)
        assertNull(done.single().avgW)
        val late = play(r(0, 15, false, 800_000), r(300, 90, true, 4_700_000)).first!!
        assertEquals("start seen before plugging in", 15, late.startLevel)
    }

    @Test fun hotTimeIsCounted() {
        assertEquals(4 * min, play(r(0, 20, true), r(2, 21, true), r(4, 22, true), temp = 40f).first!!.hotMs)
        assertEquals(0L, play(r(0, 20, true), r(4, 22, true), temp = 35f).first!!.hotMs)
    }

    @Test fun chargeSurvivesSaving() {
        val c = play(r(0, 20, true, 1_000_000), r(30, 40, true, 2_000_000)).first!!
        assertEquals(c, StateCodec.decodeCharge(StateCodec.encodeCharge(c)))
        val bare = ChargeLog(5, 20, 0)
        assertEquals(bare, StateCodec.decodeCharge(StateCodec.encodeCharge(bare)))
    }

    @Test fun findsSleepAtAnyHourIgnoringGlances() {
        val changes = listOf(0L to true, 1 * h to false, 4 * h to true, 4 * h + min to false, 8 * h to true, 9 * h to false, 11 * h to true)
        assertEquals(listOf(1 * h to 8 * h), Rests.find(changes, 12 * h))
        assertTrue("still asleep", Rests.find(listOf(0L to false), 9 * h).isEmpty())
        assertTrue("only a glance so far", Rests.find(listOf(0L to false, 6 * h to true), 6 * h + min).isEmpty())
        assertEquals(1, Rests.find(listOf(0L to false, 6 * h to true), 6 * h + 10 * min).size)
    }

    @Test fun readsLevelBetweenPoints() {
        val pts = listOf(0L to 60, 10L to 50)
        assertEquals(55.0, Rests.levelAt(pts, 5)!!, 1e-9)
        assertEquals(50.0, Rests.levelAt(pts, 20)!!, 1e-9)
        assertEquals(1.0, Rest(0, 7 * h, 57.0, 50.0, false).perHour, 1e-9)
    }

    @Test fun csvQuoting() {
        assertEquals("a", Export.quote("a"))
        assertEquals("\"a,\"\"b\"\"\"", Export.quote("a,\"b\""))
        assertEquals("'=1+1", Export.quote("=1+1"))
        assertEquals("-5", Export.quote("-5"))
    }
}
