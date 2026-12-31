package com.shlok.ezer.chat.ui

import com.shlok.ezer.core.engine.frontdesk.DeskTaskPhase
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.ui.MarkdownText
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.components.tapPaths
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.launch
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.data
import com.shlok.ezer.strings.design
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.strings.chat

internal fun LazyListScope.deskExchange(
    index: Int, ex: Exchange, conversationId: String?, reduceMotion: Boolean, highlightKey: String?,
    gapAbove: androidx.compose.ui.unit.Dp, vm: ChatViewModel,
    cards: List<com.shlok.ezer.core.engine.frontdesk.DeskTaskView> = emptyList(), onTaskDetail: (String) -> Unit = {},
    via: String? = null,
) {
    if (ex.goal.isNotEmpty()) item("u$index") {
        JumpHighlight(highlightKey == "u$index", reduceMotion) {
            UserBubble(ex.goal, conversationId, key = "u$index", edited = ex.edited, editHistory = ex.editHistory, turnIndex = index,
                source = via?.let { S.data.chatSourceVia(source = it) })
        }
    }
    item("r$index") {
        JumpHighlight(highlightKey == "r$index", reduceMotion) {
            DeskReply(ex, "r$index", conversationId, reduceMotion, gapAbove, again = index.takeIf { it == vm.ui.value.exchanges.lastIndex })
        }
    }
    deskTaskCards(cards, highlightKey, reduceMotion, vm, onTaskDetail)
    val owner = ex.deskRef ?: conversationId
    val photos = ex.deskPhotos
    val videos = ex.deskVideos
    if (photos.isNotEmpty()) item("p$index") {
        Box(Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset)) { GeneratedPhotos(photos, owner, 292.dp) }
    }
    if (videos.isNotEmpty()) item("vi$index") { GeneratedVideoCards(videos, vm, owner) }
    if (ex.miniapps.isNotEmpty()) item("ma$index") { LocalChatSlots.current.miniAppCards(ex.miniapps) }
    if (ex.files.isNotEmpty()) item("f$index") {
        JumpHighlight(highlightKey == "f$index", reduceMotion) { FileCards(ex.files) }
    }
}

@Composable
private fun DeskReply(ex: Exchange, key: String, conversationId: String?, reduceMotion: Boolean, gapAbove: androidx.compose.ui.unit.Dp, again: Int?) {
    if (!deskReplyShown(ex)) return
    val c = EzerTheme.colors
    val text = ex.deskReply.orEmpty()
    val working = ex.status == ExchangeStatus.Working
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(top = gapAbove, bottom = ReplyGap).testTag("desk-reply")) {
        ex.deskTool?.let { tool ->
            Text(
                tool, Modifier.padding(bottom = 4.dp).background(c.fill, EzerShapes.Chip).padding(horizontal = 8.dp, vertical = 1.dp),
                style = EzerType.Micro, color = c.ink3, maxLines = 1,
            )
        }
        when {
            text.isNotBlank() && working -> MarkdownText(text, AnswerText.copy(color = c.ink), Modifier.answerSurface(), streaming = true)
            text.isNotBlank() -> AnswerArea(key, text, Modifier.answerSurface()) { MarkdownText(text, AnswerText.copy(color = c.ink)) }
            working -> Thinking(reduceMotion)
        }
        if (!working && remember(text) { outputRefsParsed(text).hasAttachments }) Box(Modifier.padding(top = 6.dp)) {
            val owner = ex.deskRef ?: conversationId
            OutputRefs(text, owner) { item ->
                val id = owner ?: return@OutputRefs
                scope.launch { if (!AttachFiles.openSent(context, id, item.path)) context.showNotice(AttachCopy.GONE) }
            }
        }
        (ex.status as? ExchangeStatus.Failed)?.let { failed ->
            Text(tapPaths(replyFailedLine(failed.reason)), Modifier.padding(top = 2.dp), style = EzerType.Caption, color = c.ink2)
            val resend = LocalResendEditedTurn.current
            if (again != null && resend != null && ex.goal.isNotEmpty() && failed.reason != S.chat.notSaved) {
                EzerButton(S.design.retry, { resend(again) }, Modifier.padding(top = 10.dp).testTag("reply-again"), kind = ButtonKind.Tonal, size = ButtonSize.Small)
            }
        }
    }
}

/** Sending the message at [index] again would lose no answer and no task, so there is nothing to ask about. */
internal fun leavesNothing(exchanges: List<Exchange>, index: Int): Boolean = index >= 0 && index == exchanges.lastIndex &&
    exchanges[index].let { it.status is ExchangeStatus.Failed && it.deskReply.isNullOrBlank() && it.deskTasks.isEmpty() }

/** What went wrong and what helps. A message that was answered but not saved is not called unanswered. */
internal fun replyFailedLine(reason: String): String = when {
    reason.isBlank() -> S.chat.deskReplyFailed
    reason == S.chat.notSaved -> reason
    else -> S.chat.deskReplyFailedWhy(reason = reason)
}

@Composable
private fun Thinking(reduceMotion: Boolean) {
    val c = EzerTheme.colors
    Row(Modifier.answerSurface(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.padding(6.dp)) { StatusDot(DeskTaskPhase.Running, reduceMotion) }
        Text(S.chat.deskThinking, style = EzerType.Caption, color = c.ink3, maxLines = 1)
    }
}

internal val Exchange.deskPhotos: List<com.shlok.ezer.core.agent.GeneratedPhoto> get() = notInReply(photos, deskReply) { it.path }
internal val Exchange.deskVideos: List<com.shlok.ezer.core.agent.GeneratedVideo> get() = notInReply(videos, deskReply) { it.path }

private fun <T> notInReply(items: List<T>, reply: String?, path: (T) -> String): List<T> {
    if (items.isEmpty() || reply.isNullOrBlank()) return items
    val refs = com.shlok.ezer.ui.MarkdownModel.workspaceRefs(reply)
        .mapNotNull { com.shlok.ezer.core.engine.workspace.WorkspacePaths.normalize(it) }.toSet()
    if (refs.isEmpty()) return items
    return items.filterNot { (com.shlok.ezer.core.engine.workspace.WorkspacePaths.normalize(path(it)) ?: path(it)) in refs }
}
