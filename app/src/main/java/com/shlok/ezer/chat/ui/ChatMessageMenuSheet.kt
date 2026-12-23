package com.shlok.ezer.chat.ui

import android.content.Context
import android.content.res.Resources
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import com.shlok.ezer.R
import com.shlok.ezer.chat.ChatTarget
import com.shlok.ezer.chat.ConversationCall
import com.shlok.ezer.chat.RetryAttachmentStatus
import com.shlok.ezer.contracts.QueuedFollowUp
import com.shlok.ezer.core.agent.QuoteMessage
import com.shlok.ezer.export.ExportConversationDialog
import com.shlok.ezer.ui.components.ActionSheet
import com.shlok.ezer.ui.components.SheetAction
import com.shlok.ezer.voice.HoldToTalk
import com.shlok.ezer.voicecall.ui.CallRecordsSheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun ChatOverlaySheets(
    ui: ChatUi,
    callLog: List<ConversationCall>,
    vm: ChatViewModel,
    showUsage: Boolean,
    onDismissUsage: () -> Unit,
    openUsage: () -> Unit,
    showExport: Boolean,
    onDismissExport: () -> Unit,
    showRecords: Boolean,
    onDismissRecords: () -> Unit,
    showTasks: Boolean,
    onDismissTasks: () -> Unit,
    openDeskTask: (String) -> Unit,
) {
    if (showUsage) {
        ConversationUsageSheet(
            ui.conversationId,
            onDismiss = onDismissUsage,
            onOpenUsage = openUsage,
            mainOverride = ui.mainModel.override,
        )
    }
    if (showExport) {
        ui.conversationId?.let { id ->
            ExportConversationDialog(id, ChatCopy.title(ui.exchanges), onDismiss = onDismissExport)
        }
    }
    if (showRecords) {
        CallRecordsSheet(
            callLog,
            current = callLog.lastOrNull { it.endMs == null }?.id.orEmpty(),
            onPick = { call ->
                onDismissRecords()
                ui.conversationId?.let { vm.openConversationAt(it, ChatTarget.Call(call)) }
            },
            onDismiss = onDismissRecords,
        )
    }
    if (showTasks) {
        val items = remember(ui.exchanges, ui.deskTasks) { deskTaskItems(ui.exchanges, ui.deskTasks) }
        val titles by produceState(emptyMap<String, String>(), items) {
            value = vm.deskTaskTitles(items.map { it.taskId })
        }
        DeskTasksSheet(
            items,
            titles,
            onPick = { onDismissTasks(); openDeskTask(it.taskId) },
            onDismiss = onDismissTasks,
        )
    }
}

@androidx.compose.runtime.Composable
internal fun ChatQueueActionSheet(
    item: QueuedFollowUp,
    vm: ChatViewModel,
    context: Context,
    resources: Resources,
    onEditRequest: () -> Unit,
    onDismiss: () -> Unit,
) {
    ActionSheet(
        ChatCopy.plainTitle(item.text),
        buildList {
            if (editableSteer(item.text)) add(
                SheetAction(androidx.compose.ui.res.stringResource(R.string.follow_up_edit)) {
                    vm.editQueued(item.id)?.let { onEditRequest() }
                },
            )
            add(
                SheetAction(androidx.compose.ui.res.stringResource(R.string.follow_up_cancel), destructive = true) {
                    if (!vm.cancelQueued(item.id)) {
                        Toast.makeText(context, resources.getString(R.string.follow_up_already_started), Toast.LENGTH_SHORT).show()
                    }
                },
            )
        },
        onDismiss = onDismiss,
    )
}

