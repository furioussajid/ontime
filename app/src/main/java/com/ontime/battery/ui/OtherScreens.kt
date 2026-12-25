package com.ontime.battery.ui

import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.ontime.battery.core.CapacitySample
import com.ontime.battery.core.Estimates
import com.ontime.battery.core.Rest
import com.ontime.battery.core.Session
import com.ontime.battery.core.Trigger
import com.ontime.battery.core.Wear
import com.ontime.battery.data.AppDrain
import com.ontime.battery.data.Charge
import com.ontime.battery.data.Db
import com.ontime.battery.data.Habits
import com.ontime.battery.data.Prefs
import com.ontime.battery.data.WearReport
import com.ontime.battery.data.suggestedDesignMah
import com.ontime.battery.service.LiveState
import com.ontime.battery.service.Tracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

private const val DAY = 86_400_000L

// ---------- Apps ----------

internal class AppRow(val label: String, val icon: ImageBitmap?, val drain: AppDrain) {
    val rate = Estimates.rate(drain.ms, drain.drop, minMs = 5 * 60_000, minDrop = 0.5)
}

@Composable
fun AppsScreen(live: LiveState, usageAllowed: Boolean, askUsage: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    var week by rememberSaveable { mutableStateOf(false) }
    val start = live.engine.session?.start
    val rows by produceState<List<AppRow>?>(null, live.revision, start, week) {
        value = withContext(Dispatchers.IO) {
            val since = if (week) System.currentTimeMillis() - 7 * DAY else start ?: Long.MAX_VALUE
            Db.get(context).apps(since).sortedWith(compareByDescending<AppDrain> { it.drop }.thenByDescending { it.ms })
                .take(30).map { load(context, it) }
        }
    }

    Page {
        Text("Apps", style = Type.title, color = p.ink)
        if (!usageAllowed) {
            Card {
                Text("Usage access is off", style = Type.strong, color = p.ink)
                Text(
                    "Android needs your permission before OnTime can see which app is on screen. The data stays on this phone.",
                    Modifier.padding(vertical = 8.dp), style = Type.body, color = p.soft,
                )
                MainButton("Allow usage access", onClick = askUsage)
            }
        } else {
            Row(Modifier.clip(RoundedCornerShape(24.dp)).background(p.card).padding(4.dp)) {
                Choice("This session", !week) { week = false }
                Choice("Last 7 days", week) { week = true }
            }
            val list = rows
            if (list != null && list.isEmpty()) {
                Card {
                    Text("Nothing to show yet", style = Type.strong, color = p.ink)
                    Text(
                        "Apps appear here after a minute on screen while a session is running.",
                        Modifier.padding(top = 6.dp), style = Type.body, color = p.soft,
                    )
                }
            } else if (list != null) {
                val top = list.maxOf { it.drain.drop }.coerceAtLeast(0.1)
                Card {
                    list.forEachIndexed { i, r ->
                        AppLine(
                            r, percent(r.drain.drop), (r.drain.drop / top).toFloat(), p.sun,
                            duration(r.drain.ms) + (r.rate?.let { ", drops ${percent(it)} per hour" } ?: ""),
                            first = i == 0,
                        )
                    }
                }
            }
        }
        Card {
            Text(
                "These are estimates: each drop is shared between the apps that were on screen. Android does not tell apps what others use in the background, but its own battery page shows that.",
                style = Type.small, color = p.soft,
            )
            LinkButton("Open Android battery page", Modifier.padding(top = 4.dp).offset(x = (-12).dp)) {
                context.open(Intent(Intent.ACTION_POWER_USAGE_SUMMARY))
            }
        }
    }
}

@Composable
internal fun AppLine(r: AppRow, value: String, fraction: Float, color: Color, detail: String, first: Boolean = false) {
    val p = LocalPalette.current
    Row(Modifier.padding(top = if (first) 0.dp else 18.dp), verticalAlignment = Alignment.CenterVertically) {
        if (r.icon != null) Image(r.icon, null, Modifier.size(40.dp))
        else Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(p.line))
        Column(Modifier.padding(start = 14.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                Text(r.label, Modifier.weight(1f), style = Type.strong, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(value, Modifier.padding(start = 8.dp), style = Type.strong, color = p.ink)
            }
            Bar(fraction, color, Modifier.padding(vertical = 6.dp))
            Text(detail, style = Type.small, color = p.soft)
        }
    }
}

private val iconCache = HashMap<String, Pair<String, ImageBitmap?>>()

