package com.shlok.ezer.assistant.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.voice
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.components.rememberVoiceMotion
import com.shlok.ezer.ui.components.voiceShape
import kotlin.math.min

/** What the microphone of the panel does. Each one has its own symbol, colour and words, so none has to be guessed. */
internal enum class PanelMic { Off, On, Writing, Sending }

private const val HOLD_MS = 300L

/**
 * The microphone as one large thing. On it is blue and moves with the voice. Off it is grey, still, and a line is drawn through
 * it. Before words go out by themselves a ring around it runs empty. [woken] counts the times the phrase called it up, and each
 * time it grows out of the middle and sends one ring outwards.
 */
@Composable
internal fun MicDisc(
    mic: PanelMic, level: () -> Float, woken: Int, sendsInMs: Int,
    onTap: () -> Unit, onHoldStart: () -> Unit, onHoldEnd: () -> Unit, modifier: Modifier = Modifier,
) {
    val c = EzerTheme.colors
    val still = EzerTheme.reduceMotion
    val on = mic == PanelMic.On
    val motion = rememberVoiceMotion(on, level)
    val core by animateColorAsState(if (mic == PanelMic.Off) c.fill else c.accent, EzerMotion.quick(still), label = "core")
    val sign by animateColorAsState(if (mic == PanelMic.Off) c.ink else c.onAccent, EzerMotion.quick(still), label = "sign")
    val halo by animateFloatAsState(if (on) 1f else 0f, EzerMotion.standard(still), label = "halo")
    val slash by animateFloatAsState(if (mic == PanelMic.Off) 1f else 0f, EzerMotion.standard(still), label = "slash")

    val grown = remember { Animatable(if (woken == 0 || still) 1f else 0.4f) }
    val ripple = remember { Animatable(1f) }
    LaunchedEffect(woken) {
        if (woken == 0 || still) return@LaunchedEffect
        grown.snapTo(0.4f)
        grown.animateTo(1f, EzerMotion.expressive(false))
    }
    LaunchedEffect(woken) {
        if (woken == 0 || still) return@LaunchedEffect
        ripple.snapTo(0f)
        ripple.animateTo(1f, EzerMotion.arrive())
    }
    val left = remember { Animatable(0f) }
    LaunchedEffect(mic, sendsInMs) {
        if (mic != PanelMic.Sending) { left.snapTo(0f); return@LaunchedEffect }
        left.snapTo(1f)
        // A clock, so it runs evenly.
        left.animateTo(0f, tween(sendsInMs, easing = LinearEasing))
    }
    val turn = remember { Animatable(0f) }
    LaunchedEffect(mic, still) {
        if (mic != PanelMic.Writing || still) { turn.snapTo(0f); return@LaunchedEffect }
        while (true) { turn.snapTo(0f); turn.animateTo(360f, tween(TURN_MS, easing = LinearEasing)) }
    }

    val now by rememberUpdatedState(mic)
    val tap by rememberUpdatedState(onTap)
    val start by rememberUpdatedState(onHoldStart)
    val end by rememberUpdatedState(onHoldEnd)
    val does = when (mic) {
        PanelMic.Off -> S.voice.micTurnOn
        PanelMic.On -> S.voice.micTurnOff
        PanelMic.Writing, PanelMic.Sending -> S.voice.micKeep
    }
    val says = micTitle(mic)
    val name = S.voice.micName
    Box(
        modifier.testTag("assistant-mic")
            .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = name; stateDescription = says; onClick(does) { tap(); true } }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    // Only a microphone that is off can be held to talk. Any press on one that is on turns it off, and never sends.
                    if (now != PanelMic.Off) {
                        if (waitForUpOrCancellation() != null) tap()
                        return@awaitEachGesture
                    }
                    val tapped = withTimeoutOrNull(HOLD_MS) { waitForUpOrCancellation() != null }
                    if (tapped != null) {
                        if (tapped) tap()
                        return@awaitEachGesture
                    }
                    start()
                    do { val e = awaitPointerEvent() } while (e.changes.any { it.pressed })
                    end()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = min(size.width, size.height) / 2
            val voice = motion.loud * halo
            val size = grown.value
            if (ripple.value < 1f) drawCircle(c.accent.copy(alpha = 0.5f * (1f - ripple.value)), radius * (0.7f + 0.3f * ripple.value), style = Stroke(2.dp.toPx()))
            if (halo > 0f) voiceShape(radius * (0.72f + 0.08f * halo + 0.16f * voice) * size, voice, motion.time, c.accentSoft)
            voiceShape(radius * (0.72f + 0.06f * voice) * size, voice * 0.8f, motion.time + 2f, core)
            val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
            val ring = radius * 0.86f
            val at = Offset(center.x - ring, center.y - ring)
            val box = Size(ring * 2, ring * 2)
            if (slash > 0f) drawCircle(c.greySoft.copy(alpha = c.greySoft.alpha * slash), radius * 0.72f, style = Stroke(1.5.dp.toPx()))
            if (mic == PanelMic.Sending) drawArc(c.accent, -90f, 360f * left.value, false, at, box, style = stroke)
            if (mic == PanelMic.Writing) drawArc(c.accent, turn.value - 90f, 90f, false, at, box, style = stroke)
        }
        Box(Modifier.fillMaxWidth(0.34f), contentAlignment = Alignment.Center) {
            Icon(if (mic == PanelMic.Sending) EzerIcons.Up else EzerIcons.Mic, null, Modifier.fillMaxWidth(), tint = sign)
            // The same line as in the crossed out symbol, drawn while it turns off.
            Canvas(Modifier.matchParentSize()) {
                if (slash <= 0f) return@Canvas
                val unit = size.width / 24f
                val line = Path().apply { moveTo(3.5f * unit, 3.5f * unit); lineTo(20.5f * unit, 20.5f * unit) }
                val part = Path()
                PathMeasure().run { setPath(line, false); getSegment(0f, length * slash, part) }
                drawPath(part, core, style = Stroke(5.5f * unit, cap = StrokeCap.Round))
                drawPath(part, sign, style = Stroke(2f * unit, cap = StrokeCap.Round))
            }
        }
    }
}

internal fun micTitle(mic: PanelMic): String = when (mic) {
    PanelMic.Off -> S.voice.micOff
    PanelMic.On -> S.voice.micOn
    PanelMic.Writing -> S.voice.micWriting
    PanelMic.Sending -> S.voice.micSending
}

private const val TURN_MS = 1_100
