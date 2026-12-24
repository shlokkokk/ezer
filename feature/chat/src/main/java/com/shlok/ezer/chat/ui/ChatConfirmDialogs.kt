package com.shlok.ezer.chat.ui

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.chat

@Composable
internal fun ChatConfirmDialogs(
    vm: ChatViewModel,
    ui: ChatUi,
    check: Prerequisites.Check,
    retryFailures: Pair<String, String>?,
    onDismissRetryFailures: () -> Unit,
    confirmEditSave: Boolean,
    onDismissConfirmEditSave: () -> Unit,
    confirmResendTurn: Int?,
    onDismissConfirmResendTurn: () -> Unit,
    pendingExample: String?,
    onDismissPendingExample: () -> Unit,
) {
    val context = LocalContext.current

    retryFailures?.takeIf { it.first == ui.conversationId }?.let { (_, details) ->
        EzerDialog(
            onDismissRequest = onDismissRetryFailures,
            title = { Text(S.chat.branchAttachmentsSkipped) },
            text = { Text(details) },
            confirmButton = { TextButton(onDismissRetryFailures) { Text(S.design.okGotIt) } },
        )
    }

    if (confirmEditSave) ui.editing?.let { editing ->
        EzerDialog(
            onDismissRequest = onDismissConfirmEditSave,
            title = { Text(S.chat.resendEditedTitle) },
            text = {
                Text(
                    if (editing.hasLaterTurns) S.chat.editResendWarningLater
                        else S.chat.editResendWarningReply,
                )
            },
            confirmButton = {
                TextButton({
                    onDismissConfirmEditSave()
                    vm.saveEditAndResend(check)
                }) { Text(S.chat.editSaveAndResend) }
            },
            dismissButton = {
                TextButton({
                    onDismissConfirmEditSave()
                    vm.saveEditOnly()
                }) { Text(S.chat.editSaveOnly) }
            },
        )
    }

    confirmResendTurn?.let { turnIndex ->
        val hasLater = turnIndex < ui.exchanges.lastIndex
        EzerDialog(
            onDismissRequest = onDismissConfirmResendTurn,
            title = { Text(S.chat.resendEditedTitle) },
            text = {
                Text(
                    if (hasLater) S.chat.editResendWarningLater
                        else S.chat.editResendWarningReply,
                )
            },
            confirmButton = {
                TextButton({
                    onDismissConfirmResendTurn()
                    vm.resendEditedTurn(turnIndex, check)
                }) { Text(S.chat.editedResend) }
            },
            dismissButton = {
                TextButton(onDismissConfirmResendTurn) { Text(S.design.cancel) }
            },
        )
    }

    pendingExample?.let { example ->
        EzerDialog(
            onDismissRequest = onDismissPendingExample,
            title = { Text(S.chat.exampleReplaceTitle) },
            text = { Text(S.chat.exampleReplaceBody) },
            confirmButton = {
                TextButton(
                    onClick = { vm.input(example); onDismissPendingExample() },
                    Modifier.testTag("confirm-replace-draft"),
                ) { Text(S.chat.exampleReplaceAction) }
            },
            dismissButton = { TextButton(onDismissPendingExample) { Text(S.design.cancel) } },
        )
    }

    if (ui.pendingSharedDraft != null) {
        EzerDialog(
            onDismissRequest = vm::cancelPendingSharedDraft,
            title = { Text(S.chat.exampleReplaceTitle) },
            text = { Text(S.chat.shareDraftReplaceBody) },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (!vm.confirmPendingSharedDraft()) {
                            context.showNotice(S.chat.shareDraftFailed)
                        }
                    },
                    Modifier.testTag("confirm-replace-shared-draft"),
                ) { Text(S.chat.exampleReplaceAction) }
            },
            dismissButton = {
                TextButton(
                    onClick = vm::cancelPendingSharedDraft,
                    Modifier.testTag("cancel-replace-shared-draft"),
                ) { Text(S.design.cancel) }
            },
        )
    }
}
