package com.shlok.ezer.chat.ui

import android.widget.Toast
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.shlok.ezer.feature.chat.R
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.ui.components.EzerDialog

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
            title = { Text(stringResource(R.string.chat_branch_attachments_skipped)) },
            text = { Text(details) },
            confirmButton = { TextButton(onDismissRetryFailures) { Text(stringResource(DesignR.string.ok_got_it)) } },
        )
    }

    if (confirmEditSave) ui.editing?.let { editing ->
        EzerDialog(
            onDismissRequest = onDismissConfirmEditSave,
            title = { Text(stringResource(R.string.chat_edit_save_title)) },
            text = {
                Text(
                    stringResource(
                        if (editing.hasLaterTurns) R.string.chat_edit_resend_warning_later
                        else R.string.chat_edit_resend_warning_reply,
                    ),
                )
            },
            confirmButton = {
                TextButton({
                    onDismissConfirmEditSave()
                    vm.saveEditAndResend(check)
                }) { Text(stringResource(R.string.chat_edit_save_and_resend)) }
            },
            dismissButton = {
                TextButton({
                    onDismissConfirmEditSave()
                    vm.saveEditOnly()
                }) { Text(stringResource(R.string.chat_edit_save_only)) }
            },
        )
    }

    confirmResendTurn?.let { turnIndex ->
        val hasLater = turnIndex < ui.exchanges.lastIndex
        EzerDialog(
            onDismissRequest = onDismissConfirmResendTurn,
            title = { Text(stringResource(R.string.chat_resend_edited_title)) },
            text = {
                Text(
                    stringResource(
                        if (hasLater) R.string.chat_edit_resend_warning_later
                        else R.string.chat_edit_resend_warning_reply,
                    ),
                )
            },
            confirmButton = {
                TextButton({
                    onDismissConfirmResendTurn()
                    vm.resendEditedTurn(turnIndex, check)
                }) { Text(stringResource(R.string.chat_edited_resend)) }
            },
            dismissButton = {
                TextButton(onDismissConfirmResendTurn) { Text(stringResource(DesignR.string.cancel)) }
            },
        )
    }

    pendingExample?.let { example ->
        EzerDialog(
            onDismissRequest = onDismissPendingExample,
            title = { Text(stringResource(R.string.chat_example_replace_title)) },
            text = { Text(stringResource(R.string.chat_example_replace_body)) },
            confirmButton = {
                TextButton(
                    onClick = { vm.input(example); onDismissPendingExample() },
                    Modifier.testTag("confirm-replace-draft"),
                ) { Text(stringResource(R.string.chat_example_replace_action)) }
            },
            dismissButton = { TextButton(onDismissPendingExample) { Text(stringResource(DesignR.string.cancel)) } },
        )
    }

    if (ui.pendingSharedDraft != null) {
        EzerDialog(
            onDismissRequest = vm::cancelPendingSharedDraft,
            title = { Text(stringResource(R.string.chat_example_replace_title)) },
            text = { Text(stringResource(R.string.share_draft_replace_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (!vm.confirmPendingSharedDraft()) {
                            Toast.makeText(context, R.string.share_draft_failed, Toast.LENGTH_SHORT).show()
                        }
                    },
                    Modifier.testTag("confirm-replace-shared-draft"),
                ) { Text(stringResource(R.string.chat_example_replace_action)) }
            },
            dismissButton = {
                TextButton(
                    onClick = vm::cancelPendingSharedDraft,
                    Modifier.testTag("cancel-replace-shared-draft"),
                ) { Text(stringResource(DesignR.string.cancel)) }
            },
        )
    }
}
