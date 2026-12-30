package com.shlok.ezer.settings.ui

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
    val bars by animateFloatAsState(if (pause == null) 0f else 1f, EzerMotion.standard(reduce), label = "pause-bars")
    val ink by animateColorAsState(if (pause == null) c.ok else c.ink2, EzerMotion.standard(reduce), label = "pause-ink")
    val track = c.hair
    Canvas(Modifier.size(48.dp)) {
        val line = 3.dp.toPx()
        val inset = line / 2
        val box = Size(size.width - line, size.height - line)
        drawArc(track, 0f, 360f, false, Offset(inset, inset), box, style = Stroke(line))
        drawArc(ink, -90f, 360f * ring, false, Offset(inset, inset), box, style = Stroke(line, cap = StrokeCap.Round))
        // A dot while Ezer may work, which parts into the two bars of a pause.
        val half = size.height * (0.05f + 0.06f * bars)
        val apart = size.width * 0.09f * bars
        val thick = size.width * (0.1f - 0.02f * bars)
        listOf(-apart, apart).forEach { x ->
            drawLine(ink, center + Offset(x, -half * bars), center + Offset(x, half * bars + 0.1f), thick * (2f - bars), StrokeCap.Round)
        }
    }
}
