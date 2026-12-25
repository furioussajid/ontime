package com.ontime.battery.service

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import com.ontime.battery.core.*
import com.ontime.battery.data.*

/** Turns system events into engine steps and saves the results. Runs on one background thread. */
class Tracker(private val context: Context, private val notes: Notes) {
    private val prefs = Prefs(context)
    private val db = Db.get(context)
    private val usage = Usage(context)
    private val battery = context.getSystemService(BatteryManager::class.java)
    private val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    private var state = EngineState()
    private val power = context.getSystemService(PowerManager::class.java)
    private var savedAt = 0L
    private var revision = 0
    private var info: Intent? = null

    // Recent screen-on drain, for the fast-drain alert.
    private var windowMs = 0L
    private var windowDrop = 0.0

    private var uptimeAt = 0L
    private var polledAt = 0L
    private var charge: ChargeLog? = null
    private var collectedAt = 0L
    private var restsAt = 0L

    fun start() {
        polledAt = SystemClock.uptimeMillis()
        val repair = prefs.needsRepair()
        state = prefs.loadState()
        if (repair) repairSession()
        charge = prefs.loadCharge()
        val r = read(sticky()) ?: return
        val last = state.last
        if (last == null) {
            usage.startFrom(r.wall)
            db.addLevel(LevelPoint(r.wall, r.level, r.plugged))
            commit(Engine.step(state, r), r, null)
        } else {
            usage.startFrom(last.wall)
            apply(r, restarted = true)
        }
        db.prune(r.wall)
        notes.showOngoing(state)
    }

    /** Version 1.0 counted screen-off time as screen-on. Android still has the real times, so put them back. */
    private fun repairSession() {
        val old = state.session ?: return
        val on = usage.screenOnMs(old.start, old.end, usage.wasScreenOn(old.start)) ?: return
        state = Engine.repair(state, on)
        if (old.onDrop > 0) db.scaleDrain(old.start, state.session!!.onDrop / old.onDrop)
        prefs.saveState(state)
    }

    /**
     * Events may arrive late or not at all if the phone freezes the app, so an event is only a hint
     * to look: the values always come from the system's current state.
     */
    fun onEvent() {
        read(sticky())?.let { apply(it) }
    }

    /** Runs every minute while the processor is awake. Uptime stands still in deep sleep, so a long pause means the app was frozen. */
    fun poll(everyMs: Long) {
        val up = SystemClock.uptimeMillis()
        if (up - polledAt > everyMs + FROZEN_MS) prefs.frozenAt = System.currentTimeMillis()
        polledAt = up
        onEvent()
        if (SystemClock.elapsedRealtime() - restsAt > 3_600_000) findRests()
    }

    /** Brings stored app times up to date, for when a screen opens. */
    fun refresh() {
        val r = read(sticky()) ?: return
        val before = state
        apply(r, force = true)
        findRests()
        if (before.session != null && !r.plugged) {
            state.session?.let { db.addAppTime(it.start, usage.collect(r.wall), tempC()) }
            revision++
        }
        publish()
    }

    fun startManual() {
        val r = read(sticky()) ?: return
        val before = state
        collectApps(before, r)
        val step = Engine.startManual(state, r, before.last?.let { span(it, r, false) })
        usage.startFrom(r.wall)
        commit(step, r, before)
        db.addLevel(LevelPoint(r.wall, r.level, r.plugged))
        revision++
        save(r)
        publish()
        notes.showOngoing(state)
    }

    private fun span(last: Reading, r: Reading, restarted: Boolean): Span {
        val sameBoot = last.boot == r.boot
        // Counting back from now keeps this right if the clock was changed.
        val from = if (sameBoot) r.wall - (r.elapsed - last.elapsed).coerceAtLeast(0) else last.wall
        usage.screenOnMs(from, r.wall, last.screenOn)?.let { return Span(it) }
        if (restarted) return Span(null)
        // Without usage access: the screen cannot have been on while the processor slept.
        val awake = (SystemClock.uptimeMillis() - uptimeAt).coerceAtLeast(0)
        return Span(if (last.screenOn) minOf(awake, r.elapsed - last.elapsed) else 0)
    }

    private fun apply(r: Reading, restarted: Boolean = false, force: Boolean = false) {
        val before = state
        val last = before.last ?: return
        val levelChanged = last.level != r.level
        val plugChanged = last.plugged != r.plugged
        val screenChanged = last.screenOn != r.screenOn
        val quiet = !levelChanged && !plugChanged && !screenChanged && !restarted && !force
        if (quiet && r.elapsed - last.elapsed < 30_000) {
            publish()
            return
        }

        val due = r.plugged && r.elapsed - collectedAt > 300_000
        if (levelChanged || plugChanged || restarted || due || (screenChanged && !r.screenOn)) collectApps(before, r)
        commit(Engine.step(before, r, span(last, r, restarted)), r, before)

        if (levelChanged || plugChanged) {
            db.addLevel(LevelPoint(r.wall, r.level, r.plugged))
            revision++
        }
        val newSession = before.session?.start != state.session?.start
        if (newSession || (plugChanged && !r.plugged)) usage.startFrom(r.wall)
        val important = levelChanged || plugChanged || screenChanged || newSession || restarted
        if (important || r.elapsed - savedAt > 60_000) save(r)
        publish()
        // Nobody sees the notification while the screen is off.
        if (r.screenOn) notes.showOngoing(state)
        notes.checkHeat(tempC(), r.plugged, r.elapsed)
    }

    private fun collectApps(before: EngineState, r: Reading) {
        collectedAt = r.elapsed
        val times = usage.collect(r.wall)
        if (before.last?.plugged == true) db.addChargeUse(localDay(r.wall), times, tempC())
        else before.session?.let { db.addAppTime(it.start, times, tempC()) }
    }

