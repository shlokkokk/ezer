package com.shlok.ezer.chat.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.general.text.FoldedText
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.strings.design
import com.shlok.ezer.ui.components.FoundText
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

enum class ElsewhereKind { File, Schedule, Skill, MiniApp, Memory, Setting }

/** Something outside the chats that can be found. [more] is searched too and shown below the [title]. */
class Elsewhere(val kind: ElsewhereKind, val id: String, val title: String, val more: String = "", val open: () -> Unit)

/** Everything outside the chats, read when a search begins. The app fills it in. */
val LocalElsewhere = staticCompositionLocalOf<suspend () -> List<Elsewhere>> { { emptyList() } }

/** The best first: the title begins with it, then a word of the title, then the title at all, then the rest. */
internal fun findElsewhere(all: List<Elsewhere>, terms: List<String>): List<Elsewhere> {
    val words = terms.map(FoldedText::fold).filter(String::isNotEmpty)
    if (words.isEmpty()) return emptyList()
    return all.mapNotNull { e ->
        val title = FoldedText.fold(e.title)
        val more = FoldedText.fold(e.more)
        var rank = 0
        for (w in words) {
            val at = title.indexOf(w)
            rank += when {
                at == 0 -> 0
                at > 0 && !title[at - 1].isLetterOrDigit() -> 1
                at > 0 -> 2
                w in more -> 4
                else -> return@mapNotNull null
            }
        }
        e to rank
    }.sortedWith(compareBy<Pair<Elsewhere, Int>> { it.second }.thenBy { it.first.kind }.thenBy { it.first.title.length }).map { it.first }
}

/** Null until the first answer is there. */
@Composable
internal fun rememberElsewhere(active: Boolean, terms: List<String>): List<Elsewhere>? {
    val source = LocalElsewhere.current
    var all by remember { mutableStateOf<List<Elsewhere>?>(null) }
    var found by remember { mutableStateOf<List<Elsewhere>?>(null) }
    LaunchedEffect(active, source) { all = if (active) withContext(Dispatchers.IO) { source() } else null }
    LaunchedEffect(all, terms) {
        val from = all
        if (from == null) { found = null; return@LaunchedEffect }
        if (found != null) delay(120)
        found = withContext(Dispatchers.Default) { findElsewhere(from, terms) }
    }
    return found
}

/** Above the chats, but only a few: the chats must not move out of sight. */
internal fun LazyListScope.elsewhere(found: List<Elsewhere>, terms: List<String>, all: Boolean, onAll: () -> Unit, onOpen: (Elsewhere) -> Unit) {
    if (found.isEmpty()) return
    item("h-elsewhere") { SectionLabel(S.chat.drawerElsewhere) }
    items(if (all) found.take(MOST) else found.take(FEW), key = { "e-${it.kind}-${it.id}" }) { ElsewhereRow(it, terms) { onOpen(it) } }
    if (!all && found.size > FEW) item("elsewhere-more") {
        Text(
            S.chat.drawerElsewhereMore(count = minOf(found.size, MOST) - FEW),
            Modifier.padding(horizontal = DrawerRowOuter).fillMaxWidth().clip(NavShape).clickable(role = Role.Button, onClick = onAll)
                .heightIn(min = 44.dp).padding(horizontal = DrawerRowInner, vertical = 12.dp).testTag("elsewhere-more"),
            style = EzerType.Hint, color = EzerTheme.colors.accent,
        )
    }
}

@Composable
private fun ElsewhereRow(e: Elsewhere, terms: List<String>, onOpen: () -> Unit) {
    val c = EzerTheme.colors
    Row(
        Modifier.padding(horizontal = DrawerRowOuter).fillMaxWidth().clip(NavShape).clickable(role = Role.Button, onClick = onOpen)
            .heightIn(min = 52.dp).padding(horizontal = DrawerRowInner, vertical = 8.dp).testTag("elsewhere-${e.kind}"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(DrawerIconGap),
    ) {
        Icon(e.kind.icon, null, Modifier.size(18.dp), tint = c.ink2)
        Column(Modifier.weight(1f)) {
            val inTitle = remember(e.title, terms) { matchRanges(e.title, terms) }
            FoundText(e.title, inTitle, style = ConversationTitle, color = if (inTitle.isEmpty()) c.ink else c.ink2, maxLines = 1)
            val place = listOf(e.kind.label, e.more.replace('\n', ' ').trim()).filter(String::isNotEmpty).distinct().joinToString(" · ")
            FoundText(place, remember(place, terms) { matchRanges(place, terms) }, style = EzerType.Hint, color = c.ink3, maxLines = 1)
        }
    }
}

private val ElsewhereKind.icon: ImageVector get() = when (this) {
    ElsewhereKind.File -> EzerIcons.Doc
    ElsewhereKind.Schedule -> EzerIcons.Clock
    ElsewhereKind.Skill -> EzerIcons.Hand
    ElsewhereKind.MiniApp -> EzerIcons.Cube
    ElsewhereKind.Memory -> EzerIcons.Person
    ElsewhereKind.Setting -> EzerIcons.Gear
}

private val ElsewhereKind.label: String get() = when (this) {
    ElsewhereKind.File -> S.chat.elsewhereFile
    ElsewhereKind.Schedule -> S.chat.elsewhereSchedule
    ElsewhereKind.Skill -> S.chat.elsewhereSkill
    ElsewhereKind.MiniApp -> S.chat.elsewhereMiniApp
    ElsewhereKind.Memory -> S.chat.elsewhereMemory
    ElsewhereKind.Setting -> S.design.settingsTitle
}

private const val FEW = 3
private const val MOST = 40
