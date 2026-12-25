package com.ontime.battery.data

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import android.os.SystemClock
import com.ontime.battery.core.ScreenLog

/** Reads Android's usage history. Every call returns nothing useful without usage access. */
class Usage(private val context: Context) {
    private val stats = context.getSystemService(UsageStatsManager::class.java)
    private var cursor = 0L
    private var current: String? = null

    fun allowed(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** Starts counting app time from [wall], finding which app is already open. */
    fun startFrom(wall: Long) {
        cursor = wall
        current = null
        if (!allowed()) return
        each(wall - 2 * 3_600_000, wall) { type, pkg, _ -> track(type, pkg) }
    }

    /** Foreground time per app since the previous call. */
    fun collect(to: Long): Map<String, Long> {
        if (to <= cursor) return emptyMap()
        if (!allowed()) {
            cursor = to
            current = null
            return emptyMap()
        }
        val out = HashMap<String, Long>()
        var from = cursor
        var alive = cursor
        fun close(at: Long) {
            current?.let { if (at > from) out.merge(it, at - from, Long::plus) }
            from = maxOf(from, at)
        }
        each(cursor, to) { type, pkg, at ->
            // No shutdown event before a start-up: stop at the last event, not after the power-off.
            if (type == UsageEvents.Event.DEVICE_STARTUP) {
                close(alive)
                current = null
            }
            close(at)
            alive = at
            track(type, pkg)
        }
        close(to)
        cursor = to
        return out
    }

    /** Every moment the screen went on or off. */
    fun screenChanges(from: Long, to: Long): List<Pair<Long, Boolean>> {
        if (!allowed()) return emptyList()
        val out = ArrayList<Pair<Long, Boolean>>()
        each(from, to) { type, _, at ->
            when (type) {
                UsageEvents.Event.SCREEN_INTERACTIVE, UsageEvents.Event.DEVICE_STARTUP -> out += at to true
                UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN -> out += at to false
            }
        }
        return out
    }

    /** Whether the screen was on at a past moment, judged by the last change before it. */
    fun wasScreenOn(wall: Long): Boolean {
        var on = false
        each(wall - 6 * 3_600_000, wall) { type, _, _ ->
            when (type) {
                UsageEvents.Event.SCREEN_INTERACTIVE -> on = true
                UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN -> on = false
            }
        }
        return on
    }

    /** Screen-on time between two moments, or null without usage access. */
    fun screenOnMs(from: Long, to: Long, onAtStart: Boolean): Long? {
        if (!allowed()) return null
        val log = ScreenLog(from, onAtStart)
        each(from, to) { type, _, at ->
            val kind = when (type) {
                UsageEvents.Event.SCREEN_INTERACTIVE -> ScreenLog.Kind.ON
                UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN -> ScreenLog.Kind.OFF
                UsageEvents.Event.DEVICE_STARTUP -> ScreenLog.Kind.STARTUP
                else -> ScreenLog.Kind.OTHER
            }
            log.add(kind, at)
        }
        return log.total(to)
    }

    private fun track(type: Int, pkg: String?) {
        when (type) {
            UsageEvents.Event.ACTIVITY_RESUMED -> current = pkg
            UsageEvents.Event.ACTIVITY_PAUSED -> if (pkg == current) current = null
            UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN,
            UsageEvents.Event.DEVICE_STARTUP -> current = null
        }
    }

    /**
     * Events in time order. Android logs its own start-up event late, after other events from the new
     * boot, so the real boot time is worked out from the uptime clock and reported as a start-up.
     */
    private inline fun each(from: Long, to: Long, block: (Int, String?, Long) -> Unit) {
        val boot = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        var bootPending = boot in (from + 1)..to
        val events = stats.queryEvents(from, to) ?: return
        val e = UsageEvents.Event()
        while (true) {
            val more = events.getNextEvent(e)
            if (bootPending && (!more || e.timeStamp >= boot)) {
                bootPending = false
                block(UsageEvents.Event.DEVICE_STARTUP, null, boot)
            }
            if (!more) break
            block(e.eventType, e.packageName, e.timeStamp)
        }
    }
}
