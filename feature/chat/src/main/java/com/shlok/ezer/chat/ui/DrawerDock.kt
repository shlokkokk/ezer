package com.shlok.ezer.chat.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.zIndex
import com.shlok.ezer.platform.TouchFeedback.Moment
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.rememberHaptics
import kotlin.math.roundToInt

/** How many features fit next to each other. Larger text needs wider cells. */
internal fun dockColumns(width: Float, fontScale: Float): Int =
    (width / (64f * (1f + (fontScale - 1f).coerceAtLeast(0f) * 0.6f))).toInt().coerceIn(3, 6)

/** The saved order as one list. The first row of it is what the closed dock shows. */
internal fun dockOrder(saved: List<String>?, keys: List<String>): List<String> = normalizeNavOrder(saved, keys) - NAV_DIVIDER

/** The same list in the saved form, where a mark separates the first row from the rest. */
internal fun dockSaved(order: List<String>, columns: Int): List<String> = order.take(columns) + NAV_DIVIDER + order.drop(columns)

/** The place under a finger at [x], [y] in a grid of [count] cells. Null beside or below them. */
internal fun dockSlot(x: Float, y: Float, cellWidth: Float, cellHeight: Float, columns: Int, count: Int): Int? {
    if (x < 0f || y < 0f || cellWidth <= 0f || cellHeight <= 0f) return null
    val column = (x / cellWidth).toInt()
    val slot = (y / cellHeight).toInt() * columns + column
    return slot.takeIf { column < columns && it < count }
}

private enum class DockTouch { Tap, Long, Other }

/**
 * The features of the app within reach of the thumb: one row of favourites, and the rest when pulled up. Holding one
 * picks it up. What lies in the first row stays visible when the dock is closed.
 */
@Composable
internal fun DrawerDock(entries: List<DrawerEntry>, modifier: Modifier = Modifier) = BoxWithConstraints(modifier.fillMaxWidth()) {
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptics = rememberHaptics()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val inner = maxWidth - DockSide * 2
    val columns = dockColumns(inner.value, density.fontScale)
    val cellWidth = inner / columns
    val cellHeight = with(density) { DockLabel.lineHeight.toDp() } + 52.dp
    val rows = (entries.size + columns - 1) / columns
    val keys = entries.map { it.key }
    var saved by remember { mutableStateOf(DrawerNavPrefs.order(context)) }
    val order = remember(saved, keys) { dockOrder(saved, keys) }
    val byKey = entries.associateBy { it.key }
    fun save(o: List<String>) {
        saved = dockSaved(o, columns)
        DrawerNavPrefs.setOrder(context, dockSaved(o, columns))
    }

    var open by remember { mutableStateOf(false) }
    // While a finger pulls the dock it follows the finger, and settles from there.
    var pulled by remember { mutableStateOf<Float?>(null) }
    val travel = with(density) { (cellHeight * (rows - 1).coerceAtLeast(1)).toPx() }
    val progress by animateFloatAsState(
        pulled ?: if (open) 1f else 0f,
        if (pulled != null) androidx.compose.animation.core.snap() else EzerMotion.standard(reduce), label = "dock",
    )
    var held by remember { mutableStateOf<String?>(null) }
    var pressed by remember { mutableStateOf<String?>(null) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    val latestOrder by rememberUpdatedState(order)
    val latestEntries by rememberUpdatedState(byKey)
    val latestSave by rememberUpdatedState<(List<String>) -> Unit>(::save)
    val latestProgress by rememberUpdatedState(progress)
    val cw = with(density) { cellWidth.toPx() }
    val ch = with(density) { cellHeight.toPx() }

    Column(
        Modifier.fillMaxWidth().draggable(
            rememberDraggableState { dy -> pulled = ((pulled ?: progress) - dy / travel).coerceIn(0f, 1f) },
            Orientation.Vertical, enabled = rows > 1 && held == null,
            onDragStopped = { velocity ->
                val at = pulled ?: if (open) 1f else 0f
                open = if (kotlin.math.abs(velocity) > with(density) { 300.dp.toPx() }) velocity < 0f else at > 0.5f
                pulled = null
            },
        ),
    ) {
        if (rows > 1) DockHandle(open) { open = !open }
        Box(
            Modifier.padding(horizontal = DockSide).fillMaxWidth().height(lerp(cellHeight, cellHeight * rows, progress))
                .clipToBounds().testTag("drawer-nav")
                .pointerInput(cw, ch, columns, rtl) {
                    fun grid(at: Offset) = if (rtl) Offset(size.width - at.x, at.y) else at
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val at = grid(down.position)
                        val key = dockSlot(at.x, at.y, cw, ch, columns, latestOrder.size)?.let(latestOrder::getOrNull) ?: return@awaitEachGesture
                        pressed = key
                        val touch = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            var r: DockTouch? = null
                            while (r == null) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                r = when {
                                    change == null -> DockTouch.Other
                                    change.changedToUpIgnoreConsumed() -> if (change.isConsumed) DockTouch.Other else DockTouch.Tap
                                    change.isConsumed || (change.position - down.position).getDistance() > viewConfiguration.touchSlop -> DockTouch.Other
                                    else -> null
                                }
                            }
                            r
                        } ?: DockTouch.Long
                        pressed = null
                        if (touch == DockTouch.Tap) latestEntries[key]?.onClick?.invoke()
                        if (touch != DockTouch.Long) return@awaitEachGesture
                        haptics.perform(Moment.Lift)
                        finger = at
                        held = key
                        open = true
                        drag(down.id) { change ->
                            change.consume()
                            finger = grid(change.position).let { Offset(it.x.coerceIn(0f, size.width - 1f), it.y.coerceAtLeast(0f)) }
                            // The rows below come into place first, so nothing moves under a finger that has not moved.
                            val to = dockSlot(finger.x, finger.y, cw, ch, columns, latestOrder.size)
                            if (to != null && latestProgress > 0.95f && latestOrder.indexOf(key) != to) {
                                latestSave(moveNav(latestOrder, key, to))
                                haptics.perform(Moment.Slot)
                            }
                        }
                        haptics.perform(Moment.Drop)
                        held = null
                    }
                },
        ) {
            order.forEachIndexed { i, k ->
                val entry = byKey[k] ?: return@forEachIndexed
                key(k) {
                    val lifted = held == k
                    val x by animateDpAsState(cellWidth * (i % columns), EzerMotion.standard(reduce), label = "dock-x")
                    val y by animateDpAsState(cellHeight * (i / columns), EzerMotion.standard(reduce), label = "dock-y")
                    val lift by animateFloatAsState(if (lifted) 1f else 0f, EzerMotion.quick(reduce), label = "dock-lift")
                    DockCell(
                        entry, pressed == k, { lift },
                        Modifier.zIndex(if (lifted) 1f else 0f)
                            .offset {
                                if (lifted) IntOffset((finger.x - cw / 2).roundToInt(), (finger.y - ch * 0.6f).roundToInt())
                                else IntOffset(x.roundToPx(), y.roundToPx())
                            }
                            .width(cellWidth).height(cellHeight)
                            // Rows further down fade in later, as if they lay behind the first one.
                            .graphicsLayer { alpha = if (i < columns || lifted) 1f else ((progress * rows - i / columns + 0.4f) / 1f).coerceIn(0f, 1f) }
                            .then(if (i >= columns && !open) Modifier.clearAndSetSemantics {} else Modifier.dockActions(entry, order, i, columns, ::save)),
                    )
                }
            }
        }
    }
}

