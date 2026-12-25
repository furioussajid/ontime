package com.ontime.battery.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.ontime.battery.data.LevelPoint
import kotlin.math.PI
import kotlin.math.sin

@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(p.card).padding(20.dp),
        content = content,
    )
}

/**
 * A panel filled to the battery level. Text is drawn twice, and the second copy is clipped to the
 * liquid, so letters change colour exactly where the surface crosses them.
 * The surface moves briefly and then settles: a still screen costs no GPU work.
 */
@Composable
fun Liquid(
    level: Int,
    color: Color,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.(ink: Color, soft: Color) -> Unit,
) {
    val p = LocalPalette.current
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val fill = animateFloatAsState(
        if (shown) level / 100f else 0f,
        spring(dampingRatio = 0.8f, stiffness = 40f), label = "fill",
    )
    val wave = remember { Animatable(0f) }
    LaunchedEffect(level, color) {
        wave.snapTo(0f)
        wave.animateTo(1f, tween(4500, easing = LinearOutSlowInEasing))
    }
    val path = remember { Path() }

    fun surface(size: Size, density: Float): Path {
        val t = wave.value
        val amp = (2.5f + 9f * sin(PI.toFloat() * t)) * density
        val phase = t * 4f * PI.toFloat()
        // Near 100% the surface rises out of view, so a full battery looks full.
        val lift = ((fill.value - 0.97f) / 0.03f).coerceIn(0f, 1f) * 12f * density
        val y = size.height * (1f - fill.value) - lift
        path.rewind()
        path.moveTo(0f, size.height)
        var x = 0f
        val stepPx = 6f * density
        while (x < size.width + stepPx) {
            path.lineTo(x, y + amp * sin(x / size.width * 2f * PI.toFloat() * 1.25f + phase))
            x += stepPx
        }
        path.lineTo(size.width + stepPx, size.height)
        path.close()
        return path
    }

    Box(modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(p.card)) {
        Box(Modifier.matchParentSize()) { content(p.ink, p.soft) }
        Box(
            Modifier.matchParentSize()
                .drawWithContent {
                    val liquid = surface(size, density)
                    drawPath(liquid, color)
                    clipPath(liquid) { this@drawWithContent.drawContent() }
                }
                .clearAndSetSemantics { },
        ) { content(p.onSun, p.onSun.copy(alpha = 0.78f)) }
    }
}

/** Each character rolls upward when it changes. */
@Composable
fun Rolling(text: String, style: TextStyle, color: Color) {
    Row(Modifier.clearAndSetSemantics { }) {
        text.forEachIndexed { i, c ->
            AnimatedContent(
                c,
                transitionSpec = {
                    (slideInVertically(tween(420, easing = FastOutSlowInEasing)) { it / 2 } + fadeIn(tween(300)))
                        .togetherWith(slideOutVertically(tween(420, easing = FastOutSlowInEasing)) { -it / 2 } + fadeOut(tween(200)))
                        .using(SizeTransform(clip = false))
                },
                label = "digit$i",
            ) { Text(it.toString(), style = style, color = color) }
        }
    }
}

@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.97f else 1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), label = "press",
    )
    Box(
        modifier.fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .heightIn(min = 56.dp).clip(RoundedCornerShape(28.dp)).background(p.ink)
            .clickable(source, ripple(color = p.bg), role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Type.strong, color = p.bg) }
}

@Composable
fun LinkButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Type.strong, color = p.sunText) }
}

@Composable
fun Bar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val grow = remember { Animatable(0f) }
    LaunchedEffect(fraction) {
        grow.animateTo(fraction.coerceIn(0f, 1f), spring(dampingRatio = 0.85f, stiffness = 120f))
    }
    Canvas(modifier.fillMaxWidth().height(6.dp)) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(p.line, cornerRadius = r)
        if (grow.value > 0f) {
            drawRoundRect(color, size = Size((size.width * grow.value).coerceAtLeast(size.height), size.height), cornerRadius = r)
        }
    }
}

/** Two parts of one whole, growing from the left. */
@Composable
fun SplitBar(first: Float, a: Color, b: Color, modifier: Modifier = Modifier) {
    val grow = remember { Animatable(0f) }
    LaunchedEffect(Unit) { grow.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    val split by animateFloatAsState(first.coerceIn(0f, 1f), spring(stiffness = 120f), label = "split")
    Canvas(modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp))) {
        val shown = size.width * grow.value
        val gap = if (split in 0.01f..0.99f) 1.5.dp.toPx() else 0f
        val edge = size.width * split
        clipRect(right = shown) {
            drawRect(a, size = Size((edge - gap).coerceAtLeast(0f), size.height))
            drawRect(b, topLeft = Offset(edge + gap, 0f), size = Size((size.width - edge - gap).coerceAtLeast(0f), size.height))
        }
    }
}

/** Battery level over the session, drawn from left to right. */
@Composable
fun LevelChart(points: List<LevelPoint>, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) { reveal.animateTo(1f, tween(1100, easing = FastOutSlowInEasing)) }
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(120.dp)) {
            val t0 = points.first().wall
            val span = (points.last().wall - t0).coerceAtLeast(1).toFloat()
            val pad = 2.dp.toPx()
            fun at(q: LevelPoint) = Offset(
                (q.wall - t0) / span * size.width,
                pad + (size.height - 2 * pad) * (1 - q.level / 100f),
            )
            for (g in listOf(0f, 0.5f, 1f)) {
                val y = pad + (size.height - 2 * pad) * g
                drawLine(p.line, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            }
            clipRect(right = size.width * reveal.value) {
                val area = Path().apply {
                    moveTo(0f, size.height)
                    points.forEach { val o = at(it); lineTo(o.x, o.y) }
                    lineTo(size.width, size.height)
                    close()
                }
                drawPath(area, p.sun.copy(alpha = 0.16f))
                // One path per stretch, so charging can use its own colour.
                var i = 0
                while (i < points.size - 1) {
                    val plugged = points[i].plugged
                    val line = Path().apply { at(points[i]).let { moveTo(it.x, it.y) } }
                    while (i < points.size - 1 && points[i].plugged == plugged) {
                        i++
                        at(points[i]).let { line.lineTo(it.x, it.y) }
                    }
                    drawPath(
                        line, if (plugged) p.leaf else p.sun,
                        style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween) {
            Text(clock(points.first().wall), style = Type.small, color = p.soft)
            Text(clock(points.last().wall), style = Type.small, color = p.soft)
        }
    }
}
