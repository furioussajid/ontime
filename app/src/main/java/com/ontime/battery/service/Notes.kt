package com.ontime.battery.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import androidx.core.app.NotificationCompat
import com.ontime.battery.MainActivity
import com.ontime.battery.R
import com.ontime.battery.core.ChargeLog
import com.ontime.battery.core.EngineState
import com.ontime.battery.ui.duration
import kotlin.math.roundToInt

class Notes(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var heatAt = -HOUR
    private var drainAt = -HOUR
    private var shown: List<Any?>? = null

    init {
        manager.createNotificationChannel(
            NotificationChannel(ONGOING, "Tracking", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shows the running screen-on time"
                setShowBadge(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(ALERTS, "Battery alerts", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Overheating, unusually fast drain and finished reports"
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHARGE, "Charge alarm", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Sounds at the level you choose"
                enableVibration(true)
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                )
            },
        )
    }

    fun ongoing(s: EngineState?): Notification {
        val b = NotificationCompat.Builder(context, ONGOING)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentIntent(open())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        val session = s?.session
        val last = s?.last
        if (session == null || last == null) {
            return b.setContentTitle("Waiting for a full charge")
                .setContentText("Charge to 100%, or start counting now.")
                .setShowWhen(false)
                .addAction(0, "Count from now", startNow())
                .build()
        }
        b.setContentText("${session.startLevel}% to ${last.level}%")
            .addAction(0, "Count from ${last.level}%", startNow())
        if (last.plugged) {
            b.setContentTitle("Paused while charging").setShowWhen(false)
        } else {
            // Not a ticking clock: the system would keep it running while the screen is off.
            b.setContentTitle("Screen on: ${duration(session.onMs)}").setShowWhen(false)
        }
        return b.build()
    }

    /** Posts only when the visible text would change. */
    fun showOngoing(s: EngineState) {
        val key = listOf(s.session?.start, s.session?.onMs?.div(60_000), s.last?.level, s.last?.plugged)
        if (key == shown) return
        shown = key
        manager.notify(ID_ONGOING, ongoing(s))
    }

    fun checkHeat(tempC: Float, plugged: Boolean, now: Long) {
        val limit = if (plugged) 42f else 45f
        if (tempC < limit || now - heatAt < HOUR) return
        heatAt = now
        alert(
            ID_HEAT, "Battery is ${tempC.roundToInt()}°C",
            if (plugged) "Remove the case, stop heavy use, or unplug until it cools."
            else "Close heavy apps and move the phone somewhere cooler.",
        )
    }

    fun fastDrain(now: Double, usual: Double, at: Long) {
        if (at - drainAt < HOUR) return
        drainAt = at
        alert(
            ID_DRAIN, "Battery is dropping fast",
            "${now.roundToInt()}% per hour, usually ${usual.roundToInt()}%. Open Apps to see what is using it.",
        )
    }

    fun chargeAlarm(level: Int) = manager.notify(
        ID_CHARGE,
        build(CHARGE, "Battery is at $level%", "Unplug now to reduce wear.")
            .setCategory(NotificationCompat.CATEGORY_ALARM).setPriority(NotificationCompat.PRIORITY_HIGH).build(),
    )

    fun testChargeDone() = manager.notify(
        ID_CHARGE, build(ALERTS, "Capacity test: this charge is complete", "You can unplug now.").build(),
    )

    fun clearCharge() = manager.cancel(ID_CHARGE)

    fun testStep(done: Int, mah: Double) = alert(
        ID_TEST,
        if (done >= ChargeLog.TEST_CHARGES) "Your capacity report is ready" else "Capacity test: $done of ${ChargeLog.TEST_CHARGES} done",
        "This charge measured ${mah.roundToInt()} mAh. " +
            if (done >= ChargeLog.TEST_CHARGES) "Open Health to see the report." else "Next time, start again at ${ChargeLog.TEST_START}% or lower.",
    )

    fun testMissed(why: String) = alert(ID_TEST, "Capacity test: this charge did not count", why)

    fun wearReport(sessions: Int) = alert(
        ID_REPORT, "Your battery wear report is ready",
        "$sessions sessions recorded. Open Health to see which apps wear the battery most.",
    )

    private fun alert(id: Int, title: String, text: String) = manager.notify(
        id,
        build(ALERTS, title, text).build(),
    )

    private fun build(channel: String, title: String, text: String) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_stat)
        .setContentTitle(title).setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setContentIntent(open()).setAutoCancel(true)

    private fun open() = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun startNow() = PendingIntent.getService(
        context, 1,
        Intent(context, TrackerService::class.java).setAction(TrackerService.START_MANUAL),
        PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val ID_ONGOING = 1
        private const val ID_HEAT = 2
        private const val ID_DRAIN = 3
        private const val ID_REPORT = 4
        private const val ID_CHARGE = 5
        private const val ID_TEST = 6
        private const val CHARGE = "charge"
        private const val ONGOING = "ongoing"
        private const val ALERTS = "alerts"
        private const val HOUR = 3_600_000L
    }
}
