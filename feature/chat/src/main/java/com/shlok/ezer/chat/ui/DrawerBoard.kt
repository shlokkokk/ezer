package com.shlok.ezer.chat.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.shlok.ezer.platform.TouchFeedback.Moment
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerRadius
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.rememberHaptics
import kotlin.math.roundToInt

private enum class TileTouch { Tap, Long, Other }

/**
 * The Apps side: the four features above the chats as tiles, the others as rows below, each with a line about it.
 * Hold one and carry it to another place, as on the home screen of a phone.
 */
@Composable
internal fun DrawerBoard(entries: List<DrawerEntry>, order: BoardOrder, facts: Map<String, String>, bottom: Dp, modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    val scroll = rememberScrollState()
    BoxWithConstraints(modifier.fillMaxSize().testTag("drawer-board")) {
        val page = with(LocalDensity.current) { (maxHeight - bottom).toPx() }
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = BoardSide, end = BoardSide, bottom = bottom + 12.dp)) {
            BoardTiles(entries.associateBy { it.key }, order.order, facts, scroll, page, order::place)
            AnimatedVisibility(!order.arranged) {
                Text(
                    S.chat.boardHint, Modifier.fillMaxWidth().padding(horizontal = DrawerEdge - BoardSide, vertical = 10.dp).testTag("board-hint"),
                    style = EzerType.Hint, color = c.ink3,
                )
            }
        }
    }
}

