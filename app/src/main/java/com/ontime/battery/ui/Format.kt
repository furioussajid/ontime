package com.ontime.battery.ui

import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

fun duration(ms: Long): String {
    val m = ms / 60_000
    return when {
        m < 1 -> "0m"
        m < 60 -> "${m}m"
        m < 48 * 60 -> "${m / 60}h ${m % 60}m"
        else -> "${m / 1440}d ${m % 1440 / 60}h"
    }
}

fun percent(v: Double): String = if (v < 9.95) String.format(Locale.US, "%.1f%%", v) else "${v.roundToInt()}%"

fun clock(wall: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(wall))

fun dayAndClock(wall: Long): String =
    SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(wall)) + ", " + clock(wall)
