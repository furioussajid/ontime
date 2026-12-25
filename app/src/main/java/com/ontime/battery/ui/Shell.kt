package com.ontime.battery.ui

import android.content.Context
import android.content.Intent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.ontime.battery.R
import com.ontime.battery.service.LiveState
import kotlinx.coroutines.launch

class SetupItem(val title: String, val why: String, val action: String, val run: () -> Unit)

private val tabs = listOf(
    "Now" to R.drawable.ic_now, "Apps" to R.drawable.ic_apps, "Charge" to R.drawable.ic_charge,
    "Health" to R.drawable.ic_health, "History" to R.drawable.ic_history,
)

@Composable
fun Shell(live: LiveState?, setup: List<SetupItem>, usageAllowed: Boolean, askUsage: () -> Unit, onStart: () -> Unit) {
    val p = LocalPalette.current
    val pager = rememberPagerState { tabs.size }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().background(p.bg)) {
        HorizontalPager(pager, Modifier.weight(1f), key = { it }) { page ->
            if (live != null) when (page) {
                0 -> NowScreen(live, setup, onStart)
                1 -> AppsScreen(live, usageAllowed, askUsage)
                2 -> ChargeScreen(live)
                3 -> HealthScreen(live)
                else -> HistoryScreen(live)
            }
        }
        Row(Modifier.fillMaxWidth().background(p.bg).navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp)) {
            tabs.forEachIndexed { i, (label, icon) ->
                val on = pager.targetPage == i
                val tint by animateColorAsState(if (on) p.ink else p.soft, label = "tab")
                val pill by animateColorAsState(if (on) p.sun else Color.Transparent, label = "pill")
                val iconTint by animateColorAsState(if (on) p.onSun else p.soft, label = "icon")
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(20.dp))
                        .selectable(on, role = Role.Tab) { scope.launch { pager.animateScrollToPage(i) } }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.clip(RoundedCornerShape(16.dp)).background(pill).padding(horizontal = 14.dp, vertical = 5.dp)) {
                        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = iconTint)
                    }
                    Text(label, Modifier.padding(top = 3.dp), style = Type.small, color = tint)
                }
            }
        }
    }
}

@Composable
fun Page(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().statusBarsPadding(), Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            Arrangement.spacedBy(14.dp), content = content,
        )
    }
}

@Composable
fun SetupCard(items: List<SetupItem>) {
    val p = LocalPalette.current
    Card {
        Text("Finish setting up", style = Type.strong, color = p.ink)
        items.forEach {
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(it.title, style = Type.body, color = p.ink)
                    Text(it.why, style = Type.small, color = p.soft)
                }
                LinkButton(it.action, onClick = it.run)
            }
        }
    }
}

@Composable
fun SwitchRow(title: String, text: String, on: Boolean, set: (Boolean) -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = set),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 14.dp)) {
            Text(title, style = Type.strong, color = p.ink)
            Text(text, Modifier.padding(top = 4.dp), style = Type.body, color = p.soft)
        }
        Switch(
            on, null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = p.sun, checkedThumbColor = p.onSun,
                uncheckedTrackColor = p.line, uncheckedThumbColor = p.soft, uncheckedBorderColor = p.soft,
            ),
        )
    }
}

@Composable
fun Fact(label: String, value: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Row(modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Text(label, Modifier.weight(1f), style = Type.body, color = p.soft)
        Text(value, Modifier.padding(start = 12.dp), style = Type.strong, color = p.ink)
    }
}

@Composable
fun Choice(text: String, on: Boolean, pick: () -> Unit) {
    val p = LocalPalette.current
    val bg by animateColorAsState(if (on) p.ink else Color.Transparent, label = "choice")
    val fg by animateColorAsState(if (on) p.bg else p.soft, label = "choiceText")
    Box(
        Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(20.dp)).background(bg)
            .selectable(on, role = Role.RadioButton, onClick = pick).padding(horizontal = 18.dp),
        Alignment.Center,
    ) { Text(text, style = Type.body, color = fg) }
}

/** Opens a settings page if this phone has it. */
fun Context.open(vararg options: Intent) {
    for (i in options) if (runCatching { startActivity(i) }.isSuccess) return
}