@Composable
private fun BoardTiles(
    entries: Map<String, DrawerEntry>, order: List<String>, facts: Map<String, String>, scroll: ScrollState, page: Float, onPlace: (List<String>) -> Unit,
) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    val density = LocalDensity.current
    val haptics = rememberHaptics()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val columns = boardColumns(maxWidth.value, density.fontScale)
    val slots = remember(order.size, columns) { boardSlots(order.size, columns) }
    val measurer = rememberTextMeasurer()
    val texts = entries.values.map { it.short to (facts[it.key] ?: it.about) }
    // As tall as the longest text needs at this width, in every language and letter size. All of a kind are equal, so nothing jumps while one is carried.
    val measure = remember(density, maxWidth, columns, texts) {
        with(density) {
            fun words(width: Dp) = texts.maxOfOrNull { (name, about) ->
                val room = Constraints(maxWidth = width.roundToPx().coerceAtLeast(1))
                measurer.measure(name, TileName, constraints = room).size.height + measurer.measure(about, TileLine, constraints = room).size.height
            }.let { (it ?: 0) + 2.dp.toPx() }
            val besideIcon = TileIcon + TileBesideIcon
            val tile = if (columns == 1) maxOf(words(maxWidth - BoardGap - 28.dp - besideIcon), TileIcon.toPx()) + (TileInner * 2 + BoardGap).toPx()
            else words(maxWidth / columns - BoardGap - TileInner * 2) + (TileInner * 2 + BoardGap + TileIcon + TileBetween).toPx()
            val row = maxOf(words(maxWidth - BoardGap - 12.dp - besideIcon), TileIcon.toPx()) + (RowInner * 2 + BoardGap).toPx()
            BoardSize(maxWidth.toPx() / columns, tile + 1f, row + 1f, SectionText.lineHeight.toPx() + 22.dp.toPx())
        }
    }
    var held by remember { mutableStateOf<String?>(null) }
    var pressed by remember { mutableStateOf<String?>(null) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    // Where in the tile the finger took it, from 0 to 1, so it stays there also when the tile changes its size on the way.
    var grip by remember { mutableStateOf(Offset.Zero) }
    val nowOrder by rememberUpdatedState(order)
    val nowSlots by rememberUpdatedState(slots)
    val nowEntries by rememberUpdatedState(entries)
    val place by rememberUpdatedState(onPlace)

    fun carry() {
        val key = held ?: return
        val to = measure.at(finger.x, finger.y, nowSlots) ?: return
        if (to == nowOrder.indexOf(key)) return
        place(moveNav(nowOrder, key, to))
        haptics.perform(Moment.Slot)
    }
    // At the upper or lower end the page moves along under the tile in the hand.
    if (held != null) LaunchedEffect(page, measure) {
        val edge = with(density) { 72.dp.toPx() }
        val fastest = with(density) { 9.dp.toPx() }
        while (true) withFrameNanos { }.also {
            val by = scroll.dispatchRawDelta(edgeScroll(finger.y - scroll.value, page, edge, fastest))
            if (by != 0f) { finger = finger.copy(y = finger.y + by); carry() }
        }
    }

    listOf(S.chat.boardFavourites, S.chat.boardOthers).forEachIndexed { group, name ->
        val first = slots.firstOrNull { it.group == group } ?: return@forEachIndexed
        Text(
            name,
            Modifier.offset { IntOffset(0, (measure.top(first, slots) - measure.label).roundToInt()) }.height(with(density) { measure.label.toDp() })
                .padding(start = DrawerEdge - BoardSide, bottom = 6.dp).wrapContentHeight(Alignment.Bottom).semantics { heading() },
            style = SectionText, color = c.ink3, maxLines = 1,
        )
    }
    Box(
        Modifier.fillMaxWidth().height(with(density) { measure.height(slots).toDp() }).pointerInput(measure, columns, rtl) {
            fun grid(at: Offset) = if (rtl) Offset(size.width - at.x, at.y) else at
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val at = grid(down.position)
                val key = measure.at(at.x, at.y, nowSlots)?.let(nowOrder::getOrNull) ?: return@awaitEachGesture
                pressed = key
                val touch = try {
                    withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        var r: TileTouch? = null
                        while (r == null) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                            r = when {
                                change == null -> TileTouch.Other
                                change.changedToUpIgnoreConsumed() -> if (change.isConsumed) TileTouch.Other else TileTouch.Tap
                                change.isConsumed || (change.position - down.position).getDistance() > viewConfiguration.touchSlop -> TileTouch.Other
                                else -> null
                            }
                        }
                        r
                    } ?: TileTouch.Long
                } finally {
                    pressed = null
                }
                if (touch == TileTouch.Tap) nowEntries[key]?.onClick?.invoke()
                if (touch != TileTouch.Long) return@awaitEachGesture
                haptics.perform(Moment.Lift)
                finger = at
                nowSlots.getOrNull(nowOrder.indexOf(key))?.let {
                    grip = Offset((at.x - it.column * measure.cellWidth) / (it.span * measure.cellWidth), (at.y - measure.top(it, nowSlots)) / measure.height(it))
                }
                held = key
                try {
                    drag(down.id) { change ->
                        change.consume()
                        finger = grid(change.position).let { Offset(it.x.coerceIn(0f, size.width - 1f), it.y.coerceIn(0f, size.height - 1f)) }
                        carry()
                    }
                } finally {
                    held = null
                }
                haptics.perform(Moment.Drop)
            }
        },
    ) {
        order.forEachIndexed { i, name ->
            val entry = entries[name] ?: return@forEachIndexed
            val slot = slots[i]
            key(name) {
                val lifted = held == name
                val x by animateFloatAsState(slot.column * measure.cellWidth, EzerMotion.standard(reduce), label = "tile-x")
                val y by animateFloatAsState(measure.top(slot, slots), EzerMotion.standard(reduce), label = "tile-y")
                val width by animateFloatAsState(slot.span * measure.cellWidth, EzerMotion.standard(reduce), label = "tile-width")
                val height by animateFloatAsState(measure.height(slot), EzerMotion.standard(reduce), label = "tile-height")
                val boxed by animateFloatAsState(if (slot.group == 0) 1f else 0f, EzerMotion.standard(reduce), label = "tile-box")
                val lift by animateFloatAsState(if (lifted) 1f else 0f, EzerMotion.quick(reduce), label = "tile-lift")
                Tile(
                    entry, facts[name], flat = columns == 1 || slot.group == 1, pressed == name, { boxed }, { lift },
                    Modifier.zIndex(if (lifted) 2f else if (lift > 0f) 1f else 0f)
                        .offset {
                            if (lifted) IntOffset((finger.x - width * grip.x).roundToInt(), (finger.y - height * grip.y).roundToInt())
                            else IntOffset(x.roundToInt(), y.roundToInt())
                        }
                        .size(with(density) { width.toDp() }, with(density) { height.toDp() })
                        .tileActions(entry, facts[name], order, i, onPlace),
                )
            }
        }
    }
}

