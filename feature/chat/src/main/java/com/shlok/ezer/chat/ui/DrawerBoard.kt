package com.shlok.ezer.chat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.shlok.ezer.platform.TouchFeedback.Moment
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerRadius
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.rememberHaptics
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What a wide tile says about now, by the key of the tile, such as when the next schedule runs. The app fills it in. */
val LocalBoardFacts = staticCompositionLocalOf<suspend () -> Map<String, String>> { { emptyMap() } }

private enum class TileTouch { Tap, Long, Other }

/**
 * The features of the app, all in sight at the head of the menu, like the home screen of a phone: hold one to move it, or let it
 * go again to change the sizes. A wide tile also says what is going on.
 */
@Composable
internal fun DrawerBoard(entries: List<DrawerEntry>, modifier: Modifier = Modifier) = Column(modifier.fillMaxWidth().padding(horizontal = BoardSide)) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val source = LocalBoardFacts.current
    var facts by remember { mutableStateOf(emptyMap<String, String>()) }
    LaunchedEffect(source) { facts = withContext(Dispatchers.IO) { source() } }
    val keys = entries.map { it.key }
    var saved by remember { mutableStateOf(DrawerNavPrefs.order(context)) }
    var wide by remember { mutableStateOf(DrawerNavPrefs.wide(context) ?: DefaultWide) }
    var known by remember { mutableStateOf(DrawerNavPrefs.boardKnown(context)) }
    var sizing by remember { mutableStateOf(false) }
    val order = remember(saved, keys) { boardOrder(saved, keys) }
    fun place(o: List<String>) {
        saved = boardSaved(o)
        DrawerNavPrefs.setOrder(context, boardSaved(o))
    }
    fun resize(key: String) {
        wide = if (key in wide) wide - key else wide + key
        DrawerNavPrefs.setWide(context, wide)
        haptics.perform(Moment.Slot)
    }
    BackHandler(sizing) { sizing = false }

    BoardTiles(
        entries, order, wide, facts, sizing, ::place, ::resize,
        onHeld = { moved ->
            if (!known) { known = true; DrawerNavPrefs.setBoardKnown(context) }
            if (!moved) sizing = true
        },
    )
    AnimatedVisibility(sizing) {
        Row(
            Modifier.fillMaxWidth().padding(start = BoardGap, end = BoardGap, top = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(S.chat.boardSizing, Modifier.weight(1f), style = EzerType.Hint, color = EzerTheme.colors.ink2)
            EzerButton(S.chat.boardDone, { sizing = false }, Modifier.testTag("board-done"), kind = ButtonKind.Tonal, size = ButtonSize.Small)
        }
    }
    if (!known && !sizing) Text(
        S.chat.boardHint, Modifier.fillMaxWidth().padding(start = BoardGap, end = BoardGap, top = 6.dp).testTag("board-hint"),
        style = EzerType.Hint, color = EzerTheme.colors.ink3,
    )
}

@Composable
private fun BoardTiles(
    entries: List<DrawerEntry>, order: List<String>, wide: Set<String>, facts: Map<String, String>, sizing: Boolean,
    onPlace: (List<String>) -> Unit, onResize: (String) -> Unit, onHeld: (moved: Boolean) -> Unit,
) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val reduce = EzerTheme.reduceMotion
    val density = LocalDensity.current
    val haptics = rememberHaptics()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val columns = boardColumns(maxWidth.value, density.fontScale)
    val cellWidth = maxWidth / columns
    val cellHeight = with(density) {
        maxOf(TileLabel.lineHeight.toDp() + 52.dp, TileTitle.lineHeight.toDp() + TileFact.lineHeight.toDp() + 32.dp)
    }
    val cells = remember(order, wide, columns) { boardCells(order, wide, columns) }
    val byKey = entries.associateBy { it.key }
    var held by remember { mutableStateOf<String?>(null) }
    var pressed by remember { mutableStateOf<String?>(null) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    val cw = with(density) { cellWidth.toPx() }
    val ch = with(density) { cellHeight.toPx() }
    val nowOrder by rememberUpdatedState(order)
    val nowWide by rememberUpdatedState(wide)
    val nowCells by rememberUpdatedState(cells)
    val nowSizing by rememberUpdatedState(sizing)
    val nowEntries by rememberUpdatedState(byKey)
    val place by rememberUpdatedState(onPlace)
    val resize by rememberUpdatedState(onResize)
    val letGo by rememberUpdatedState(onHeld)
    val rows by animateDpAsState(cellHeight * ((cells.lastOrNull()?.row ?: -1) + 1), EzerMotion.standard(reduce), label = "board-height")

    Box(
        Modifier.fillMaxWidth().height(rows).testTag("drawer-nav").pointerInput(cw, ch, columns, rtl) {
            fun grid(at: Offset) = if (rtl) Offset(size.width - at.x, at.y) else at
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val at = grid(down.position)
                val key = boardHit(at.x, at.y, cw, ch, nowCells) ?: return@awaitEachGesture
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
                if (touch == TileTouch.Tap) if (nowSizing) resize(key) else nowEntries[key]?.onClick?.invoke()
                if (touch != TileTouch.Long) return@awaitEachGesture
                haptics.perform(Moment.Lift)
                finger = at
                held = key
                val way = BoardDrag(key)
                var moved = false
                try {
                    drag(down.id) { change ->
                        change.consume()
                        finger = grid(change.position).let { Offset(it.x.coerceIn(0f, size.width - 1f), it.y.coerceIn(0f, size.height - 1f)) }
                        if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                        way.at(finger.x, finger.y, cw, ch, nowOrder, nowWide, columns)?.let {
                            place(it)
                            haptics.perform(Moment.Slot)
                        }
                    }
                } finally {
                    held = null
                }
                haptics.perform(Moment.Drop)
                letGo(moved)
            }
        },
    ) {
        cells.forEachIndexed { i, cell ->
            val entry = byKey[cell.key] ?: return@forEachIndexed
            key(cell.key) {
                val lifted = held == cell.key
                val x by animateDpAsState(cellWidth * cell.column, EzerMotion.standard(reduce), label = "tile-x")
                val y by animateDpAsState(cellHeight * cell.row, EzerMotion.standard(reduce), label = "tile-y")
                val width by animateDpAsState(cellWidth * cell.span, EzerMotion.standard(reduce), label = "tile-width")
                val lift by animateFloatAsState(if (lifted) 1f else 0f, EzerMotion.quick(reduce), label = "tile-lift")
                Tile(
                    entry, facts[cell.key] ?: entry.about, cell.span > 1, cell.key in wide, pressed == cell.key, sizing, { lift },
                    Modifier.zIndex(if (lifted) 1f else 0f)
                        .offset {
                            if (lifted) IntOffset((finger.x - width.toPx() / 2).roundToInt(), (finger.y - ch * 0.6f).roundToInt())
                            else IntOffset(x.roundToPx(), y.roundToPx())
                        }
                        .width(width).height(cellHeight)
                        .tileActions(entry, facts[cell.key], order, i, cell.key in wide, onPlace, onResize),
                )
            }
        }
    }
}

