package com.shlok.ezer.chat.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.shlok.ezer.feature.chat.R
import com.shlok.ezer.data.R as DataR
import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.core.frontdesk.DeskNeed
import com.shlok.ezer.core.frontdesk.DeskTaskPhase
import com.shlok.ezer.core.frontdesk.DeskTaskView
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.takeover.Takeover
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

internal fun LazyListScope.directTurnHead(
    index: Int, ex: Exchange, conversationId: String?, title: String, vm: ChatViewModel, stage: Takeover.Stage,
    reduceMotion: Boolean, highlightKey: String?, openRun: (String) -> Unit,
) {
    if (ex.goal.isNotEmpty()) item("u$index") {
        JumpHighlight(highlightKey == "u$index", reduceMotion) {
            Column {
                val runId = ex.recordedRun
                val active = ex.status.isActive()
                val origin by produceState<String?>(null, runId, active) {
                    val id = runId ?: return@produceState
                    repeat(if (active) ORIGIN_READS else 1) { attempt ->
                        vm.runOrigin(id)?.let { value = it; return@produceState }
                        if (attempt < ORIGIN_READS - 1) kotlinx.coroutines.delay(ORIGIN_RETRY_MS)
                    }
                }
                UserBubble(ex.goal, conversationId, key = "u$index", edited = ex.edited, editHistory = ex.editHistory, turnIndex = index,
                    source = sourceLabel(origin)?.let { stringResource(it) })
            }
        }
    }
    ex.steers.filterNot { it.state == com.shlok.ezer.contracts.SteerState.Withdrawn }.forEach { n ->
        item("m$index-${n.id}") {
            JumpHighlight(highlightKey == "m$index-${n.id}", reduceMotion) { SteerSupplement(n.text) }
        }
    }
    if (directCardShown(ex)) item("s$index") {
        val detail = ex.recordedRun?.let { id -> { openRun(id) } }
        val phase = directPhase(ex.status)
        if (ex.status.isActive()) DirectTaskCard(ex, "s$index", conversationId, title, phase, vm, stage, reduceMotion, detail)
        else TaskDoneRow(title, phase, "s$index", detail)
    }
}

private const val ORIGIN_READS = 60
private const val ORIGIN_RETRY_MS = 1_000L

private const val NEED_TITLE_CHARS = 14

internal fun directCardShown(ex: Exchange): Boolean = ex.status.isActive() || ex.recordedRun != null

internal fun sourceLabel(origin: String?): Int? = when (origin) {
    RunOrigin.Mcp.name.lowercase() -> DataR.string.chat_source_mcp
    RunOrigin.Channel.name.lowercase() -> R.string.chat_source_channel
    RunOrigin.Trigger.name.lowercase() -> R.string.chat_source_trigger
    else -> null
}

internal fun directPhase(status: ExchangeStatus): DeskTaskPhase = when (status) {
    ExchangeStatus.Working -> DeskTaskPhase.Running
    is ExchangeStatus.Queued -> DeskTaskPhase.Queued
    is ExchangeStatus.Done -> DeskTaskPhase.Done
    is ExchangeStatus.Failed -> DeskTaskPhase.Failed
    is ExchangeStatus.Cancelled -> DeskTaskPhase.Cancelled
    ExchangeStatus.WaitingUnlock, is ExchangeStatus.NeedsInput, is ExchangeStatus.NeedsConfirmation,
    is ExchangeStatus.NeedsTakeover, is ExchangeStatus.Paused -> DeskTaskPhase.NeedsYou
}

@Composable
private fun DirectTaskCard(
    ex: Exchange, key: String, conversationId: String?, title: String, phase: DeskTaskPhase, vm: ChatViewModel,
    stage: Takeover.Stage, reduceMotion: Boolean, onDetail: (() -> Unit)?,
) {
    val steps = remember(ex.activities) { deskActionSteps(ex.activities, vm.toolLabels::label, vm.appLabel) }
    val status = ex.status
    val line = when {
        ex.seatHolder != null && ex.line.isNotBlank() -> ex.line
        status is ExchangeStatus.Queued -> deskPhaseStyle(phase).label
        status is ExchangeStatus.NeedsInput -> status.prompt.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
        status is ExchangeStatus.NeedsConfirmation -> status.title
        status is ExchangeStatus.NeedsTakeover -> status.message.ifBlank { null }
        status is ExchangeStatus.Paused -> status.why.ifBlank { null }
        status == ExchangeStatus.WaitingUnlock -> stringResource(R.string.chat_wait_unlock)
        else -> null
    } ?: if (phase == DeskTaskPhase.NeedsYou) deskPhaseStyle(phase).label else null
    TaskCard(
        key, "$conversationId/${ex.runId ?: key}", title, phase, line, ex.seatHolder?.let { to -> { vm.openConversation(to) } },
        ex.startedAt.takeIf { it > 0L && phase != DeskTaskPhase.Queued }, steps, reduceMotion,
        onStop = vm::cancel, onDetail = onDetail,
        need = if (phase == DeskTaskPhase.NeedsYou) ({ DirectNeed(status, title, conversationId, stage, vm) }) else null,
    )
}

@Composable
private fun DirectNeed(status: ExchangeStatus, fullTitle: String, conversationId: String?, stage: Takeover.Stage, vm: ChatViewModel) {
    val ops = NeedOps.of(vm)
    val title = if (fullTitle.length > NEED_TITLE_CHARS) fullTitle.take(NEED_TITLE_CHARS - 1).trimEnd() + "…" else fullTitle
    when (status) {
        is ExchangeStatus.NeedsInput -> {
            val view = DeskTaskView(
                conversationId.orEmpty(), title, DeskTaskPhase.NeedsYou, null, null,
                need = DeskNeed(status.prompt.trim().ifBlank { null }, status.options?.takeIf { it.isNotEmpty() }),
            )
            DeskNeedCard(view, "need-direct", onAnswer = vm::answer, onCancel = vm::cancel, vm = vm)
        }
        ExchangeStatus.WaitingUnlock -> NeedCard(stringResource(R.string.chat_wait_unlock), stringResource(R.string.chat_unlock_body))
        is ExchangeStatus.NeedsTakeover -> NeedStatusCard(status, stage, ops, stringResource(R.string.desk_need_takeover, title))
        is ExchangeStatus.NeedsConfirmation -> NeedStatusCard(status, stage, ops)
        is ExchangeStatus.Paused -> NeedStatusCard(status, stage, ops, stringResource(R.string.desk_need_handle, title))
        else -> Unit
    }
}

internal fun directTitle(exchanges: List<Exchange>, index: Int, conversationTitle: String?): String {
    val ex = exchanges[index]
    val first = exchanges.indexOfFirst { it.deskReply == null && it.goal.isNotBlank() }
    return (if (index == first) conversationTitle?.takeIf { it.isNotBlank() } else null) ?: ChatCopy.plainTitle(ex.goal)
}
