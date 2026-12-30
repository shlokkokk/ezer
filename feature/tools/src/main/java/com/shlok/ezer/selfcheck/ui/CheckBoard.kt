package com.shlok.ezer.selfcheck.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.engine.selfcheck.SelfCheckEngineState
import com.shlok.ezer.core.selfcheck.CheckStatus
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.tools
import com.shlok.ezer.ui.components.RollingText
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

/** A ring with one piece for each check. A piece takes the colour of its result, so the ring is the progress and the outcome. */
@Composable
internal fun CheckBoard(state: SelfCheckEngineState, wrong: Int) {
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    val total = state.results.size
    val done = state.results.count { it.status.final }
    val current = state.results.firstOrNull { it.status == CheckStatus.Running }
    val fine = state.phase == SelfCheckEngineState.Phase.Done && wrong == 0
    val title = when (state.phase) {
        SelfCheckEngineState.Phase.Idle -> S.tools.selfcheckReady
        SelfCheckEngineState.Phase.Running -> current?.let { SelfCheckCopy.name(it.check) } ?: S.tools.selfcheckStatusRunning
        SelfCheckEngineState.Phase.Cancelled -> S.tools.selfcheckStopped
        SelfCheckEngineState.Phase.Done -> if (fine) S.tools.selfcheckAllFine else S.tools.selfcheckWrong(count = wrong)
    }
    val pulse = if (current != null && !reduce) rememberInfiniteTransition(label = "check").animateFloat(
        0.35f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "check-pulse",
    ) else null
    val pieces = state.results.map { r ->
        val color = when (r.status) {
            CheckStatus.Pass -> c.ok
            CheckStatus.Partial -> c.warn
            CheckStatus.Fail -> c.bad
            CheckStatus.Running -> c.accent
            CheckStatus.Skipped -> c.ink3
            CheckStatus.Pending -> c.neutralSoft
        }
        animateColorAsState(color, EzerMotion.standard(reduce), label = "check-piece")
    }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth(0.52f).widthIn(max = 220.dp).aspectRatio(1f).testTag("selfcheck-ring").clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val wide = size.minDimension * 0.075f
                val step = 360f / total
                // The round ends reach over the piece by half its width on both sides.
                val gap = 360f * wide * 1.7f / (Math.PI.toFloat() * (size.minDimension - wide))
                pieces.forEachIndexed { i, color ->
                    val lit = if (state.results[i].status == CheckStatus.Running) pulse?.value ?: 1f else 1f
                    drawArc(
                        color.value, -90f + i * step + gap / 2, step - gap, false, Offset(wide / 2, wide / 2), Size(size.width - wide, size.height - wide),
                        alpha = lit, style = Stroke(wide, cap = StrokeCap.Round),
                    )
                }
            }
            when {
                fine -> Icon(EzerIcons.Check, null, Modifier.fillMaxSize(0.36f), tint = c.ok)
                state.phase == SelfCheckEngineState.Phase.Idle -> Icon(EzerIcons.Phone, null, Modifier.fillMaxSize(0.36f), tint = c.ink2)
                // The number keeps to the ring, the line below grows with the letters of the phone.
                else -> CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1f)) {
                    val shown = if (state.ended) wrong else done
                    RollingText("$shown", shown.toLong(), EzerType.Clock, if (state.ended && wrong > 0) c.bad else c.ink)
                }
            }
        }
        Text(title, Modifier.padding(top = 10.dp).testTag("selfcheck-verdict").semantics { liveRegion = LiveRegionMode.Polite }, style = EzerType.Heading, color = c.ink, textAlign = TextAlign.Center)
        if (!state.ended) Text(
            if (state.phase == SelfCheckEngineState.Phase.Running) S.tools.selfcheckProgress(done = done, total = total) else S.tools.selfcheckIntro,
            style = EzerType.Caption, color = c.ink2, textAlign = TextAlign.Center,
        )
    }
}