internal fun load(context: Context, d: AppDrain): AppRow {
    val (label, icon) = synchronized(iconCache) {
        iconCache.getOrPut(d.pkg) {
            val pm = context.packageManager
            runCatching {
                val info = pm.getApplicationInfo(d.pkg, 0)
                val px = (40 * context.resources.displayMetrics.density).toInt()
                pm.getApplicationLabel(info).toString() to pm.getApplicationIcon(info).toBitmap(px, px).asImageBitmap()
            }.getOrDefault(d.pkg to null)
        }
    }
    return AppRow(label, icon, d)
}

// ---------- Health ----------

private class HealthData(
    val caps: List<CapacitySample>, val habits: Habits, val suggested: Int?,
    val wear: WearReport, val wearRows: List<AppRow>, val trend: List<CapacitySample>, val test: List<Charge>,
)

@Composable
fun HealthScreen(live: LiveState) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    var design by remember { mutableIntStateOf(prefs.designMah) }
    var editing by remember { mutableStateOf(false) }
    var testSince by remember { mutableLongStateOf(prefs.testSince) }
    var testEnd by remember(live.revision) { mutableLongStateOf(prefs.testEnd) }
    val data by produceState<HealthData?>(null, live.revision, testSince, testEnd) {
        value = withContext(Dispatchers.IO) {
            val db = Db.get(context)
            val wear = db.wear(live.engine.session, Tracker.REPORT_EVERY)
            HealthData(
                db.capacities(), db.habits(System.currentTimeMillis() - 7 * DAY), suggestedDesignMah(context),
                wear, wear.apps.take(8).map { load(context, AppDrain(it.pkg, it.ms, it.wear)) },
                db.capacities(days = 36_500, limit = 1000),
                if (testSince > 0) db.charges(testSince, if (testEnd > 0) testEnd else Long.MAX_VALUE)
                    .filter { it.countsForTest && it.start >= testSince } else emptyList(),
            )
        }
    }
    val d = data ?: return
    val measured = Estimates.capacity(d.caps)
    val capacity = measured ?: Estimates.roughCapacity(live.engine)
    val original = if (design > 0) design else d.suggested ?: 0
    val error = if (measured == null) 0.08 else Estimates.capacityError(d.caps)

    Page {
        Text("Battery health", style = Type.title, color = p.ink)
        Card {
            if (capacity == null) {
                Text("Not measured yet", style = Type.figure, color = p.ink)
                Text(
                    "A first estimate appears once the battery is above 20%. Charge to 100% for an accurate result.",
                    Modifier.padding(top = 6.dp), style = Type.body, color = p.soft,
                )
                if (live.engine.last?.uah == null) {
                    Text(
                        "This phone is not reporting its charge level in mAh right now, so health may stay unavailable.",
                        Modifier.padding(top = 10.dp), style = Type.body, color = p.alarm,
                    )
                }
            } else {
                val pct = if (original > 0) (capacity / original * 100).roundToInt() else null
                Text(
                    if (pct == null) "${capacity.roundToInt()} mAh" else "${pct.coerceAtMost(100)}%",
                    style = Type.hero, color = p.ink,
                )
                if (pct != null) {
                    val tone = if (pct >= 80) p.leaf else if (pct >= 65) p.sun else p.alarm
                    Bar(pct / 100f, tone, Modifier.padding(vertical = 10.dp))
                    Text(
                        when {
                            pct > 115 || pct < 50 -> "This result looks wrong. Check the original capacity below."
                            pct >= 80 -> "In good shape."
                            pct >= 65 -> "Worn. Expect shorter days than when it was new."
                            else -> "Heavily worn. A new battery would make a clear difference."
                        },
                        style = Type.body, color = p.ink,
                    )
                }
                val n = d.caps.count { it.weight == CapacitySample.FULL }
                Text(
                    "Holds about ${capacity.roundToInt()} mAh, give or take ${(error * 100).roundToInt()}%. " + when {
                        measured == null -> "This is a rough estimate from the current level."
                        n == 0 -> "Measured from partial charges. A charge to 100% is more accurate."
                        else -> "Measured at $n full ${if (n == 1) "charge" else "charges"}."
                    },
                    Modifier.padding(top = 4.dp), style = Type.body, color = p.soft,
                )
            }
            LinkButton(
                when {
                    design > 0 -> "Original capacity: $design mAh"
                    original > 0 -> "Check original capacity: $original mAh"
                    else -> "Set original capacity"
                },
                Modifier.padding(top = 8.dp).offset(x = (-12).dp),
            ) { editing = true }
        }

        TestCard(live, d.test, testSince, testEnd, original) { on ->
            prefs.testSince = if (on) System.currentTimeMillis() else 0
            prefs.testEnd = 0
            testSince = prefs.testSince
            testEnd = 0
        }

        TrendCard(d.trend, original)

        Card {
            Text("How it is measured", style = Type.strong, color = p.ink)
            val full = d.caps.filter { it.weight == CapacitySample.FULL }
            Fact("Read at a full charge", Estimates.capacity(full)?.let { "${it.roundToInt()} mAh" } ?: "Not yet", Modifier.padding(top = 12.dp))
            Fact("Counted while charging", Estimates.countedCapacity(d.caps)?.let { "${it.roundToInt()} mAh" } ?: "Not yet", Modifier.padding(top = 10.dp))
            Fact("Full charges measured", "${full.size}", Modifier.padding(top = 10.dp))
            Text(
                "Every battery app reads the same chip inside the phone, so only a service centre can check it independently.",
                Modifier.padding(top = 12.dp), style = Type.small, color = p.soft,
            )
        }

        WearCard(d, Wear.lossPerCycle(if (original > 0) capacity?.let { it / original * 100 } else null, live.cycles))

        Card {
            live.cycles?.let { Fact("Charge cycles", "$it") }
            Fact(
                "Cycles since installing OnTime",
                String.format(Locale.US, "%.1f", live.engine.chargedPct / 100),
                Modifier.padding(top = if (live.cycles != null) 12.dp else 0.dp),
            )
            Fact("Temperature", String.format(Locale.US, "%.1f°C", live.tempC), Modifier.padding(top = 12.dp))
            if (live.voltage > 0) {
                val v = if (live.voltage > 1000) live.voltage / 1000.0 else live.voltage.toDouble()
                Fact("Voltage", String.format(Locale.US, "%.2f V", v), Modifier.padding(top = 12.dp))
            }
            Fact("Android status", status(live.health), Modifier.padding(top = 12.dp))
        }

        Card {
            Text("Make it last longer", style = Type.strong, color = p.ink)
            tips(live, d.habits).forEach { (title, text) ->
                Text(title, Modifier.padding(top = 16.dp), style = Type.strong, color = p.ink)
                Text(text, Modifier.padding(top = 2.dp), style = Type.body, color = p.soft)
            }
        }
    }

    if (editing) {
        var text by remember { mutableStateOf((design.takeIf { it > 0 } ?: d.suggested)?.toString() ?: "") }
        val value = text.toIntOrNull()?.takeIf { it in 1000..30_000 }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Original capacity", style = Type.title) },
            text = {
                Column {
                    Text(
                        "Enter the battery size from your phone's specifications. Some list a typical size and a smaller rated size. Either works, but the percentage differs, so keep to one." +
                            if (design == 0 && d.suggested != null) " The number filled in is what Android reports, which can be wrong." else "",
                        Modifier.padding(bottom = 14.dp), style = Type.body,
                    )
                    OutlinedTextField(
                        text, { text = it.filter(Char::isDigit).take(5) }, singleLine = true,
                        suffix = { Text("mAh") }, isError = text.isNotEmpty() && value == null,
                        supportingText = { if (text.isNotEmpty() && value == null) Text("Enter 1000 to 30000") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
            },
            confirmButton = {
                LinkButton("Save") {
                    if (value != null) {
                        prefs.designMah = value
                        design = value
                        editing = false
                    }
                }
            },
            dismissButton = { LinkButton("Cancel") { editing = false } },
        )
    }
}

@Composable
private fun WearCard(d: HealthData, perCycle: Double) {
    val p = LocalPalette.current
    val w = d.wear
    Card {
        Text("What wears your battery", style = Type.strong, color = p.ink)
        if (d.wearRows.isEmpty()) {
            Text(
                "The report starts once apps have used some battery in a session.",
                Modifier.padding(top = 6.dp), style = Type.body, color = p.soft,
            )
            return@Card
        }
        val days = (System.currentTimeMillis() - w.since) / DAY.toDouble()
        val total = w.apps.sumOf { it.wear } + w.idle
        fun perYear(wear: Double) = Wear.lossPerYear(wear, days, perCycle)
        Text(
            if (w.sessions < Tracker.REPORT_EVERY) "Early result from ${w.sessions} of ${Tracker.REPORT_EVERY} sessions. It gets steadier with each one."
            else "From your last ${w.sessions} sessions.",
            Modifier.padding(top = 6.dp), style = Type.body, color = p.soft,
        )
        Text(
            "At this pace, use costs about ${percent(perYear(total))} of health a year.",
            Modifier.padding(top = 6.dp), style = Type.body, color = p.ink,
        )
        val top = maxOf(w.apps.first().wear, w.idle)
        d.wearRows.forEachIndexed { i, r ->
            val app = w.apps[i]
            AppLine(
                r, "${(app.wear / total * 100).roundToInt()}%", (app.wear / top).toFloat(), p.alarm,
                "About ${percent(perYear(app.wear))} of health a year" +
                    (app.tempC?.let { ", battery at ${it.roundToInt()}°C" } ?: ""),
            )
        }
        Fact("Screen off and background", "${(w.idle / total * 100).roundToInt()}%", Modifier.padding(top = 18.dp))
        Text(
            "An estimate from charge used and heat. Phones do not measure health loss for each app. Use while charging is listed under Charge.",
            Modifier.padding(top = 14.dp), style = Type.small, color = p.soft,
        )
    }
}

private fun status(code: Int) = when (code) {
    BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
    BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheating"
    BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
    BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Voltage too high"
    BatteryManager.BATTERY_HEALTH_COLD -> "Too cold"
    BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Failure"
    else -> "Not reported"
}

/** Advice drawn from this phone's own data comes first. */
private fun tips(live: LiveState, h: Habits): List<Pair<String, String>> = buildList {
    val last = live.engine.last
    if (live.tempC >= 40) {
        add("It is warm right now" to "At ${live.tempC.roundToInt()}°C the battery ages faster. Give the phone a break or take the case off.")
    }
    if (last?.plugged == true && last.level >= 100) {
        add("It is full" to "Unplug when convenient. Sitting at 100% for hours adds wear.")
    }
    if (h.lowDips >= 2) {
        add("Plug in a little earlier" to "It fell to 15% ${h.lowDips} times in the last 7 days. Charging from around 20% is easier on it.")
    }
    if (h.fullCharges >= 4) {
        add("Stop at 80% on normal days" to "It reached 100% ${h.fullCharges} times in the last 7 days. Save full charges for long days, or use a charge limit if your phone has one.")
    }
    add("Stay between 20% and 80%" to "Short top-ups are fine. The battery has no memory to protect.")
    add("Keep it cool" to "Heat does the most damage. Avoid gaming while charging, charging under a pillow, and leaving it in the sun.")
    add("Storing the phone?" to "Leave it at about 50% and switched off, not full or empty.")
}

// ---------- History ----------

@Composable
fun HistoryScreen(live: LiveState) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val data by produceState<Pair<List<Session>, List<Rest>>?>(null, live.revision) {
        value = withContext(Dispatchers.IO) { Db.get(context).run { sessions() to rests() } }
    }
    val (sessions, rests) = data ?: return
    Page {
        Text("History", style = Type.title, color = p.ink)
        RestCard(rests)
        if (sessions.isEmpty()) Card {
            Text("No finished sessions", style = Type.strong, color = p.ink)
            Text(
                "A session is saved here when the next one starts.",
                Modifier.padding(top = 6.dp), style = Type.body, color = p.soft,
            )
        }
        val longest = sessions.maxOfOrNull { it.onMs }?.coerceAtLeast(1) ?: 1
        sessions.forEach { s ->
            Card {
                Text(dayAndClock(s.start), style = Type.small, color = p.soft)
                Row(Modifier.fillMaxWidth().padding(top = 2.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text(duration(s.onMs), style = Type.figure, color = p.ink)
                    Text("${s.startLevel}% to ${s.endLevel}%", style = Type.body, color = p.ink)
                }
                Bar(s.onMs.toFloat() / longest, p.sun, Modifier.padding(vertical = 8.dp))
                Text(
                    "Screen off ${duration(s.offMs)}, total ${duration(s.totalMs)}",
                    Modifier.padding(bottom = 2.dp), style = Type.small, color = p.soft,
                )
                val rate = Estimates.rate(s.onMs, s.onDrop)
                Text(
                    (if (s.trigger == Trigger.FULL) "From a full charge" else "Started by hand") +
                        (rate?.let { ", ${percent(it)} per hour with screen on" } ?: ""),
                    style = Type.small, color = p.soft,
                )
            }
        }
        ExportCard()
    }
}
