package com.ontime.battery.ui

import android.os.BatteryManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ontime.battery.core.ChargeLog
import com.ontime.battery.data.AppDrain
import com.ontime.battery.data.Charge
import com.ontime.battery.data.ChargeUse
import com.ontime.battery.data.Db
import com.ontime.battery.data.Prefs
import com.ontime.battery.service.LiveState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

private class ChargeData(val charges: List<Charge>, val use: List<ChargeUse>, val rows: List<AppRow>)

private fun watts(w: Double) = if (w < 9.95) String.format(Locale.US, "%.1f W", w) else "${w.roundToInt()} W"

private fun source(type: Int) = when (type) {
    BatteryManager.BATTERY_PLUGGED_AC -> "Wall charger"
    BatteryManager.BATTERY_PLUGGED_USB -> "USB"
    BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
    else -> "Charge"
}

@Composable
fun ChargeScreen(live: LiveState) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { Prefs(context) }
    var alarm by remember { mutableIntStateOf(prefs.alarmLevel) }
    var edits by remember { mutableIntStateOf(0) }
    var naming by remember { mutableStateOf<Charge?>(null) }
    val data by produceState<ChargeData?>(null, live.revision, edits) {
        value = withContext(Dispatchers.IO) {
            val db = Db.get(context)
            val use = db.chargeUse(System.currentTimeMillis() / 86_400_000 - 30)
            ChargeData(db.charges(limit = 30), use, use.map { load(context, AppDrain(it.pkg, it.ms, 0.0)) })
        }
    }
    val d = data ?: return
    val now = live.charge
    val best = d.charges.maxByOrNull { it.peakW }?.takeIf { it.peakW > 0 }

    Page {
        Text("Charging", style = Type.title, color = p.ink)
        Card {
            if (now == null) {
                Text("Not charging", style = Type.figure, color = p.ink)
                Text("Plug in to check a charger's real speed.", Modifier.padding(top = 6.dp), style = Type.body, color = p.soft)
            } else {
                val w = now.nowW
                Text(source(now.type), style = Type.strong, color = p.ink)
                if (w == null) {
                    Text("Measuring", style = Type.hero, color = p.ink)
                    Text("The speed appears after about a minute.", style = Type.body, color = p.soft)
                } else {
                    Text(watts(w.coerceAtLeast(0.0)), style = Type.hero, color = p.ink)
                    Text(verdict(w, now, live.engine.last?.level ?: 0, best), style = Type.body, color = p.ink)
                }
                Fact("This charge", "${now.startLevel}% to ${live.engine.last?.level}%", Modifier.padding(top = 14.dp))
                Fact("Time plugged in", duration(now.end - now.start), Modifier.padding(top = 10.dp))
                if (now.peakW > 0) Fact("Fastest this charge", watts(now.peakW), Modifier.padding(top = 10.dp))
                Fact("Hottest this charge", "${now.maxTempC.roundToInt()}°C", Modifier.padding(top = 10.dp))
            }
        }

        Card {
            SwitchRow(
                "Charge alarm",
                if (prefs.testRunning) "Waiting: the capacity test needs full charges" else "Sounds when the battery reaches your level",
                alarm > 0,
            ) { on ->
                alarm = if (on) 80 else 0
                prefs.alarmLevel = alarm
            }
            if (alarm > 0) {
                Text("$alarm%", Modifier.padding(top = 12.dp), style = Type.figure, color = p.ink)
                Slider(
                    alarm.toFloat(), { alarm = (it / 5).roundToInt() * 5 }, valueRange = 50f..100f, steps = 9,
                    onValueChangeFinished = { prefs.alarmLevel = alarm },
                    colors = SliderDefaults.colors(
                        thumbColor = p.sun, activeTrackColor = p.sun, inactiveTrackColor = p.line,
                        activeTickColor = p.sun, inactiveTickColor = p.soft,
                    ),
                )
            }
        }

        Card {
            Text("Used while charging", style = Type.strong, color = p.ink)
            val hot = ChargeLog.HOT_C.roundToInt()
            if (d.rows.isEmpty()) {
                Text(
                    "Apps you use while plugged in appear here, with how warm the battery got.",
                    Modifier.padding(top = 6.dp), style = Type.body, color = p.soft,
                )
            } else {
                Text(
                    if (d.use.any { it.hotMs > 0 }) "Using these while charging pushed the battery to $hot°C or more. That is the habit that ages it fastest."
                    else "The battery stayed below $hot°C. Good.",
                    Modifier.padding(top = 6.dp), style = Type.body, color = p.soft,
                )
                val top = d.use.maxOf { it.ms }.toFloat()
                d.rows.forEachIndexed { i, r ->
                    val u = d.use[i]
                    AppLine(
                        r, "${u.tempC.roundToInt()}°C", u.ms / top, if (u.hotMs > 0) p.alarm else p.leaf,
                        duration(u.ms) + if (u.hotMs >= 60_000) ", hot for ${duration(u.hotMs)}" else "",
                    )
                }
                Text("Last 30 days", Modifier.padding(top = 14.dp), style = Type.small, color = p.soft)
            }
        }

        Card {
            Text("Charger check", style = Type.strong, color = p.ink)
            if (d.charges.isEmpty()) {
                Text(
                    "Finished charges appear here, so you can compare chargers and cables.",
                    Modifier.padding(top = 6.dp), style = Type.body, color = p.soft,
                )
            } else {
                Text("Tap a charge to name the charger.", Modifier.padding(top = 6.dp), style = Type.body, color = p.soft)
                val fastest = d.charges.maxOf { it.peakW }.coerceAtLeast(0.1)
                d.charges.take(10).forEach { c ->
                    Column(Modifier.fillMaxWidth().clickable { naming = c }.padding(top = 16.dp)) {
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                            Text(c.name ?: source(c.type), Modifier.weight(1f), style = Type.strong, color = p.ink)
                            Text(c.avgW?.let { watts(it.coerceAtLeast(0.0)) } ?: "No speed", style = Type.strong, color = p.ink)
                        }
                        Bar((c.peakW / fastest).toFloat(), p.leaf, Modifier.padding(vertical = 6.dp))
                        Text(
                            "${dayAndClock(c.start)}. ${c.startLevel}% to ${c.endLevel}% in ${duration(c.end - c.start)}" +
                                if (c.peakW > 0) ". Fastest ${watts(c.peakW)}, up to ${c.maxTempC.roundToInt()}°C" else "",
                            style = Type.small, color = p.soft,
                        )
                    }
                }
                Text(
                    "Speeds are what reaches the battery, so they are lower than the number printed on the charger. Compare charges that start at a similar level.",
                    Modifier.padding(top = 16.dp), style = Type.small, color = p.soft,
                )
            }
        }
    }

    naming?.let { c ->
        var text by remember(c.start) { mutableStateOf(c.name ?: "") }
        AlertDialog(
            onDismissRequest = { naming = null },
            title = { Text("Name this charger", style = Type.title) },
            text = { OutlinedTextField(text, { text = it.take(30) }, singleLine = true, placeholder = { Text("Bedroom 90 W") }) },
            confirmButton = {
                LinkButton("Save") {
                    naming = null
                    scope.launch {
                        withContext(Dispatchers.IO) { Db.get(context).nameCharge(c.start, text.trim().ifEmpty { null }) }
                        edits++
                    }
                }
            },
            dismissButton = { LinkButton("Cancel") { naming = null } },
        )
    }
}

private fun verdict(w: Double, now: ChargeLog, level: Int, best: Charge?): String = when {
    w < 0.3 && level < 99 -> "The phone uses as much as this charger gives. Try another charger or cable."
    level >= 80 -> "Charging slows down above 80%. That is normal."
    best != null && now.peakW < best.peakW * 0.5 -> "Much slower than your fastest charger, which reached ${watts(best.peakW)}."
    best != null -> "Close to the fastest you have recorded."
    else -> "Finish a few charges to compare chargers."
}