private fun Modifier.tileActions(
    entry: DrawerEntry, fact: String?, order: List<String>, at: Int, place: (List<String>) -> Unit,
) = testTag(entry.tag).semantics(mergeDescendants = true) {
    role = Role.Button
    contentDescription = entry.label
    if (fact != null) stateDescription = fact
    onClick { entry.onClick(); true }
    fun move(name: String, to: Int) = CustomAccessibilityAction(name) { place(moveNav(order, entry.key, to)); true }
    customActions = buildList {
        if (at > 0) add(move(S.chat.drawerDockMoveEarlier, at - 1))
        if (at < order.size - 1) add(move(S.chat.drawerDockMoveLater, at + 1))
        if (at >= FAVOURITES) add(move(S.chat.boardToFavourites, 0))
    }
}

/** [fact] is what is new. Without it the tile says what it is for, more quietly. */
@Composable
private fun Tile(entry: DrawerEntry, fact: String?, flat: Boolean, pressed: Boolean, boxed: () -> Float, lift: () -> Float, modifier: Modifier) {
    val c = EzerTheme.colors
    val press by animateFloatAsState(if (pressed) 1f else 0f, EzerMotion.quick(EzerTheme.reduceMotion), label = "tile-press")
    val icon = @Composable { Icon(entry.icon, null, Modifier.size(TileIcon), tint = if (fact != null) c.accent else c.ink) }
    val words = @Composable { at: Modifier ->
        Column(at) {
            Text(entry.short, style = TileName, color = c.ink)
            Spacer(Modifier.height(2.dp))
            Text(fact ?: entry.about, style = TileLine, color = if (fact != null) c.ink2 else c.ink3)
        }
    }
    Box(
        modifier.padding(BoardGap / 2).graphicsLayer {
            val s = 1f - 0.04f * press + 0.05f * lift()
            scaleX = s; scaleY = s
        }.drawBehind {
            val round = CornerRadius(EzerRadius.Card.toPx())
            val box = maxOf(boxed(), lift(), press)
            drawRoundRect(c.bg, cornerRadius = round, alpha = box)
            drawRoundRect(c.fill, cornerRadius = round, alpha = box)
            // In the hand it is outlined: a shadow would not show in the dark.
            if (lift() > 0f) drawRoundRect(c.accent.copy(alpha = lift()), Offset.Zero, Size(size.width, size.height), round, style = Stroke(1.5.dp.toPx()))
        },
    ) {
        Crossfade(flat, animationSpec = EzerMotion.quick(EzerTheme.reduceMotion), label = "tile-shape") { isFlat ->
            if (isFlat) Row(Modifier.fillMaxSize().padding(horizontal = 6.dp + 8.dp * boxed()), Arrangement.spacedBy(TileBesideIcon), Alignment.CenterVertically) {
                icon()
                words(Modifier.weight(1f))
            } else Column(Modifier.fillMaxSize().padding(TileInner), Arrangement.spacedBy(TileBetween)) {
                icon()
                words(Modifier.fillMaxWidth())
            }
        }
    }
}

private val BoardSide = 12.dp
private val BoardGap = 8.dp
private val TileInner = 14.dp
private val RowInner = 4.dp
private val TileIcon = 24.dp
private val TileBetween = 12.dp
private val TileBesideIcon = 14.dp
private val TileName = EzerType.Value.copy(fontWeight = FontWeight.Medium)
private val TileLine = EzerType.Hint
