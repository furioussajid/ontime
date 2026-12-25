package com.ontime.battery.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Listens for screen and battery events, and looks again every minute while the processor is already
 * awake. It holds no wake locks and never wakes a sleeping phone.
 */
class TrackerService : Service() {
    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private lateinit var tracker: Tracker

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = tracker.onEvent()
    }

    private val poll = object : Runnable {
        override fun run() {
            tracker.poll(POLL_MS)
            handler.postDelayed(this, POLL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val notes = Notes(this)
        ServiceCompat.startForeground(
            this, Notes.ID_ONGOING, notes.ongoing(null),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )
        thread = HandlerThread("tracker", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
        handler = Handler(thread.looper)
        tracker = Tracker(this, notes)
        handler.post { tracker.start() }
        handler.postDelayed(poll, POLL_MS)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        ContextCompat.registerReceiver(this, receiver, filter, null, handler, ContextCompat.RECEIVER_NOT_EXPORTED)
        scheduleCheck()
    }

    /**
     * Some phones stop background apps even when they show a notification. This alarm makes Android
     * deliver a start command, which takes a reading and restarts tracking if it was stopped. Phones
     * that freeze apps hold the alarm too; then the next reading catches up from Android's screen log.
     * It is not a wake-up alarm: on a sleeping phone it waits until something else wakes it.
     */
    private fun scheduleCheck() {
        val intent = Intent(this, TrackerService::class.java).setAction(CHECK)
        val pending = PendingIntent.getForegroundService(this, 2, intent, PendingIntent.FLAG_IMMUTABLE)
        getSystemService(AlarmManager::class.java).setInexactRepeating(
            AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + CHECK_MS, CHECK_MS, pending,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START_MANUAL -> handler.post { tracker.startManual() }
            REFRESH -> handler.post { tracker.refresh() }
            CHECK -> handler.post { tracker.onEvent() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        unregisterReceiver(receiver)
        handler.removeCallbacks(poll)
        handler.post { tracker.saveNow() }
        thread.quitSafely()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val START_MANUAL = "com.ontime.battery.START_MANUAL"
        const val REFRESH = "com.ontime.battery.REFRESH"
        private const val CHECK = "com.ontime.battery.CHECK"
        private const val POLL_MS = 60_000L
        private const val CHECK_MS = AlarmManager.INTERVAL_FIFTEEN_MINUTES

        fun send(context: Context, action: String? = null) = ContextCompat.startForegroundService(
            context, Intent(context, TrackerService::class.java).setAction(action),
        )
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> TrackerService.send(context)
        }
    }
}
