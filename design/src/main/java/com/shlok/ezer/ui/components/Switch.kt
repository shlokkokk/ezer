package com.shlok.ezer.ui.components

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.shlok.ezer.platform.TouchFeedback.Moment
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.rememberHaptics
import kotlin.math.PI
import kotlin.math.sin

/**
 * The switch of a row that does nothing else when tapped. The whole [ListRow] then toggles it, and a screen reader
 * hears one thing (title, on or off) instead of a title and a nameless switch.
 */
@Stable
internal class RowSwitch {
    var present by mutableStateOf(false)
    var checked by mutableStateOf(false)
    var enabled by mutableStateOf(true)

    /** The test tag and spoken label given to the switch. They belong to the row while the row is the switch. */
    var modifier by mutableStateOf<Modifier>(Modifier)
    var onToggle: (Boolean) -> Unit = {}
    val interaction = MutableInteractionSource()

    fun target(): Modifier = modifier.toggleable(checked, interaction, indication = null, enabled, Role.Switch) { onToggle(it) }
}

/** Null where a switch has to be its own target: outside a row, or in a row that opens something. */
internal val LocalRowSwitch = compositionLocalOf<RowSwitch?> { null }

/** What a switch that is its own target in a row is about, for a screen reader. */
internal val LocalRowTitle = compositionLocalOf { "" }

private val TrackWidth = 44.dp
private val TrackHeight = 26.dp
private val ThumbInset = 2.dp
private val ThumbRadius = 11.dp

/**
 * Shows [checked] and nothing else: if saving fails, the caller's value stays and so does the thumb.
 * With a null [onCheckedChange] it is only a picture of the state, and the row around it handles the tap.
 */
@Composable
fun EzerSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    val haptics = rememberHaptics()
    val change by rememberUpdatedState(onCheckedChange)
    val toggle = remember(haptics) { { on: Boolean ->
        haptics.perform(if (on) Moment.ToggleOn else Moment.ToggleOff)
        change?.invoke(on)
        Unit
    } }
    val row = LocalRowSwitch.current?.takeIf { onCheckedChange != null }
    if (row != null) {
        SideEffect {
            row.checked = checked
            row.enabled = enabled
            if (!row.present) row.modifier = modifier
            row.onToggle = toggle
            row.present = true
        }
        DisposableEffect(row) { onDispose { row.present = false } }
    }
    val ownInteraction = remember { MutableInteractionSource() }
    val interaction = row?.interaction ?: ownInteraction
    val pressed by interaction.collectIsPressedAsState()

    // While a finger drags the thumb it is where the finger is; letting go decides by the nearer end.
    var drag by remember { mutableStateOf(false) }
    var dragged by remember { mutableFloatStateOf(0f) }
    val travel = with(LocalDensity.current) { (TrackWidth - (ThumbInset + ThumbRadius) * 2).toPx() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val goal = if (drag) dragged else if (checked) 1f else 0f
    val position by animateFloatAsState(goal, if (drag) EzerMotion.quick(reduce) else EzerMotion.expressive(reduce), label = "switch")
    val held by animateFloatAsState(if ((pressed || drag) && enabled && !reduce) 1f else 0f, EzerMotion.quick(reduce), label = "switch-held")

    val off = c.greySoft.copy(alpha = c.greySoft.alpha * 2f)
    val track by animateColorAsState(if (checked) c.accent else off, EzerMotion.quick(reduce), label = "switch-track")
    val thumb = if (checked) c.onAccent else c.thumb
    val shadow = c.floatShadow
    val about = LocalRowTitle.current
    Box(
        (if (row != null) Modifier else if (about.isEmpty()) modifier else modifier.semantics { contentDescription = about })
            .then(
                if (onCheckedChange != null && row == null) Modifier.minimumInteractiveComponentSize()
                    .toggleable(checked, interaction, indication = null, enabled, Role.Switch) { toggle(it) }
                else Modifier,
            )
            .then(
                if (onCheckedChange == null || !enabled) Modifier else Modifier.draggable(
                    rememberDraggableState { dragged = (dragged + (if (rtl) -it else it) / travel).coerceIn(0f, 1f) },
                    Orientation.Horizontal,
                    onDragStarted = { dragged = if (checked) 1f else 0f; drag = true },
                    onDragStopped = {
                        drag = false
                        if ((dragged > 0.5f) != checked) toggle(!checked)
                    },
                ),
            )
            .size(TrackWidth, TrackHeight)
            .alpha(if (enabled) 1f else 0.4f)
            .drawBehind {
                drawRoundRect(track, cornerRadius = CornerRadius(size.height / 2))
                val r = ThumbRadius.toPx()
                val inset = ThumbInset.toPx()
                val along = if (rtl) 1f - position else position
                val centre = inset + r + (size.width - 2 * (inset + r)) * along
                // The thumb grows a little under a finger, and stretches on its way across.
                val stretch = 1f + 0.18f * held + (if (reduce) 0f else 0.22f * sin(PI.toFloat() * position.coerceIn(0f, 1f)))
                val w = r * 2 * stretch
                val h = r * 2
                val left = (centre - w / 2).coerceIn(inset, size.width - inset - w)
                val top = size.height / 2 - r
                fun pill(color: androidx.compose.ui.graphics.Color, grow: Float, down: Float) = drawRoundRect(
                    color, Offset(left - grow, top - grow + down), Size(w + grow * 2, h + grow * 2), CornerRadius(h / 2 + grow),
                )
                pill(shadow.copy(alpha = 0.10f), 0.5.dp.toPx(), 0.8.dp.toPx())
                pill(shadow.copy(alpha = 0.12f), 0.5.dp.toPx(), 0f)
                pill(thumb, 0f, 0f)
            },
    )
}
