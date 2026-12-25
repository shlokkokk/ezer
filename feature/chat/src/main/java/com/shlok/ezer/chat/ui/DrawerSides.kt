package com.shlok.ezer.chat.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.platform.TouchFeedback.Moment
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.rememberHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The two sides of the menu: what was talked about, and what the app can do. */
internal enum class DrawerSide { Chats, Apps }

/** What goes on in one feature right now, worth a line above the chats. [key] is its tile. */
data class BoardNow(val key: String, val text: String)

/** [lines] say something new under the name of a tile, by its key. [now] is null most of the time. */
data class BoardFacts(val lines: Map<String, String> = emptyMap(), val now: BoardNow? = null)

/** The app fills it in. */
val LocalBoardFacts = staticCompositionLocalOf<suspend () -> BoardFacts> { { BoardFacts() } }

/** Read when the menu opens and once a minute while it stays open, as on a tablet. */
@Composable
internal fun rememberBoardFacts(open: Boolean): BoardFacts {
    val source = LocalBoardFacts.current
    return produceState(BoardFacts(), source, open) {
        while (open) {
            value = withContext(Dispatchers.IO) { source() }
            delay(FACTS_EVERY_MS)
        }
    }.value
}

/** The order of the features, kept on the phone. */
@Composable
internal fun rememberBoardOrder(keys: List<String>): BoardOrder {
    val context = LocalContext.current
    return remember(context) {
        BoardOrder(DrawerNavPrefs.order(context), DrawerNavPrefs.boardKnown(context)) {
            DrawerNavPrefs.setOrder(context, it)
            DrawerNavPrefs.setBoardKnown(context)
        }
    }.also { it.keys = keys }
}

internal class BoardOrder(saved: List<String>?, arranged: Boolean, private val keep: (List<String>) -> Unit) {
    private var saved by mutableStateOf(saved)
    var arranged by mutableStateOf(arranged)
        private set
    var keys: List<String> by mutableStateOf(emptyList())
    val order: List<String> get() = boardOrder(saved, keys, arranged)

    fun place(order: List<String>) {
        saved = boardSaved(order)
        arranged = true
        keep(boardSaved(order))
    }
}

/** A page opened from the Apps side leads back to it. Anything else opens the menu at the chats. */
internal object DrawerReturn {
    private var toApps = false

    fun leaving(side: DrawerSide) { toApps = side == DrawerSide.Apps }

    fun side(open: Boolean): DrawerSide = (if (open && toApps) DrawerSide.Apps else DrawerSide.Chats).also { toApps = false }
}

/** The names of both sides, with a line under the one that shows. It slides over to the other. */
@Composable
internal fun DrawerSides(side: DrawerSide, onSide: (DrawerSide) -> Unit, modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    val haptics = rememberHaptics()
    val at by animateFloatAsState(side.ordinal.toFloat(), EzerMotion.standard(EzerTheme.reduceMotion), label = "drawer-side")
    val places = remember { mutableStateListOf(Rect.Zero, Rect.Zero) }
    Row(
        modifier.selectableGroup().drawBehind {
            val x = places[0].left + (places[1].left - places[0].left) * at
            val width = places[0].width + (places[1].width - places[0].width) * at
            val inset = SideInset.toPx()
            val thick = 2.dp.toPx()
            drawRoundRect(c.ink, Offset(x + inset, size.height / 2 + SideText.lineHeight.toPx() / 2 + 3.dp.toPx()), Size((width - inset * 2).coerceAtLeast(0f), thick), CornerRadius(thick / 2))
        },
    ) {
        for (it in DrawerSide.entries) {
            val on = if (it == DrawerSide.Apps) at else 1f - at
            Text(
                if (it == DrawerSide.Chats) S.chat.drawerSideChats else S.chat.drawerSideApps,
                Modifier.onPlaced { p -> places[it.ordinal] = p.boundsInParent() }
                    .clip(NavShape).selectable(side == it, role = Role.Tab) {
                        if (side != it) haptics.perform(Moment.Slot)
                        onSide(it)
                    }
                    .heightIn(min = EzerSize.Touch).wrapContentHeight().padding(horizontal = SideInset)
                    .testTag(if (it == DrawerSide.Chats) "drawer-side-chats" else "drawer-side-apps"),
                style = SideText, color = lerp(c.ink3, c.ink, on), maxLines = 1, softWrap = false,
            )
        }
    }
}

/** The favourites above the chats: icons without boxes, the names where there is room. Holding one leads to where they are arranged. */
@Composable
internal fun DrawerFavourites(entries: List<DrawerEntry>, onArrange: () -> Unit, modifier: Modifier = Modifier) = BoxWithConstraints(
    modifier.drawerArrives().fillMaxWidth().padding(horizontal = DrawerRowOuter),
) {
    val c = EzerTheme.colors
    val haptics = rememberHaptics()
    val named = maxWidth.value / FAVOURITES >= 68f * LocalDensity.current.fontScale.coerceAtLeast(1f)
    Row(Modifier.fillMaxWidth().testTag("drawer-nav")) {
        for (entry in entries) Column(
            Modifier.weight(1f).clip(NavShape).combinedClickable(
                role = Role.Button, onLongClickLabel = S.chat.boardArrange,
                onLongClick = { haptics.perform(Moment.Lift); onArrange() }, onClick = entry.onClick,
            ).heightIn(min = EzerSize.Touch).padding(vertical = 8.dp, horizontal = 2.dp)
                .semantics(mergeDescendants = true) { contentDescription = entry.label }.testTag(entry.tag),
            Arrangement.spacedBy(5.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
        ) {
            Icon(entry.icon, null, Modifier.size(24.dp), tint = c.ink)
            if (named) Text(
                entry.short, Modifier.fillMaxWidth(), style = EzerType.Micro, color = c.ink2,
                textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** One line about what goes on, only while something does. It opens the feature it speaks of. */
@Composable
internal fun DrawerNow(now: BoardNow, entry: DrawerEntry, modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    Row(
        modifier.fillMaxWidth().padding(horizontal = DrawerRowOuter).clip(NavShape).clickable(role = Role.Button, onClick = entry.onClick)
            .heightIn(min = EzerSize.Touch).padding(horizontal = DrawerEdge - DrawerRowOuter).testTag("drawer-now"),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Icon(entry.icon, null, Modifier.size(16.dp), tint = c.accent)
        Text(now.text, Modifier.weight(1f), style = EzerType.Label, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private const val FACTS_EVERY_MS = 60_000L
private val SideInset = 8.dp
private val SideText = EzerType.Title
