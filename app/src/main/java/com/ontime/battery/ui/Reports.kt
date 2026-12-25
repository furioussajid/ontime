package com.ontime.battery.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ontime.battery.core.CapacitySample
import com.ontime.battery.core.ChargeLog
import com.ontime.battery.core.Estimates
import com.ontime.battery.core.Rest
import com.ontime.battery.data.Charge
import com.ontime.battery.data.Export
import com.ontime.battery.service.LiveState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** The switch-on capacity test: it watches ordinary charges and reports after three good ones. */
@Composable
fun TestCard(live: LiveState, good: List<Charge>, since: Long, end: Long, original: Int, set: (Boolean) -> Unit) {
    val p = LocalPalette.current
    val goal = ChargeLog.TEST_CHARGES
    val start = ChargeLog.TEST_START
    Card {
        if (end > 0) {
            Text("Capacity report", style = Type.strong, color = p.ink)
            val reads = good.mapNotNull { it.readMah }
            if (reads.isEmpty()) return@Card
            val mah = reads.average()
            val spread = (reads.max() - reads.min()) / 2
            val error = maxOf(mah * 0.03, spread)
            Text("${mah.roundToInt()} mAh", Modifier.padding(top = 8.dp), style = Type.hero, color = p.ink)
            if (original > 0) {
                val lo = ((mah - error) / original * 100).roundToInt()
                val hi = ((mah + error) / original * 100).roundToInt()
                Text(
                    when {
                        lo > 100 -> "That is more than the original $original mAh, so the original capacity set above is probably wrong."
                        hi > 100 -> "At least $lo% of the original $original mAh."
                        else -> "Between $lo% and $hi% of the original $original mAh."
                    },
                    style = Type.body, color = p.ink,
                )
            }
            good.reversed().forEachIndexed { i, c ->
                Fact("Charge ${i + 1}, ${day(c.start)}", "${c.readMah!!.roundToInt()} mAh", Modifier.padding(top = 10.dp))
            }
            val counted = good.mapNotNull { it.countedMah }
            if (counted.isNotEmpty()) Fact("Second method, average", "${counted.average().roundToInt()} mAh", Modifier.padding(top = 10.dp))
            Text(
                when {
                    spread > mah * 0.03 -> "The charges disagree by more than usual, so treat this as approximate."
                    counted.isNotEmpty() && abs(counted.average() - mah) > mah * 0.08 -> "The two methods differ by more than 8%, so treat this as approximate."
                    else -> "The charges agree well, so this is as exact as software can be."
                },
                Modifier.padding(top = 12.dp), style = Type.body, color = p.soft,
            )
            LinkButton("Run it again", Modifier.offset(x = (-12).dp)) { set(true) }
            return@Card
        }
        SwitchRow(
            "Capacity test",
            "Turn it on and charge as usual. A charge counts if it starts at $start% or lower and reaches 100%. The report comes after $goal of them.",
            since > 0, set,
        )
        if (since > 0) {
            Bar(good.size / goal.toFloat(), p.leaf, Modifier.padding(top = 16.dp))
            Fact("Charges measured", "${good.size} of $goal", Modifier.padding(top = 10.dp))
            val now = live.charge
            Text(
                when {
                    now == null -> "Next: let it fall to $start% or lower, then charge to 100% in one go."
                    now.startLevel > start -> "This charge began at ${now.startLevel}%, so it will not count."
                    now.fullAt == null -> "This charge counts. Keep it plugged in until 100%."
                    else -> "Full. Leave it plugged in for 30 minutes if you can. You will get a notification."
                },
                Modifier.padding(top = 10.dp), style = Type.body, color = p.soft,
            )
        }
    }
}

private fun day(wall: Long): String = SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(wall))
private fun month(wall: Long): String = SimpleDateFormat("MMM yyyy", Locale.getDefault()).format(Date(wall))

private class Point(val wall: Long, val label: String, val value: Double)

/** One point per charge at first, then one per month once there are more than two months. */
private fun points(all: List<CapacitySample>): List<Point> {
    val full = all.filter { it.weight == CapacitySample.FULL }.ifEmpty { all.filter { it.weight >= 50 } }.sortedBy { it.wall }
    if (full.isEmpty()) return emptyList()
    if (full.last().wall - full.first().wall < 60 * 86_400_000L) return full.map { Point(it.wall, day(it.wall), it.mah) }
    return full.groupBy { month(it.wall) }.map { (m, g) -> Point(g.first().wall, m, Estimates.capacity(g)!!) }
}

