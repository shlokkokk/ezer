package com.shlok.ezer.settings.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.util.lerp
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.Path
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.shlok.ezer.contracts.SettingsFocusKey
import com.shlok.ezer.core.run.PhonePause
import com.shlok.ezer.i18n.ClockFormat
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerCard
import com.shlok.ezer.ui.components.SelectChip
import com.shlok.ezer.ui.components.focusHighlightTarget
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.delay

private const val RING_STEP_MS = 10_000L

/** One place that says whether Ezer may touch the phone, and stops it. The ring runs down while a pause ends by itself. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PhonePauseCard(pause: PhonePause?, via: String? = null, onChange: (PhonePause?) -> Unit) {
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    EzerCard(Modifier.focusHighlightTarget(SettingsFocusKey.ACCESSIBILITY).focusHighlightTarget(SettingsFocusKey.PHONE_CONTROL_PAUSED).testTag("phone-control-pause")) {
        Column(
            Modifier.fillMaxWidth().animateContentSize(EzerMotion.standard(reduce)).padding(horizontal = EzerTheme.rowInset, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                PauseRing(pause)
                Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(if (pause == null) S.settings.phoneControlOn else S.settings.bannerPaused, style = EzerType.BodyStrong, color = c.ink)
                    val until = pause?.until
                    Text(
                        when {
                            pause == null -> S.settings.phoneControlPauseSub
                            until == null -> S.settings.phoneControlPausedDetail
                            else -> S.settings.phoneControlPausedUntil(time = ClockFormat.clock(until))
                        },
                        style = EzerType.Caption, color = c.ink2,
                    )
                    if (pause == null && via != null) Text(S.settings.phoneHelperVia(way = via), style = EzerType.Caption, color = c.ink3)
                }
            }
            if (pause == null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SelectChip(S.settings.phoneControlPauseHour, false, { onChange(PhonePause(System.currentTimeMillis() + PhonePause.HOUR_MS)) }, Modifier.testTag("phone-pause-hour"))
                    SelectChip(S.settings.phoneControlPauseOpen, false, { onChange(PhonePause(null)) }, Modifier.testTag("phone-pause-open"))
                }
            } else {
                EzerButton(S.settings.phoneControlResume, { onChange(null) }, Modifier.fillMaxWidth().testTag("phone-pause-end"))
            }
        }
    }
}

@Composable
private fun PauseRing(pause: PhonePause?) {
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(pause) {
        while (true) {
            now = System.currentTimeMillis()
            if (pause?.until == null) break
            delay(RING_STEP_MS)
        }
    }
    val part = when {
        pause == null -> 1f
        else -> pause.left(now)?.let { (it.toFloat() / PhonePause.HOUR_MS).coerceIn(0f, 1f) } ?: 0f
    }
    val ring by animateFloatAsState(part, EzerMotion.expressive(reduce), label = "pause-ring")
    val paused by animateFloatAsState(if (pause == null) 0f else 1f, EzerMotion.standard(reduce), label = "pause-bars")
    val ink by animateColorAsState(if (pause == null) c.ok else c.ink2, EzerMotion.standard(reduce), label = "pause-ink")
    val touch = if (pause != null || reduce) null else rememberInfiniteTransition(label = "touch")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(TOUCH_MS, easing = LinearEasing)), label = "touch")
    val track = c.hair
    Canvas(Modifier.size(48.dp)) {
        val line = 3.dp.toPx()
        val inset = line / 2
        val box = Size(size.width - line, size.height - line)
        drawArc(track, 0f, 360f, false, Offset(inset, inset), box, style = Stroke(line))
        drawArc(ink, -90f, 360f * ring, false, Offset(inset, inset), box, style = Stroke(line, cap = StrokeCap.Round))
        drawPhoneOrPause(ink, paused, touch?.value)
    }
}

/**
 * A phone that is being touched, while Ezer may use it. For a pause its top and bottom go and its two sides come together:
 * they are the two bars. [touch] runs from 0 to 1 with each tap, null draws the finger still.
 */
private fun DrawScope.drawPhoneOrPause(ink: Color, paused: Float, touch: Float?) {
    val side = lerp(size.width * 0.15f, size.width * 0.075f, paused)
    val half = lerp(size.height * 0.25f, size.height * 0.12f, paused)
    val thick = lerp(2.dp.toPx(), 3.5.dp.toPx(), paused)
    val corner = lerp(4.dp.toPx(), 0f, paused)
    listOf(-side, side).forEach { x -> drawLine(ink, center + Offset(x, corner - half), center + Offset(x, half - corner), thick, StrokeCap.Round) }
    val open = 1f - paused
    if (open < 0.02f) return
    val frame = ink.copy(alpha = ink.alpha * open)
    listOf(-1f, 1f).forEach { end ->
        val edge = Path().apply {
            moveTo(center.x - side, center.y + end * (half - corner))
            quadraticTo(center.x - side, center.y + end * half, center.x - side + corner, center.y + end * half)
            lineTo(center.x + side - corner, center.y + end * half)
            quadraticTo(center.x + side, center.y + end * half, center.x + side, center.y + end * (half - corner))
        }
        drawPath(edge, frame, style = Stroke(thick, cap = StrokeCap.Round))
    }
    val finger = center + Offset(0f, half * 0.2f)
    drawCircle(frame, 2.dp.toPx(), finger)
    // A tap spreads in the first third and then rests.
    val spread = touch?.let { (it * 3f).coerceAtMost(1f) } ?: return
    if (spread < 1f) drawCircle(frame.copy(alpha = frame.alpha * (1f - spread) * 0.8f), lerp(2.dp.toPx(), side * 0.95f, spread), finger, style = Stroke(1.25.dp.toPx()))
}

private const val TOUCH_MS = 3_000
