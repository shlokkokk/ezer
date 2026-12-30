package com.shlok.ezer.task.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.shlok.ezer.i18n.ClockFormat
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.task
import com.shlok.ezer.ui.components.RollingText
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.hourColor
import java.time.LocalTime
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/** The time of a plan and where it lies in the day. A tap opens the exact picker, a drag along the day moves it by quarters of an hour. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TimeBoard(
    time: LocalTime, use24Hour: Boolean, locale: Locale, tag: String, onTap: () -> Unit, onMove: (LocalTime) -> Unit,
    date: String? = null, onDate: () -> Unit = {},
) {
    val c = EzerTheme.colors
    Column(Modifier.fillMaxWidth()) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.clip(EzerShapes.Tile).clickable(role = Role.Button, onClickLabel = S.task.plansPickTime, onClick = onTap).testTag(tag).padding(vertical = 4.dp),
            ) { BigTime(time, use24Hour, locale, c.ink, c.ink3) }
            if (date != null) Row(
                Modifier.clip(EzerShapes.Pill).background(c.fill).clickable(role = Role.Button, onClickLabel = S.task.plansDate, onClick = onDate)
                    .testTag("plan-editor-first-date-pick").heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(EzerIcons.Calendar, null, Modifier.size(18.dp), tint = c.ink2)
                Text(date, style = EzerType.BodyStrong, color = c.ink)
            }
        }
        DayLine(time, c.ink, c.ink3.copy(alpha = 0.45f), c.hourColor(time.hour * 60 + time.minute), onMove = onMove)
    }
}

/** A time in thin large digits. What only names the half of the day is small, on the side where the language puts it. */
@Composable
internal fun BigTime(time: LocalTime, use24Hour: Boolean, locale: Locale, color: Color, soft: Color) {
    val text = ClockFormat.formatTime(time, use24Hour, locale)
    val digits = DIGITS.find(text) ?: return Text(text, style = EzerType.Clock, color = color)
    val small = EzerType.BodyStrong
    // A clock is read from left to right in every language.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            text.take(digits.range.first).trim().takeIf { it.isNotEmpty() }?.let { Text(it, Modifier.alignByBaseline(), style = small, color = soft) }
            RollingText(digits.value, time.toSecondOfDay().toLong(), EzerType.Clock, color, Modifier.alignByBaseline())
            text.drop(digits.range.last + 1).trim().takeIf { it.isNotEmpty() }?.let { Text(it, Modifier.alignByBaseline(), style = small, color = soft) }
        }
    }
}

private val DIGITS = Regex("\\p{Nd}[\\p{Nd}:.\\u200E\\u200F]*\\p{Nd}")

/**
 * The day as a row of fine lines, low at night and high at noon. The ones already behind the time are strong, and at the
 * time itself stands the marker. The picker says the same to a screen reader, so this says nothing.
 */
@Composable
internal fun DayLine(time: LocalTime, past: Color, ahead: Color, marker: Color, modifier: Modifier = Modifier, onMove: ((LocalTime) -> Unit)? = null) {
    val haptics = LocalHapticFeedback.current
    val move by rememberUpdatedState(onMove)
    var width by remember { mutableIntStateOf(1) }
    var finger by remember { mutableFloatStateOf(-1f) }
    val here = (time.hour * 60 + time.minute) / DAY
    val at by animateFloatAsState(here, if (finger >= 0) EzerMotion.quick(true) else EzerMotion.expressive(EzerTheme.reduceMotion), label = "day-line")
    val latest by rememberUpdatedState(time)
    val drag = rememberDraggableState { delta ->
        finger = (finger + delta).coerceIn(0f, width.toFloat())
        val quarter = (finger / width * QUARTERS).roundToInt().coerceAtMost(QUARTERS - 1)
        val moved = LocalTime.of(quarter / 4, quarter % 4 * 15)
        if (moved != latest) { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick); move?.invoke(moved) }
    }
    val thick by animateColorAsState(marker, label = "day-marker")
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Canvas(
            modifier.fillMaxWidth().height(56.dp).onSizeChanged { width = it.width.coerceAtLeast(1) }.testTag("plan-day-line").clearAndSetSemantics {}
                .draggable(drag, Orientation.Horizontal, enabled = onMove != null, onDragStarted = { finger = it.x }, onDragStopped = { finger = -1f }),
        ) {
            val base = size.height - 6.dp.toPx()
            val edge = 2.dp.toPx()
            val span = size.width - 2 * edge
            for (i in 0..LINES) {
                val part = i / LINES.toFloat()
                val near = (1 - abs(part - at) * 14).coerceAtLeast(0f)
                val tall = 8.dp.toPx() + sin(part * PI).toFloat().let { it * it } * 22.dp.toPx() + near * 6.dp.toPx()
                val x = edge + part * span
                drawLine(if (part <= at) past else lerp(ahead, past, near * 0.5f), Offset(x, base), Offset(x, base - tall), 1.5.dp.toPx(), StrokeCap.Round)
            }
            val x = edge + at * span
            drawLine(thick, Offset(x, base + 3.dp.toPx()), Offset(x, 6.dp.toPx()), 2.5.dp.toPx(), StrokeCap.Round)
            drawCircle(thick, 5.dp.toPx(), Offset(x.coerceIn(5.dp.toPx(), size.width - 5.dp.toPx()), 6.dp.toPx()))
        }
    }
}

private const val LINES = 48
private const val QUARTERS = 96
private const val DAY = 1440f
