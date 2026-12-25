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

    fun start() {
        polledAt = SystemClock.uptimeMillis()
        val repair = prefs.needsRepair()
        state = prefs.loadState()
        if (repair) repairSession()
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
    }

    /** Brings stored app times up to date, for when a screen opens. */
    fun refresh() {
        val r = read(sticky()) ?: return
        val before = state
        apply(r, force = true)
        if (before.session != null && !r.plugged) {
            state.session?.let { db.addAppTime(it.start, usage.collect(r.wall)) }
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

        if (levelChanged || plugChanged || restarted || (screenChanged && !r.screenOn)) collectApps(before, r)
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
        val session = before.session ?: return
        if (before.last?.plugged == false) db.addAppTime(session.start, usage.collect(r.wall))
    }

    private fun commit(step: Step, r: Reading, before: EngineState?) {
        val old = before?.session
        if (old != null && step.onDropAdded > 0) db.shareDrop(old.start, step.onDropAdded)
        step.finished?.let { db.saveSession(it); revision++ }
        step.capacity?.let { db.addCapacity(it); revision++ }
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
        prefs.saveState(state)
    }

    fun saveNow() = prefs.saveState(state)

    private fun publish() {
        val i = info ?: return
        val cycles = if (Build.VERSION.SDK_INT >= 34) {
            i.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1).takeIf { it > 0 }
        } else null
        Live.state.value = LiveState(
            state, tempC(), i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0),
            i.getIntExtra(BatteryManager.EXTRA_HEALTH, 0), cycles, revision,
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

    private companion object {
        const val FROZEN_MS = 120_000L
    }
}