    private fun commit(step: Step, r: Reading, before: EngineState?) {
        val old = before?.session
        if (old != null && step.onDropAdded > 0) db.shareDrop(old.start, step.onDropAdded, Wear.heatFactor(tempC()))
        step.finished?.let {
            db.saveSession(it)
            revision++
            val count = db.sessionCount()
            if (count % REPORT_EVERY == 0) notes.wearReport(count)
        }
        if (step.capacity.isNotEmpty()) {
            step.capacity.forEach(db::addCapacity)
            revision++
        }
        followCharge(before?.last, r, step.capacity)
        state = step.state
        uptimeAt = SystemClock.uptimeMillis()

        if (r.plugged) {
            windowMs = 0
            windowDrop = 0.0
            return
        }
        windowMs += step.onMsAdded
        windowDrop += step.onDropAdded
        if (windowDrop >= 4) {
            val now = Estimates.rate(windowMs, windowDrop, minMs = 60_000)
            val usual = if (state.lifeOnDrop >= 30) Estimates.rate(state.lifeOnMs, state.lifeOnDrop) else null
            if (now != null && usual != null && now > 15 && now > usual * 1.8) {
                notes.fastDrain(now, usual, r.elapsed)
            }
            windowMs = 0
            windowDrop = 0.0
        }
    }

    private fun save(r: Reading) {
        savedAt = r.elapsed
        saveNow()
    }

    fun saveNow() {
        prefs.saveState(state)
        prefs.saveCharge(charge)
    }

    private fun followCharge(last: Reading?, r: Reading, measured: List<CapacitySample>) {
        val i = info
        val mv = i?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val volts = if (mv > 1000) mv / 1000.0 else mv.toDouble()
        val (now, done) = ChargeLog.next(charge, last, r, Plug(tempC(), volts, i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0))
        charge = now
        if (done != null) {
            notes.clearCharge()
            if (done.worthKeeping) {
                db.saveCharge(
                    done, measured.firstOrNull { it.weight == CapacitySample.FULL }?.mah,
                    measured.firstOrNull { it.weight in 50 until CapacitySample.FULL }?.mah,
                )
                revision++
                if (prefs.testRunning) testProgress(done)
            }
        }
        if (now == null) return
        val alarm = prefs.alarmLevel
        // The test needs a full charge, so the alarm waits until it is over.
        if (prefs.testRunning) {
            if (!now.reminded && now.countsForTest && r.wall - now.fullAt!! >= TOP_UP_MS) {
                notes.testChargeDone()
                charge = now.copy(reminded = true)
            }
        } else if (alarm > 0 && !now.alarmed && now.startLevel < alarm && r.level >= alarm) {
            notes.chargeAlarm(r.level)
            charge = now.copy(alarmed = true)
        }
    }

    private fun testProgress(done: ChargeLog) {
        val good = db.charges(prefs.testSince).filter { it.countsForTest && it.start >= prefs.testSince }
        val latest = good.firstOrNull { it.start == done.start }
        if (latest == null) {
            if (done.start >= prefs.testSince) done.testMiss(measured = false)?.let(notes::testMissed)
            return
        }
        if (good.size >= ChargeLog.TEST_CHARGES) prefs.testEnd = latest.end
        notes.testStep(good.size, latest.readMah!!)
    }

    /** Looks back through Android's screen log for long rests, such as last night. */
    private fun findRests() {
        restsAt = SystemClock.elapsedRealtime()
        val now = System.currentTimeMillis()
        val from = now - 36 * 3_600_000L
        val points = db.levels(from - 12 * 3_600_000L)
        if (points.isEmpty()) return
        val levels = points.map { it.wall to it.level }
        for ((start, end) in Rests.find(usage.screenChanges(from, now), now)) {
            // Nothing was recorded that early, so the start level is unknown.
            if (start < points.first().wall) continue
            val a = Rests.levelAt(levels, start) ?: continue
            val b = Rests.levelAt(levels, end) ?: continue
            val charged = points.any { it.plugged && it.wall in start..end } ||
                points.lastOrNull { it.wall <= start }?.plugged == true || b > a
            db.saveRest(localDay(end), Rest(start, end, a, b, charged))
        }
        revision++
    }

    private fun localDay(wall: Long) = (wall + java.util.TimeZone.getDefault().getOffset(wall)) / 86_400_000

    private fun publish() {
        val i = info ?: return
        val cycles = if (Build.VERSION.SDK_INT >= 34) {
            i.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1).takeIf { it > 0 }
        } else null
        Live.state.value = LiveState(
            state, tempC(), i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0),
            i.getIntExtra(BatteryManager.EXTRA_HEALTH, 0), cycles, revision, charge,
        )
    }

    private fun tempC() = (info?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f

    private fun sticky(): Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    private fun read(i: Intent?): Reading? {
        i ?: return null
        val raw = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (raw < 0 || scale <= 0) return null
        info = i
        val level = raw * 100 / scale
        val counter = battery.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        return Reading(
            elapsed = SystemClock.elapsedRealtime(),
            wall = System.currentTimeMillis(),
            boot = boot,
            level = level,
            plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0,
            full = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0) == BatteryManager.BATTERY_STATUS_FULL,
            screenOn = power.isInteractive,
            uah = Estimates.normalizeUah(counter, level),
        )
    }

    companion object {
        private const val FROZEN_MS = 120_000L
        private const val TOP_UP_MS = 30L * 60_000

        /** Sessions in one wear report. */
        const val REPORT_EVERY = 5
    }
}
