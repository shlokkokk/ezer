package com.shlok.ezer.capsule

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme

private const val THINK_MS = 2_400
private const val ACT_MS = 1_200

/** The shapes the ring can take. Each one can be told apart without its colour. */
internal enum class RingShape {
    /** Three short pieces that go around slowly. */
    Thinking,

    /** One long piece that goes around. */
    Acting,

    /** Filled as far as the task has come. */
    Progress,

    /** Broken into dashes that stand still. */
    Waiting,

    /** Open where the badge says what is needed. */
    NeedsYou;

    companion object {
        fun of(view: CapsuleView.Shown, need: Boolean): RingShape? = when {
            need -> NeedsYou
            view.kind == CapsuleKind.Held -> Waiting
            view.kind != CapsuleKind.Running -> null
            view.progress != null -> Progress
            view.acting -> Acting
            else -> Thinking
        }
    }
}

/** What Ezer is doing, around its mark. Movement is read while drawing only, so nothing is laid out again. */
@Composable
internal fun CapsuleRing(view: CapsuleView.Shown, need: Boolean, modifier: Modifier) {
    val shape = RingShape.of(view, need) ?: return
    val c = EzerTheme.colors
    val turn = turning(shape)
    val filled = animateFloatAsState(view.progress ?: 0f, EzerMotion.standard(EzerTheme.reduceMotion), label = "progress")
    Canvas(modifier.testTag("capsule-ring")) {
        when (shape) {
            RingShape.Thinking -> repeat(3) { piece(c.accent, turn.value + 120f * it, 46f) }
            RingShape.Acting -> { piece(c.accentSoft, 0f, 360f); piece(c.accent, turn.value, 110f) }
            RingShape.Progress -> { piece(c.accentSoft, 0f, 360f); piece(c.accent, 0f, 360f * filled.value) }
            RingShape.Waiting -> repeat(8) { piece(c.ink3, 45f * it, 22f) }
            RingShape.NeedsYou -> piece(c.warnSolid, 80f, 290f)
        }
    }
}

@Composable
private fun turning(shape: RingShape): State<Float> {
    val ms = when (shape) {
        RingShape.Thinking -> THINK_MS
        RingShape.Acting -> ACT_MS
        else -> 0
    }
    if (ms == 0 || EzerTheme.reduceMotion) return remember { mutableFloatStateOf(0f) }
    return rememberInfiniteTransition(label = "ring").animateFloat(
        0f, 360f, infiniteRepeatable(tween(ms, easing = LinearEasing), RepeatMode.Restart), label = "turn",
    )
}

/** Starts at the top and goes clockwise. */
private fun DrawScope.piece(color: Color, from: Float, sweep: Float) {
    val stroke = 2.dp.toPx()
    drawArc(
        color, from - 90f, sweep, useCenter = false, topLeft = Offset(stroke / 2, stroke / 2),
        size = Size(size.width - stroke, size.height - stroke), style = Stroke(stroke, cap = StrokeCap.Round),
    )
}
