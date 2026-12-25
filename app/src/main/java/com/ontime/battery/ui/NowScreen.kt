package com.ontime.battery.ui

import android.os.BatteryManager
import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ontime.battery.core.Estimates
import com.ontime.battery.core.Trigger
import com.ontime.battery.data.Db
import com.ontime.battery.data.LevelPoint
import com.ontime.battery.service.LiveState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** An older reading says nothing about now: the screen may have been off since. */
private const val FRESH_MS = 120_000L

@Composable
fun NowScreen(live: LiveState, setup: List<SetupItem>, onStart: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val engine = live.engine
    val last = engine.last ?: return
    val session = engine.session

    Page {
        val target = if (last.plugged) LiquidLeaf else if (last.level <= 15) LiquidAlarm else p.sun
        val color by animateColorAsState(target, tween(700), label = "liquid")
        var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(lifecycle, last.plugged) {
            // The clock only ticks while this screen is visible and time is being counted.
            if (!last.plugged) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    now = SystemClock.elapsedRealtime()
                    delay(1000)
                }
            }
        }
        val onMs = (session?.onMs ?: 0) +
            if (session != null && !last.plugged && last.screenOn) (now - last.elapsed).takeIf { it in 0..FRESH_MS } ?: 0 else 0

        val spoken = if (session == null) "Battery ${last.level} percent. Not counting yet."
        else "Screen-on time ${duration(onMs)}. Battery ${last.level} percent."
        Liquid(last.level, color, Modifier.height(340.dp).semantics(mergeDescendants = true) { contentDescription = spoken }) { ink, soft ->
            Hero(live, onMs, ink, soft)
        }

        MainButton("Count from ${last.level}%", onClick = onStart)

        if (setup.isNotEmpty()) SetupCard(setup)

        if (session != null) Card {
            Text("Session time", style = Type.strong, color = p.ink)
            val total = onMs + session.offMs
            SplitBar(if (total > 0) onMs.toFloat() / total else 0f, p.sun, p.night, Modifier.padding(top = 14.dp))
            TimeRow("Screen on", onMs, total, p.sun, Modifier.padding(top = 14.dp))
            TimeRow("Screen off", session.offMs, total, p.night, Modifier.padding(top = 10.dp))
            Fact("Total", duration(total), Modifier.padding(top = 10.dp))
            Text("Time on the charger is not included.", Modifier.padding(top = 10.dp), style = Type.small, color = p.soft)
        }

        val onRate = Estimates.onRate(engine)
        val offRate = Estimates.offRate(engine)
        Card {
            Text("How fast it drops", style = Type.strong, color = p.ink)
            Row(Modifier.padding(top = 14.dp), Arrangement.spacedBy(16.dp)) {
                Rate("Screen on", onRate, p.sun, Modifier.weight(1f))
                Rate("Screen off", offRate, p.night, Modifier.weight(1f))
            }
            if (onRate == null) {
                Text(
                    "Rates appear after about 10 minutes of use and a 2% drop.",
                    Modifier.padding(top = 12.dp), style = Type.small, color = p.soft,
                )
            }
            val ma by produceState<Int?>(null, lifecycle) {
                val bm = context.getSystemService(BatteryManager::class.java)
                lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    while (true) {
                        value = Estimates.normalizeMa(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW))
                        delay(3000)
                    }
                }
            }
            ma?.let {
                Fact(if (last.plugged) "Charging at" else "Drawing now", "$it mA", Modifier.padding(top = 14.dp))
            }
        }

        if (onRate != null) Card {
            Text("How far it will go", style = Type.strong, color = p.ink)
            Fact("Screen time left from ${last.level}%", duration(Estimates.msLeft(last.level, onRate)!!), Modifier.padding(top = 12.dp))
            Fact("Screen time from 100%", duration(Estimates.msLeft(100, onRate)!!), Modifier.padding(top = 10.dp))
            offRate?.let {
                Fact("If left idle", duration(Estimates.msLeft(last.level, it)!!), Modifier.padding(top = 10.dp))
            }
        }

        if (session != null) {
            val points by produceState(emptyList<LevelPoint>(), live.revision, session.start) {
                value = withContext(Dispatchers.IO) { Db.get(context).levels(session.start) }
            }
            if (points.size >= 3) Card {
                Text("Battery level", style = Type.strong, color = p.ink)
                LevelChart(points, Modifier.padding(top = 16.dp))
                Fact("Screen on used", percent(session.onDrop), Modifier.padding(top = 14.dp))
                Fact("Screen off used", percent(session.offDrop), Modifier.padding(top = 10.dp))
                if (session.gapDrop > 0) {
                    Fact("Used while tracking was stopped", percent(session.gapDrop), Modifier.padding(top = 10.dp))
                }
            }
        }
    }
}

@Composable
private fun Hero(live: LiveState, onMs: Long, ink: Color, soft: Color) {
    val last = live.engine.last!!
    val session = live.engine.session
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(if (session == null) "Battery" else "Screen on", style = Type.strong, color = ink)
            Text(
                when {
                    last.plugged && session != null -> "Paused, charging"
                    last.plugged -> "Charging"
                    session == null -> ""
                    else -> "since ${clock(session.start)}"
                },
                style = Type.body, color = soft,
            )
        }
        if (session == null) {
            Rolling("${last.level}%", Type.hero, ink)
            Text(
                "Counting starts when you unplug at 100%, or when you tap the button below.",
                Modifier.padding(top = 8.dp), style = Type.body, color = soft,
            )
        } else {
            val hours = onMs / 3_600_000
            Rolling((if (hours > 0) "${hours}h " else "") + "${onMs / 60_000 % 60}m", Type.hero, ink)
            Text("${onMs / 1000 % 60} seconds", style = Type.body, color = soft)
        }
        if (session != null) Row(
            Modifier.weight(1f).fillMaxWidth(), Arrangement.SpaceBetween, Alignment.Bottom,
        ) {
            Column {
                Text(if (session.trigger == Trigger.FULL) "Unplugged at" else "Started at", style = Type.small, color = soft)
                Text("${session.startLevel}%", style = Type.figure, color = ink)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("Now", style = Type.small, color = soft)
                Rolling("${last.level}%", Type.figure, ink)
            }
        }
    }
}

@Composable
private fun TimeRow(label: String, ms: Long, total: Long, color: Color, modifier: Modifier) {
    val p = LocalPalette.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Text(label, Modifier.weight(1f).padding(start = 10.dp), style = Type.body, color = p.soft)
        if (total > 0) Text("${(ms * 100.0 / total).roundToInt()}%", style = Type.body, color = p.soft)
        Text(duration(ms), Modifier.padding(start = 14.dp), style = Type.strong, color = p.ink)
    }
}

@Composable
private fun Rate(label: String, rate: Double?, color: Color, modifier: Modifier) {
    val p = LocalPalette.current
    Column(modifier) {
        Text(label, style = Type.small, color = p.soft)
        Text(if (rate == null) "–" else "${percent(rate)}/h", style = Type.figure, color = p.ink)
        // 40% per hour fills the bar: about what heavy gaming uses.
        Bar(((rate ?: 0.0) / 40).toFloat(), color, Modifier.padding(top = 8.dp))
    }
}