private fun Modifier.tileActions(
    entry: DrawerEntry, fact: String?, order: List<String>, at: Int, wide: Boolean, place: (List<String>) -> Unit, resize: (String) -> Unit,
) = testTag(entry.tag).semantics(mergeDescendants = true) {
    role = Role.Button
    contentDescription = entry.label
    if (fact != null) stateDescription = fact
    onClick { entry.onClick(); true }
    fun move(name: String, to: Int) = CustomAccessibilityAction(name) { place(moveNav(order, entry.key, to)); true }
    customActions = buildList {
        if (at > 0) add(move(S.chat.drawerDockMoveEarlier, at - 1))
        if (at < order.size - 1) add(move(S.chat.drawerDockMoveLater, at + 1))
        add(CustomAccessibilityAction(if (wide) S.chat.boardSmaller else S.chat.boardWider) { resize(entry.key); true })
    }
}

@Composable
private fun Tile(
    entry: DrawerEntry, line: String, broad: Boolean, wide: Boolean, pressed: Boolean, sizing: Boolean, lift: () -> Float, modifier: Modifier,
) {
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val press by animateFloatAsState(if (pressed) 1f else 0f, EzerMotion.quick(reduce), label = "tile-press")
    val mark by animateFloatAsState(if (sizing) 1f else 0f, EzerMotion.standard(reduce), label = "tile-mark")
    Box(
        modifier.padding(BoardGap / 2).graphicsLayer {
            val s = 1f - 0.05f * press - 0.03f * mark + 0.06f * lift()
            scaleX = s; scaleY = s
        }.drawBehind {
            val round = CornerRadius(EzerRadius.Tile.toPx())
            drawRoundRect(c.bg, cornerRadius = round)
            drawRoundRect(c.fill, cornerRadius = round)
            // In the hand it is outlined: a shadow would not show in the dark.
            if (lift() > 0f) drawRoundRect(c.accent.copy(alpha = lift()), Offset.Zero, Size(size.width, size.height), round, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
        },
    ) {
        Crossfade(broad, animationSpec = EzerMotion.quick(reduce), label = "tile-size") { isBroad ->
            if (isBroad) Row(
                Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(entry.icon, null, Modifier.size(24.dp), tint = c.ink)
                Column(Modifier.weight(1f)) {
                    Text(entry.short, style = TileTitle, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(line, style = TileFact, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else Column(Modifier.fillMaxSize().padding(horizontal = 4.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                Icon(entry.icon, null, Modifier.size(24.dp), tint = c.ink)
                Text(
                    entry.short, Modifier.fillMaxWidth().padding(top = 6.dp), style = TileLabel, color = c.ink2,
                    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (mark > 0f) Icon(
            if (wide) EzerIcons.Back else EzerIcons.Forward, null,
            Modifier.align(Alignment.TopEnd).padding(4.dp).graphicsLayer { alpha = mark; scaleX = if (rtl) -mark else mark; scaleY = mark }
                .size(18.dp).background(c.accent, CircleShape).padding(4.dp),
            tint = c.onAccent,
        )
    }
}

private val BoardSide = 12.dp
private val BoardGap = 8.dp
private val TileLabel = EzerType.Micro
private val TileTitle = EzerType.Label.copy(fontWeight = FontWeight.Medium)
private val TileFact = EzerType.Micro
