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
    private var screenOn = false
    private var savedAt = 0L
    private var revision = 0
    private var info: Intent? = null

    // Recent screen-on drain, for the fast-drain alert.
    private var windowMs = 0L
    private var windowDrop = 0.0

    fun start() {
        state = prefs.loadState()
        screenOn = context.getSystemService(PowerManager::class.java).isInteractive
        val r = read(sticky()) ?: return
        val last = state.last
        if (last == null) {
            usage.startFrom(r.wall)
            db.addLevel(LevelPoint(r.wall, r.level, r.plugged))
            commit(Engine.step(state, r), r, null)
        } else {
            val brief = last.boot == r.boot && r.elapsed - last.elapsed in 0..60_000
            val gap = if (brief) null else Gap(usage.screenOnMs(last.wall, r.wall, last.screenOn))
            usage.startFrom(last.wall)
            apply(r, gap)
        }
        db.prune(r.wall)
        notes.showOngoing(state)
    }

    fun onBroadcast(intent: Intent) {
        when (intent.action) {
            Intent.ACTION_SCREEN_ON -> screenOn = true
            Intent.ACTION_SCREEN_OFF -> screenOn = false
        }
        val source = if (intent.action == Intent.ACTION_BATTERY_CHANGED) intent else sticky()
        read(source)?.let { apply(it, null) }
    }

    /** Brings stored app times up to date, for when a screen opens. */
    fun refresh() {
        val r = read(sticky()) ?: return
        val before = state
        apply(r, null)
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
        val step = Engine.startManual(state, r)
        usage.startFrom(r.wall)
        commit(step, r, before)
        db.addLevel(LevelPoint(r.wall, r.level, r.plugged))
        revision++
        save(r)
        publish()
        notes.showOngoing(state)
    }

    private fun apply(r: Reading, gap: Gap?) {
        val before = state
        val last = before.last ?: return
        val levelChanged = last.level != r.level
        val plugChanged = last.plugged != r.plugged
        val screenChanged = last.screenOn != r.screenOn

        if (levelChanged || plugChanged || gap != null || (screenChanged && !r.screenOn)) collectApps(before, r)
        commit(Engine.step(before, r, gap), r, before)

        if (levelChanged || plugChanged) {
            db.addLevel(LevelPoint(r.wall, r.level, r.plugged))
            revision++
        }
        val newSession = before.session?.start != state.session?.start
        if (newSession || (plugChanged && !r.plugged)) usage.startFrom(r.wall)
        val important = levelChanged || plugChanged || screenChanged || newSession || gap != null
        if (important || r.elapsed - savedAt > 60_000) save(r)
        publish()
        // Nobody sees the notification while the screen is off.
        if (r.screenOn && important) notes.showOngoing(state)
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
            screenOn = screenOn,
            uah = Estimates.normalizeUah(counter, level),
        )
    }
}
