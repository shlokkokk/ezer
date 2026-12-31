package com.shlok.ezer.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.shlok.ezer.platform.TouchFeedback.Moment
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.rememberHaptics
import kotlin.math.roundToInt

/**
 * The one slider of the app: a thin line with a round knob that grows under the finger. With [steps] the hand feels every stop.
 * It fills from the start of the line, also right to left. Give it a name with `contentDescription` when no text beside it says one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EzerSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    onDone: (() -> Unit)? = null,
) {
    val c = EzerTheme.colors
    val haptics = rememberHaptics()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val dragged by interaction.collectIsDraggedAsState()
    val held by animateFloatAsState(if (pressed || dragged) 1f else 0f, EzerMotion.quick(EzerTheme.reduceMotion), label = "slider-held")
    fun stop(at: Float) = ((at - range.start) / (range.endInclusive - range.start) * (steps + 1)).roundToInt()
    val line = remember(steps, range) { SliderState(value = value, steps = steps, trackRange = range) }
    line.value = value
    Slider(
        state = line,
        onValueChange = {
            if (steps > 0 && stop(it) != stop(value)) haptics.perform(Moment.Slot)
            onValueChange(it)
        },
        modifier = modifier.alpha(if (enabled) 1f else DISABLED),
        enabled = enabled, onValueChangeFinished = onDone, interactionSource = interaction,
        thumb = {
            Box(
                Modifier.size(Knob).graphicsLayer { scaleX = 1f + GROWS * held; scaleY = scaleX }
                    .shadow(KnobLift, CircleShape).background(c.accent, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Box(Modifier.size(KnobHeart).background(c.onAccent, CircleShape)) }
        },
        track = { state ->
            val filled = ((state.value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth().height(Line).clip(CircleShape).background(c.greySoft.copy(alpha = c.greySoft.alpha * 2f))) {
                Box(Modifier.fillMaxWidth(filled).fillMaxHeight().background(c.accent, CircleShape))
            }
        },
    )
}

private const val DISABLED = 0.4f
private const val GROWS = 0.15f
private val Line = 4.dp
private val Knob = 20.dp
private val KnobHeart = 8.dp
private val KnobLift = 1.dp
