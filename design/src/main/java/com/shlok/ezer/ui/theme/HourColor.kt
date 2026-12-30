package com.shlok.ezer.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp

/** The colour of an hour: warm in the morning, the accent by day, red towards evening and slate at night. They hand over within half an hour. */
fun EzerColors.hourColor(minuteOfDay: Int): Color {
    val night = if (isDark) Color(0xFFA3B1D6) else Color(0xFF4A5A85)
    val morning = if (isDark) Color(0xFFF0B45A) else Color(0xFF9A5B00)
    val evening = if (isDark) Color(0xFFFF9A7D) else Color(0xFFB2412A)
    // The handovers are short, since what lies between two of these colours is mud.
    val stops = listOf(0f to night, 5f to night, 5.5f to morning, 11f to morning, 11.5f to accent, 17f to accent, 17.5f to evening, 20.5f to evening, 21f to night, 24f to night)
    val hour = minuteOfDay.coerceIn(0, 1440) / 60f
    val next = stops.indexOfFirst { it.first >= hour }.coerceAtLeast(1)
    val (from, a) = stops[next - 1]
    val (to, b) = stops[next]
    return lerp(a, b, (hour - from) / (to - from))
}

/** The ground of a card about that hour. Text in [EzerColors.ink] and [EzerColors.ink2] stands on it. */
fun EzerColors.hourGround(hour: Color): Color = hour.copy(alpha = if (isDark) 0.18f else 0.12f).compositeOver(surface)
