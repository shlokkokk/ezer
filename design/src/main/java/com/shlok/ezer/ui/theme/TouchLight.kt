package com.shlok.ezer.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * What anything that can be tapped shows under the finger: a soft light that is brightest where it was touched. It fades in
 * and out and never spreads, so a quick tap does not leave a circle running over the page that opens.
 */
internal class TouchLight(private val ink: Color, private val reduceMotion: Boolean) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = LightNode(interactionSource, ink, reduceMotion)
    override fun equals(other: Any?): Boolean = other is TouchLight && other.ink == ink && other.reduceMotion == reduceMotion
    override fun hashCode(): Int = 31 * ink.hashCode() + reduceMotion.hashCode()
}

private class LightNode(
    private val source: InteractionSource, private val ink: Color, private val reduceMotion: Boolean,
) : Modifier.Node(), DrawModifierNode {
    private val light = Animatable(0f)
    private var at = Offset.Unspecified

    override fun onAttach() {
        coroutineScope.launch {
            val touches = ArrayList<PressInteraction.Press>()
            var focused = 0
            var hovered = 0
            source.interactions.collect {
                when (it) {
                    is PressInteraction.Press -> { touches += it; at = it.pressPosition }
                    is PressInteraction.Release -> touches -= it.press
                    is PressInteraction.Cancel -> touches -= it.press
                    is FocusInteraction.Focus -> focused++
                    is FocusInteraction.Unfocus -> focused--
                    is HoverInteraction.Enter -> hovered++
                    is HoverInteraction.Exit -> hovered--
                }
                val goal = lightFor(touches.isNotEmpty(), focused > 0, hovered > 0)
                // A tap can be over before the light is up. It still gets there first, then goes.
                val tapped = it is PressInteraction.Release && light.value < SEEN
                launch {
                    if (tapped) light.animateTo(1f, EzerMotion.quick(reduceMotion))
                    light.animateTo(goal, if (goal > light.value) EzerMotion.quick(reduceMotion) else EzerMotion.standard(reduceMotion))
                }
            }
        }
        coroutineScope.launch { androidx.compose.runtime.snapshotFlow { light.value }.collect { invalidateDraw() } }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val now = light.value
        if (now <= 0f) return
        val round = CornerRadius(minOf(ROUND.toPx(), size.minDimension / 2))
        drawRoundRect(ink.copy(alpha = EVEN * now), cornerRadius = round)
        if (at.isSpecified()) drawRoundRect(
            Brush.radialGradient(
                listOf(ink.copy(alpha = BRIGHT * now), Color.Transparent), center = at,
                radius = maxOf(size.minDimension, REACH.toPx()),
            ),
            cornerRadius = round,
        )
    }

    private fun Offset.isSpecified() = this != Offset.Unspecified

    private companion object {
        val ROUND = 14.dp
        val REACH = 120.dp
        const val EVEN = 0.05f
        const val BRIGHT = 0.08f
        const val SEEN = 0.8f
    }
}

/** How strong the light is: full under a finger, weaker for the element a keyboard is on, weakest below a mouse. */
internal fun lightFor(pressed: Boolean, focused: Boolean, hovered: Boolean): Float = when {
    pressed -> 1f
    focused -> 0.9f
    hovered -> 0.5f
    else -> 0f
}
