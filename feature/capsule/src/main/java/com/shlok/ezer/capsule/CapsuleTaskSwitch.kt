package com.shlok.ezer.capsule

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.strings.Strings
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

/** One task on the card that can be looked at. */
data class CardTask(val conversationId: String, val title: String, val kind: CapsuleKind, val open: Boolean)

/** The tasks to change between. None when the open one is the only one. */
internal fun cardTasks(runs: List<CardRun>, card: CardView?): List<CardTask> {
    if (card == null || card is CardView.Kept) return emptyList()
    val open = CapsuleCards.conversationOf(card)
    val tasks = runs.distinctBy { it.run.conversationId }
        .map { CardTask(it.run.conversationId, cardTitle(it.run.goal).ifBlank { Strings.assistant }, it.kind, it.run.conversationId == open) }
        // The order of the list follows what needs the user. Under the finger it must stay as it was.
        .sortedBy { it.conversationId }
    return if (tasks.any { !it.open }) tasks else emptyList()
}

internal fun CapsuleController.showTask(conversationId: String) {
    val from = card?.let(CapsuleCards::conversationOf)
    if (from == conversationId) return
    // Words that were meant for one task must not reach another.
    drafts[from] = inputUi.draft
    closeInput()
    inputUi = CardInputUi(draft = drafts.remove(conversationId).orEmpty())
    if (zoomed) zoom(false)
    pinned = null
    follow = conversationId
    refresh()
}

@Composable
internal fun TaskSwitch(tasks: List<CardTask>, onTask: (String) -> Unit) {
    if (tasks.isEmpty()) return
    val c = EzerTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp).horizontalScroll(rememberScrollState()).selectableGroup().testTag("capsule-tasks"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (task in tasks) key(task.conversationId) {
            val seen = remember { BringIntoViewRequester() }
            LaunchedEffect(task.open) { if (task.open) seen.bringIntoView() }
            val status = CapsuleCards.status(task.kind)
            val dot = when {
                task.kind.needsYou -> c.warnSolid
                task.kind == CapsuleKind.Done -> c.ok
                task.kind == CapsuleKind.Failed -> c.bad
                task.kind.active -> c.accent
                else -> c.ink3
            }
            Row(
                Modifier.bringIntoViewRequester(seen).clip(EzerShapes.Pill).background(if (task.open) c.accentSoft else c.fill)
                    .clickable(role = Role.Tab) { onTask(task.conversationId) }
                    .semantics(mergeDescendants = true) { selected = task.open; stateDescription = status }
                    .heightIn(min = 40.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Spacer(Modifier.size(7.dp).drawBehind { drawCircle(dot) })
                Text(
                    task.title, Modifier.widthIn(max = 130.dp), style = EzerType.Label, color = if (task.open) c.ink else c.ink2,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
