package com.shlok.ezer.ui.theme

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring

/**
 * How things move. Three springs, so a new touch continues from where the last one was instead of starting over:
 * [quick] for presses, colour and transparency, [standard] for things that change place or size, and [expressive]
 * for small moments that may pass their goal a little (a switch, a checkmark). Only [expressive] ever overshoots.
 */
object EzerMotion {
    const val PAGE_MS = 220
    const val SWITCH_MS = 200

    val Decelerate: Easing = CubicBezierEasing(0f, 0f, 0.2f, 1f)

    fun <T> quick(reduceMotion: Boolean): FiniteAnimationSpec<T> =
        if (reduceMotion) snap() else spring(Spring.DampingRatioNoBouncy, stiffness = 900f)

    fun <T> standard(reduceMotion: Boolean): FiniteAnimationSpec<T> =
        if (reduceMotion) snap() else spring(Spring.DampingRatioNoBouncy, stiffness = 420f)

    fun <T> expressive(reduceMotion: Boolean): FiniteAnimationSpec<T> =
        if (reduceMotion) snap() else spring(dampingRatio = 0.74f, stiffness = 480f)

    /** Slower than [standard]: the rows of a new page settle after its title is on the way. */
    fun <T> arrive(): FiniteAnimationSpec<T> = spring(Spring.DampingRatioNoBouncy, stiffness = 210f)

    fun <T> switch(reduceMotion: Boolean): AnimationSpec<T> = quick(reduceMotion)
}
