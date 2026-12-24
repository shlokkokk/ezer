package com.shlok.ezer.chat.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.shlok.ezer.platform.TouchFeedback.Moment
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.strings.platform
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.rememberHaptics
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal enum class SwipeAct { None, Archive, Delete }

/** What letting go at [moved] of a row [width] wide does. A short pull archives, a long one deletes. */
internal fun swipeAct(moved: Float, width: Float): SwipeAct = when {
    width <= 0f || moved < width * 0.24f -> SwipeAct.None
    moved < width * 0.62f -> SwipeAct.Archive
    else -> SwipeAct.Delete
}

/**
 * A chat that can be pulled away from the edge the side menu opens from. The other direction closes the menu, so a pull
 * that way is left to it. [onAct] returns true when the row is gone, or false when it has to come back, such as when a
 * question is asked first.
 */
@Composable
internal fun SwipeRow(enabled: Boolean, onAct: (SwipeAct) -> Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (!enabled) return Box(modifier) { content() }
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val moved = remember { Animatable(0f) }
    var act by remember { mutableStateOf(SwipeAct.None) }
    val latest by rememberUpdatedState(onAct)
    Box(
        modifier.pointerInput(rtl) {
            val way = if (rtl) -1f else 1f
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var over = 0f
                val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, by ->
                    if (by * way > 0f) { change.consume(); over = by * way }
                } ?: return@awaitEachGesture
                val speed = VelocityTracker()
                var at = moved.value + over
                scope.launch { moved.snapTo(at) }
                val finished = horizontalDrag(start.id) { change ->
                    speed.addPointerInputChange(change)
                    at = (at + change.positionChange().x * way).coerceIn(0f, size.width.toFloat())
                    change.consume()
                    val next = swipeAct(at, size.width.toFloat())
                    if (next != act) { if (next > act) haptics.perform(Moment.Threshold); act = next }
                    val place = at
                    scope.launch { moved.snapTo(place) }
                }
                // Thrown back at the last moment: that is a change of mind.
                val chosen = if (finished && speed.calculateVelocity().x * way > -800.dp.toPx()) act else SwipeAct.None
                val width = size.width.toFloat()
                scope.launch {
                    if (chosen != SwipeAct.None) {
                        moved.animateTo(width, EzerMotion.quick(reduce))
                        if (latest(chosen)) { haptics.perform(Moment.Done); return@launch }
                    }
                    moved.animateTo(0f, EzerMotion.standard(reduce))
                    act = SwipeAct.None
                }
            }
        },
    ) {
        if (moved.value > 0f) {
            val delete = act == SwipeAct.Delete
            Row(
                Modifier.matchParentSize().padding(horizontal = DrawerRowOuter).background(if (delete) c.bad else c.fill, NavShape)
                    .padding(horizontal = DrawerRowInner),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(DrawerIconGap),
            ) {
                val ink = if (delete) c.bg else if (act == SwipeAct.None) c.ink3 else c.ink
                Icon(if (delete) EzerIcons.Trash else EzerIcons.Archive, null, Modifier.size(20.dp), tint = ink)
                Text(
                    if (delete) S.platform.confirmDelete else S.chat.drawerArchive,
                    Modifier.graphicsLayer { alpha = (moved.value / 96.dp.toPx() - 0.6f).coerceIn(0f, 1f) },
                    style = EzerType.Label, color = ink, maxLines = 1,
                )
            }
        }
        Box(Modifier.offset { IntOffset(moved.value.roundToInt(), 0) }) { content() }
    }
}