@Composable
fun TrendCard(all: List<CapacitySample>, original: Int) {
    val p = LocalPalette.current
    val raw = remember(all) { points(all) }
    Card {
        Text("Health over time", style = Type.strong, color = p.ink)
        if (raw.size < 2) {
            Text(
                "The graph starts after two full charges, and becomes monthly later on.",
                Modifier.padding(top = 6.dp), style = Type.body, color = p.soft,
            )
            return@Card
        }
        // Percentages mean nothing if the original capacity is clearly wrong.
        val percent = original > 0 && raw.maxOf { it.value } <= original * 1.1
        val pts = raw.map { if (percent) Point(it.wall, it.label, it.value / original * 100) else it }
        fun show(v: Double) = if (percent) String.format(Locale.US, "%.1f%%", v) else "${v.roundToInt()} mAh"
        var picked by remember(pts.size) { mutableIntStateOf(pts.lastIndex) }
        val at = pts[picked]
        Text("${show(at.value)}, ${at.label}", Modifier.padding(top = 8.dp), style = Type.figure, color = p.ink)

        val step = if (percent) 5.0 else 250.0
        val low = floor(pts.minOf { it.value } / step - 0.2) * step
        val high = ceil(pts.maxOf { it.value } / step + 0.2) * step
        val reveal = remember { Animatable(0f) }
        LaunchedEffect(Unit) { reveal.animateTo(1f, tween(1000, easing = FastOutSlowInEasing)) }
        val t0 = pts.first().wall
        val span = (pts.last().wall - t0).coerceAtLeast(1).toFloat()
        Text(show(high).replace(".0%", "%"), Modifier.padding(top = 10.dp), style = Type.small, color = p.soft)
        Canvas(
            Modifier.fillMaxWidth().height(130.dp)
                .semantics { contentDescription = pts.joinToString { "${it.label}: ${show(it.value)}" } }
                .pointerInput(pts.size) {
                    val pad = 6.dp.toPx()
                    detectTapGestures { o ->
                        picked = pts.indices.minBy { abs(pad + (pts[it].wall - t0) / span * (size.width - 2 * pad) - o.x) }
                    }
                },
        ) {
            val pad = 6.dp.toPx()
            fun place(q: Point) = Offset(
                pad + (q.wall - t0) / span * (size.width - 2 * pad),
                ((high - q.value) / (high - low)).toFloat() * size.height,
            )
            for (y in listOf(0f, size.height)) drawLine(p.line, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            val x = place(at).x
            drawLine(p.line, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
            clipRect(left = -pad, right = (size.width + pad) * reveal.value) {
                val line = Path().apply { pts.forEachIndexed { i, q -> place(q).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } } }
                drawPath(line, p.leaf, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawCircle(p.card, 6.dp.toPx(), place(at))
                drawCircle(p.leaf, 4.dp.toPx(), place(at))
            }
        }
        Text(show(low).replace(".0%", "%"), Modifier.padding(top = 2.dp), style = Type.small, color = p.soft)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween) {
            Text(pts.first().label, style = Type.small, color = p.soft)
            Text(pts.last().label, style = Type.small, color = p.soft)
        }
        Text(
            "Tap the graph to read a point. Changes under 3% are normal measuring noise.",
            Modifier.padding(top = 10.dp), style = Type.small, color = p.soft,
        )
    }
}

@Composable
fun RestCard(rests: List<Rest>) {
    val p = LocalPalette.current
    Card {
        Text("While you slept", style = Type.strong, color = p.ink)
        val last = rests.firstOrNull()
        if (last == null) {
            Text(
                "After a rest of four hours or more with the screen off, day or night, this shows how much battery it cost.",
                Modifier.padding(top = 6.dp), style = Type.body, color = p.soft,
            )
            return@Card
        }
        if (last.charged) {
            Text("Charged", Modifier.padding(top = 6.dp), style = Type.figure, color = p.ink)
            Text("It was plugged in during the last rest, so there is no drain to show.", style = Type.body, color = p.soft)
        } else {
            Text("${percent(last.drop)} lost", Modifier.padding(top = 6.dp), style = Type.figure, color = p.ink)
            Text(
                "In ${duration(last.ms)}, or ${percent(last.perHour)} an hour. " + when {
                    last.perHour < 1 -> "That is normal."
                    last.perHour < 2 -> "A little high."
                    else -> "That is high. Something kept the phone awake; Android's battery page may show which app."
                },
                style = Type.body, color = p.soft,
            )
        }
        rests.forEach {
            Fact(
                "${day(it.end)}, ${clock(it.start)} to ${clock(it.end)}",
                if (it.charged) "Charged" else percent(it.drop), Modifier.padding(top = 10.dp),
            )
        }
    }
}

@Composable
fun ExportCard() {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        if (uri != null) scope.launch {
            result = withContext(Dispatchers.IO) { runCatching { Export.write(context.applicationContext, uri) } }
                .fold({ "Saved." }, { "Could not save the file. Try another folder." })
        }
    }
    Card {
        Text("Export", style = Type.strong, color = p.ink)
        Text(
            "Saves all your data as CSV files in one zip, which you can open in Excel or Google Sheets. OnTime cannot load it back in.",
            Modifier.padding(top = 6.dp, bottom = 14.dp), style = Type.body, color = p.soft,
        )
        MainButton("Export to CSV") {
            result = null
            save.launch("ontime-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.zip")
        }
        result?.let { Text(it, Modifier.padding(top = 10.dp), style = Type.body, color = p.ink) }
    }
}
