package com.shlok.ezer.chat.ui

import android.content.Context
import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.shlok.ezer.chat.ChatTarget
import com.shlok.ezer.chat.ConversationCall
import com.shlok.ezer.chat.RetryAttachmentStatus
import com.shlok.ezer.contracts.QueuedFollowUp
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.ui.components.ActionSheet
import com.shlok.ezer.ui.components.Question
import com.shlok.ezer.ui.components.SheetAction
import com.shlok.ezer.ui.components.named
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.voice.HoldToTalk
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
            LocalChatSlots.current.exportDialog(id, ChatCopy.title(ui.exchanges), onDismissExport)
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
                SheetAction(S.chat.followUpEdit) {
                    vm.editQueued(item.id)?.let { onEditRequest() }
                },
            )
            add(
                SheetAction(S.chat.followUpCancel, destructive = true,
                    question = Question(S.chat.followUpCancelTitle, S.chat.followUpCancelBody(message = ChatCopy.plainTitle(item.text).named(80)), S.chat.followUpCancelYes)) {
                    if (!vm.cancelQueued(item.id)) {
                        context.showNotice(S.chat.followUpAlreadyStarted)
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
    val canSpeak by vm.canSpeak.collectAsStateWithLifecycle()
    val reading by vm.reading.collectAsStateWithLifecycle()
    // The note is typed right away, so the keyboard comes with the quote.
    fun quote(text: String) = closeMenu {
        vm.quote(menu.from, text)
        onEditRequest()
    }
    var choosing by rememberSaveable(menu.key) { mutableStateOf(false) }
    var chosen by remember(menu.key) { mutableStateOf(false) }
    if (choosing) {
        if (!chosen) QuotePartSheet(menu.text, onQuote = { chosen = true; quote(it) }, onDismiss = { chosen = true; closeMenu {} })
        return
    }
    MessageMenu(
        menu,
        progress = progress,
        onSaveTask = if (hasRecommendations && menu.from == QuoteMessage.From.You && menu.text.isNotBlank()) ({
            closeMenu { onSaveTaskPrompt(menu.text) }
        }) else null,
        onCopy = { closeMenu { copyMessage(context, menu.text) } },
        reading = reading?.key == menu.key,
        onReadAloud = if (canSpeak && menu.from == QuoteMessage.From.Ezer) ({
            val stop = reading?.key == menu.key
            closeMenu {
                if (stop) vm.stopSpeaking() else vm.readAloud(menu.key, menu.source) { context.showNotice(S.chat.readAloudFailed, long = true) }
            }
        }) else null,
        onQuote = { quote(menu.text) },
        onQuotePart = if (QuotePart.offered(menu.text)) ({ choosing = true }) else null,
        onSelect = {
            closeMenu {
                onSelect(menu.key)
                context.showNotice(S.chat.selectHint)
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
                            id == null -> S.chat.branchFailed
                            copy?.truncated == true -> S.chat.branchAttachmentsSkipped
                            else -> S.chat.branchDone
                        }
                        context.showNotice(message)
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
                            result == null -> S.chat.branchFailed
                            result.needsReattach -> S.chat.branchAttachmentsReadd
                            vm.branchCopy.value?.truncated == true -> S.chat.branchAttachmentsSkipped
                            else -> S.chat.branchDone
                        }
                        if (result != null && result.failures.isNotEmpty() && vm.ui.value.conversationId == result.conversationId) {
                            val details = result.failures.joinToString("\n") { failure ->
                                val name = failure.path.substringAfterLast('/')
                                when (failure.status) {
                                    RetryAttachmentStatus.MISSING -> S.chat.retryMissing(file = name)
                                    RetryAttachmentStatus.OVER_LIMIT -> S.chat.retryLimit(file = name)
                                    else -> S.chat.retryFailed(file = name)
                                }
                            }
                            val screenHint = if (result.screenNeedsReattach) "\n" + S.chat.branchAttachmentsReadd else ""
                            onRetryFailures(result.conversationId to (details + screenHint))
                        } else if (result == null || vm.ui.value.conversationId == result.conversationId) {
                            context.showNotice(message)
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

internal data class CardFlash(val conversationId: String?, val key: String, val at: Long)
