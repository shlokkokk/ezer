package com.shlok.ezer.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import com.shlok.ezer.ui.theme.EzerTheme

/**
 * Draws the eye to something that needs the user: from 1 down to 0 and back, a few [times], then it rests at 1. It starts
 * again when [on] turns true again. Read it while drawing, so the page is not built anew for every frame.
 */
@Composable
fun rememberPulse(on: Boolean, times: Int = 3): State<Float> {
    val reduce = EzerTheme.reduceMotion
    val pulse = remember { Animatable(1f) }
    LaunchedEffect(on, reduce) {
        pulse.snapTo(1f)
        if (!on || reduce) return@LaunchedEffect
        repeat(times) {
            pulse.animateTo(0f, tween(HALF_MS))
            pulse.animateTo(1f, tween(HALF_MS))
        }
    }
    return pulse.asState()
}

private const val HALF_MS = 700
