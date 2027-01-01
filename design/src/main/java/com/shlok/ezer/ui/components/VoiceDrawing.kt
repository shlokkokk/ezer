package com.shlok.ezer.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.shlok.ezer.ui.theme.EzerTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** The loudness of a voice made smooth, and the time its shape moves by. Both are read while drawing. */
@Stable
class VoiceMotion {
    var time by mutableFloatStateOf(0f)
    var loud by mutableFloatStateOf(0f)
}

/** Follows [level] while [on]. Silent it rests, and nothing is drawn again. */
@Composable
fun rememberVoiceMotion(on: Boolean, level: () -> Float): VoiceMotion {
    val motion = remember { VoiceMotion() }
    val still = EzerTheme.reduceMotion
    val now by rememberUpdatedState(level)
    LaunchedEffect(on, still) {
        if (!on) { motion.loud = 0f; return@LaunchedEffect }
        var last = 0L
        while (true) withFrameNanos { at ->
            val dt = if (last == 0L) 0f else ((at - last) / 1e9f).coerceAtMost(0.05f)
            last = at
            val goal = now()
            // Up with the voice at once, down softly.
            motion.loud += (goal - motion.loud) * (1f - exp(-dt * if (goal > motion.loud) 22f else 7f))
            if (!still) motion.time += dt
        }
    }
    return motion
}

/** A circle whose edge is moved by the voice. Silent it is a plain circle. */
fun DrawScope.voiceShape(radius: Float, voice: Float, time: Float, color: Color) {
    if (voice < 0.01f) { drawCircle(color, radius); return }
    val path = Path()
    for (i in 0 until POINTS) {
        val a = (2 * PI * i / POINTS).toFloat()
        val wave = 0.5f * sin(2 * a + time * 2.1f) + 0.3f * sin(3 * a - time * 2.9f) + 0.2f * sin(5 * a + time * 4.3f)
        val r = radius * (1f + 0.16f * voice * wave)
        val x = center.x + r * cos(a)
        val y = center.y + r * sin(a)
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path, color)
}

private const val POINTS = 96
