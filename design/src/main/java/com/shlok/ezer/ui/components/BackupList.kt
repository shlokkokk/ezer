package com.shlok.ezer.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.delay

/** One backup model. [key] tells it apart from the others in its list; [missing] when its account or model is gone. */
data class BackupItem(val key: String, val name: String, val detail: String = "", val missing: Boolean = false)

/** The scrolling part of a page, for what is dragged inside it. */
class PageScroll(val state: ScrollState) {
    var viewport by mutableStateOf(Rect.Zero)
}

val LocalPageScroll = staticCompositionLocalOf<PageScroll?> { null }

/** The one step that turns [before] into [after], as "take out at first, put in at second". Null when nothing moved. */
fun moveBetween(before: List<String>, after: List<String>): Pair<Int, Int>? {
    if (before == after || before.size != after.size) return null
    for (from in before.indices) {
        val to = after.indexOf(before[from])
        if (to >= 0 && to != from && before.toMutableList().apply { add(to, removeAt(from)) } == after) return from to to
    }
    return null
}

/**
 * "If this fails": the models that take over, in order. Tap one to change it, drag it to another place, or take it out.
 * A removed one can be brought back for a moment; it is taken out for good after that, or when the page closes.
 * [onRemove] and [onMove] get positions in [items] as they are at that time.
 */
@Composable
fun BackupList(
    items: List<BackupItem>,
    max: Int,
    tag: String,
    onPick: (slot: Int) -> Unit,
    onRemove: (slot: Int) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    note: String? = null,
) {
    val c = EzerTheme.colors
    val page = LocalPageScroll.current
    val latest by rememberUpdatedState(items)
    val remove by rememberUpdatedState(onRemove)
    var leaving by remember { mutableStateOf<String?>(null) }
    fun settle() {
        val slot = latest.indexOfFirst { it.key == leaving }
        leaving = null
        if (slot >= 0) remove(slot)
    }
    LaunchedEffect(leaving) { if (leaving != null) { delay(UNDO_MS); settle() } }
    DisposableEffect(Unit) { onDispose { settle() } }

    val reorder = rememberReorderableRowsState(
        ids = items.map { it.key }, scroll = page?.state ?: rememberScrollState(), onStart = {},
        onSave = { order -> moveBetween(latest.map { it.key }, order)?.let { (from, to) -> onMove(from, to) }; true },
    )
    SideEffect { page?.let { reorder.viewport = it.viewport } }

    val still = EzerTheme.reduceMotion
    GroupLabel(S.design.backupsTitle)
    GroupCard(note = if (items.isEmpty()) S.design.backupsEmpty else note ?: S.design.backupsNote) {
        items.forEachIndexed { slot, item ->
            key(item.key) {
                ReorderableRow(reorder, item.key, slot, "$tag-drag-$slot") { first, dragHandle ->
                    Column {
                        if (!first) Hairline()
                        AnimatedContent(
                            leaving == item.key, label = "backup",
                            transitionSpec = {
                                ContentTransform(fadeIn(EzerMotion.quick(still)), fadeOut(EzerMotion.quick(still)))
                            },
                        ) { removed ->
                            if (removed) RemovedRow(item.name, "$tag-undo") { leaving = null }
                            else Row(
                                Modifier.fillMaxWidth()
                                    .clickable(role = Role.Button) { if (!reorder.busy) onPick(slot) }
                                    .testTag("$tag-$slot").padding(start = EzerTheme.rowInset, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(24.dp).background(c.fill, CircleShape), contentAlignment = Alignment.Center) {
                                    Text("${slot + 1}", style = EzerType.Caption, color = c.ink2)
                                }
                                Column(Modifier.weight(1f).padding(start = 18.dp, top = 11.dp, bottom = 11.dp)) {
                                    Text(item.name, style = EzerType.Body, color = if (item.missing) c.ink3 else c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    val under = if (item.missing) S.design.backupsMissing else item.detail
                                    if (under.isNotEmpty()) Text(
                                        under, Modifier.padding(top = 2.dp), style = EzerType.Caption,
                                        color = if (item.missing) c.warn else c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                IconButton({ if (!reorder.busy) { settle(); leaving = item.key } }, Modifier.testTag("$tag-$slot-remove")) {
                                    Icon(EzerIcons.Close, S.design.backupsRemove(model = item.name), Modifier.size(EzerSize.Icon), tint = c.ink3)
                                }
                                if (items.size > 1) dragHandle()
                            }
                        }
                    }
                }
            }
        }
        if (items.size < max) ListRow(
            EzerIcons.Plus, S.design.backupsAdd, first = items.isEmpty(), titleColor = c.ink, tone = TileTone.Accent,
            onClick = { settle(); onPick(items.size) }, modifier = Modifier.testTag("$tag-add"),
        )
    }
}

@Composable
private fun RemovedRow(name: String, tag: String, onUndo: () -> Unit) {
    val c = EzerTheme.colors
    Row(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).padding(start = EzerTheme.rowInset)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(S.design.backupsRemoved(model = name), Modifier.weight(1f).padding(vertical = 11.dp), style = EzerType.Body, color = c.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Box(
            Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).clickable(role = Role.Button, onClick = onUndo).testTag(tag)
                .padding(horizontal = EzerTheme.rowInset),
            contentAlignment = Alignment.Center,
        ) { Text(S.design.undo, style = EzerType.Label, color = c.accent) }
    }
}

private const val UNDO_MS = 4_000L
