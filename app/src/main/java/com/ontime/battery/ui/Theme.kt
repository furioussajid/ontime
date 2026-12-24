package com.ontime.battery.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Sun for screen-on, night for screen-off. The two colours mean the same thing on every screen. */
@Immutable
data class Palette(
    val bg: Color, val card: Color, val line: Color,
    val ink: Color, val soft: Color,
    val sun: Color, val sunText: Color, val onSun: Color,
    val night: Color, val leaf: Color, val alarm: Color,
)

private val Day = Palette(
    bg = Color(0xFFF4F2EC), card = Color(0xFFFFFFFF), line = Color(0xFFE4E0D5),
    ink = Color(0xFF1B1D24), soft = Color(0xFF646673),
    sun = Color(0xFFF2A71B), sunText = Color(0xFF8F5B00), onSun = Color(0xFF241800),
    night = Color(0xFF5563C1), leaf = Color(0xFF2B8A62), alarm = Color(0xFFC23B2A),
)

// True black: those pixels are switched off on an OLED screen.
private val Dark = Palette(
    bg = Color(0xFF000000), card = Color(0xFF14161C), line = Color(0xFF272A34),
    ink = Color(0xFFF1EFE8), soft = Color(0xFF9A9DAB),
    sun = Color(0xFFF2A71B), sunText = Color(0xFFF7BE55), onSun = Color(0xFF241800),
    night = Color(0xFF8E9BF0), leaf = Color(0xFF55BF90), alarm = Color(0xFFFF7A66),
)

// Liquid colours are the same in both themes and light enough for dark text on top.
val LiquidLeaf = Color(0xFF5CC497)
val LiquidAlarm = Color(0xFFFF8571)

val LocalPalette = staticCompositionLocalOf { Day }

object Type {
    private const val TNUM = "tnum"
    val hero = TextStyle(fontSize = 68.sp, lineHeight = 72.sp, fontWeight = FontWeight.Light, letterSpacing = (-2).sp, fontFeatureSettings = TNUM)
    val figure = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Normal, letterSpacing = (-0.5).sp, fontFeatureSettings = TNUM)
    val title = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.3).sp)
    val strong = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = TNUM)
    val body = TextStyle(fontSize = 15.sp, lineHeight = 21.sp, fontFeatureSettings = TNUM)
    val small = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontFeatureSettings = TNUM)
}

@Composable
fun OnTimeTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val p = if (dark) Dark else Day
    val base = if (dark) darkColorScheme() else lightColorScheme()
    MaterialTheme(
        colorScheme = base.copy(
            primary = p.sun, onPrimary = p.onSun, background = p.bg, onBackground = p.ink,
            surface = p.card, onSurface = p.ink, onSurfaceVariant = p.soft, outline = p.line,
            surfaceContainerHigh = p.card, surfaceContainerHighest = p.card,
        ),
    ) {
        CompositionLocalProvider(LocalPalette provides p, content = content)
    }
}