private fun Modifier.dockActions(entry: DrawerEntry, order: List<String>, at: Int, columns: Int, save: (List<String>) -> Unit) =
    testTag(entry.tag).semantics(mergeDescendants = true) {
        role = Role.Button
        contentDescription = entry.label
        onClick { entry.onClick(); true }
        fun move(name: String, to: Int) = CustomAccessibilityAction(name) { save(moveNav(order, entry.key, to)); true }
        customActions = buildList {
            if (at > 0) add(move(S.chat.drawerDockMoveEarlier, at - 1))
            if (at < order.size - 1) add(move(S.chat.drawerDockMoveLater, at + 1))
            if (at >= columns) add(move(S.chat.drawerDockToFirstRow, columns - 1))
        }
    }

@Composable
private fun DockHandle(open: Boolean, onToggle: () -> Unit) {
    val state = if (open) S.chat.drawerDockOpen else S.chat.drawerDockClosed
    val label = S.chat.drawerAllFeatures
    Box(
        Modifier.fillMaxWidth().height(20.dp)
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onToggle)
            .semantics { contentDescription = label; stateDescription = state }
            .testTag("drawer-all-features"),
        contentAlignment = Alignment.Center,
    ) { Box(Modifier.size(width = 32.dp, height = 4.dp).background(EzerTheme.colors.edge, CircleShape)) }
}

@Composable
private fun DockCell(entry: DrawerEntry, pressed: Boolean, lift: () -> Float, modifier: Modifier) {
    val c = EzerTheme.colors
    val press by animateFloatAsState(if (pressed) 1f else 0f, EzerMotion.quick(EzerTheme.reduceMotion), label = "dock-press")
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(
            Modifier.graphicsLayer {
                val s = 1f - 0.06f * press + 0.08f * lift()
                scaleX = s; scaleY = s
                shadowElevation = 8.dp.toPx() * lift()
                shape = EzerShapes.Chip
                clip = true
            }.background(if (lift() > 0f) c.bg else if (press > 0f) c.fill.copy(alpha = c.fill.alpha * press) else Color.Transparent)
                .fillMaxWidth().padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(entry.icon, null, Modifier.size(24.dp), tint = c.ink)
            Text(
                entry.short, Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 6.dp),
                style = DockLabel, color = c.ink2, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val DockSide: Dp = 12.dp
private val DockLabel = EzerType.Micro