@androidx.compose.runtime.Composable
internal fun ChatMessageMenuOverlay(
    menu: MessageTarget,
    ui: ChatUi,
    input: String,
    vm: ChatViewModel,
    context: Context,
    resources: Resources,
    scope: CoroutineScope,
    progress: () -> Float,
    hasRecommendations: Boolean,
    closeMenu: (() -> Unit) -> Unit,
    onSaveTaskPrompt: (String) -> Unit,
    onSelect: (String) -> Unit,
    onEditRequest: () -> Unit,
    onRetryFailures: (Pair<String, String>) -> Unit,
) {
    val pending = withdrawableSteer(ui.exchanges, menu.key)
    val canEdit = input.isBlank() && ui.quote == null && ui.attachments.isEmpty() && !ui.importing
    val branchTurn = vm.branchTurn(menu.key)
    val retryTurn = vm.retryTurn(menu.key)
    val editableUser = vm.editableTurn(menu.key)
    MessageMenu(
        menu,
        progress = progress,
        onSaveTask = if (hasRecommendations && menu.from == QuoteMessage.From.You && menu.text.isNotBlank()) ({
            closeMenu { onSaveTaskPrompt(menu.text) }
        }) else null,
        onCopy = { closeMenu { copyMessage(context, menu.text) } },
        onQuote = { closeMenu { vm.quote(menu.from, menu.text) } },
        onSelect = {
            closeMenu {
                onSelect(menu.key)
                Toast.makeText(context, resources.getString(R.string.chat_select_hint), Toast.LENGTH_SHORT).show()
            }
        },
        onDismiss = { closeMenu {} },
        onBranch = branchTurn?.let { turn ->
            {
                closeMenu {
                    scope.launch {
                        val id = vm.branchFrom(turn)
                        val copy = vm.branchCopy.value
                        val message = when {
                            id == null -> R.string.chat_branch_failed
                            copy?.truncated == true -> R.string.chat_branch_attachments_skipped
                            else -> R.string.chat_branch_done
                        }
                        Toast.makeText(context, resources.getString(message), Toast.LENGTH_SHORT).show()
                        vm.clearBranchCopy()
                    }
                }
            }
        },
        onBranchRetry = retryTurn?.let { turn ->
            {
                closeMenu {
                    scope.launch {
                        val result = vm.branchBefore(turn)
                        val message = when {
                            result == null -> R.string.chat_branch_failed
                            result.needsReattach -> R.string.chat_branch_attachments_readd
                            vm.branchCopy.value?.truncated == true -> R.string.chat_branch_attachments_skipped
                            else -> R.string.chat_branch_done
                        }
                        if (result != null && result.failures.isNotEmpty() && vm.ui.value.conversationId == result.conversationId) {
                            val details = result.failures.joinToString("\n") { failure ->
                                val reason = when (failure.status) {
                                    RetryAttachmentStatus.MISSING -> R.string.chat_retry_missing
                                    RetryAttachmentStatus.OVER_LIMIT -> R.string.chat_retry_limit
                                    else -> R.string.chat_retry_failed
                                }
                                resources.getString(reason, failure.path.substringAfterLast('/'))
                            }
                            val screenHint = if (result.screenNeedsReattach) "\n" + resources.getString(R.string.chat_branch_attachments_readd) else ""
                            onRetryFailures(result.conversationId to (details + screenHint))
                        } else if (result == null || vm.ui.value.conversationId == result.conversationId) {
                            Toast.makeText(context, resources.getString(message), Toast.LENGTH_SHORT).show()
                        }
                        vm.clearBranchCopy()
                    }
                }
            }
        },
        onEdit = when {
            pending != null && canEdit && editableSteer(pending.text) -> ({
                closeMenu {
                    vm.editSteer(pending.id)?.let { onEditRequest() }
                }
            })
            pending == null && editableUser != null -> ({
                closeMenu {
                    if (vm.startEditMessage(editableUser)) onEditRequest()
                }
            })
            else -> null
        },
        onWithdraw = pending?.let { n -> ({ closeMenu { vm.withdrawSteer(n.id) } }) },
    )
}

internal fun ChatViewModel.submitComposer(
    check: com.shlok.ezer.settings.Prerequisites.Check,
    spoken: String? = null,
    confirmEdit: () -> Unit,
) {
    if (spoken != null) input(HoldToTalk.join(ui.value.input, spoken))
    val current = ui.value
    val editing = current.editing
    when {
        editing == null -> send(current.input, check)
        sending.editBlocked() -> return
        !hasPendingEditChanges() -> saveEditOnly()
        editing.hasReply || editing.hasLaterTurns -> confirmEdit()
        else -> saveEditAndResend(check)
    }
}

internal fun androidx.compose.foundation.lazy.LazyListState.nearTail(thresholdPx: Int): Boolean {
    val layout = layoutInfo
    val end = layout.totalItemsCount - 1
    val tail = layout.visibleItemsInfo.firstOrNull { it.index == end } ?: return false
    return tail.offset + tail.size - layout.viewportEndOffset <= thresholdPx
}

internal data class CardFlash(val conversationId: String?, val key: String, val at: Long)
