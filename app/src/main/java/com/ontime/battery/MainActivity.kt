package com.ontime.battery

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ontime.battery.data.Prefs
import com.ontime.battery.data.Usage
import com.ontime.battery.service.Live
import com.ontime.battery.service.TrackerService
import com.ontime.battery.ui.OnTimeTheme
import com.ontime.battery.ui.SetupItem
import com.ontime.battery.ui.Shell
import com.ontime.battery.ui.open

class MainActivity : ComponentActivity() {
    private var setup by mutableStateOf(emptyList<SetupItem>())
    private var usageAllowed by mutableStateOf(true)
    private val prefs by lazy { Prefs(this) }
    private val usage by lazy { Usage(this) }

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // After two refusals Android stops showing the prompt, so go to the settings page.
        if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
            open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
        check()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val live by Live.state.collectAsStateWithLifecycle()
            OnTimeTheme {
                Shell(live, setup, usageAllowed, ::openUsageAccess) {
                    TrackerService.send(this, TrackerService.START_MANUAL)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        check()
        TrackerService.send(this, TrackerService.REFRESH)
        // If the app was frozen, the service notices just after it wakes.
        window.decorView.postDelayed(::check, 2_000)
    }

    private val vivo = Build.MANUFACTURER.lowercase() in setOf("vivo", "iqoo")

    private fun appUri() = Uri.fromParts("package", packageName, null)

    private fun openUsageAccess() = open(
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, appUri()),
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
    )

    @SuppressLint("BatteryLife")
    private fun check() {
        usageAllowed = usage.allowed()
        setup = buildList {
            if (!usageAllowed) add(
                SetupItem("Usage access", "Shows which apps drain the battery", "Allow", ::openUsageAccess),
            )
            if (!getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) add(
                SetupItem("Run in background", "Stops Android from ending the count", "Allow") {
                    open(
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, appUri()),
                        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                    )
                },
            )
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) add(
                SetupItem("Notifications", "Live screen-on time and heat alerts", "Allow") {
                    askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                },
            )
            val frozen = prefs.frozenAt
            if (System.currentTimeMillis() - frozen < 86_400_000) add(
                SetupItem(
                    "Your phone is pausing OnTime",
                    if (vivo) "Open Battery life, then Background power consumption management, and choose High background power usage"
                    else "In the battery settings for OnTime, allow unrestricted background use",
                    "Open",
                ) {
                    // Comes back by itself if the phone does it again.
                    prefs.frozenAt = 0
                    open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appUri()))
                },
            )
            // These makers have an extra autostart switch that apps cannot read, so ask once.
            if (Build.MANUFACTURER.lowercase() in setOf("vivo", "iqoo", "xiaomi", "oppo", "realme", "oneplus") && !prefs.autostartDone) add(
                SetupItem("Autostart", "Turn it on in this phone's app settings so counting resumes after a restart", "Open") {
                    prefs.autostartDone = true
                    open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appUri()))
                },
            )
        }
    }
}
