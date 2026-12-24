package com.shlok.ezer.calls.ui

import com.shlok.ezer.ui.components.rememberLeave
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.calls.CallActionResult
import com.shlok.ezer.calls.CallHistory
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerTextField
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.calls

/** A local draft only: no contact lookup, messaging app launch or send action. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CallFollowUpDraft(
    recordId: String,
    draft: String?,
    onSave: (suspend (String) -> CallActionResult)?,
) {
    val context = LocalContext.current
    val title = S.calls.draftTitle
    val copied = S.calls.draftCopied
    val saveFailed = S.calls.draftSaveFailed
    var editing by rememberSaveable(recordId) { mutableStateOf(false) }
    var text by rememberSaveable(recordId) { mutableStateOf(draft.orEmpty()) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val c = EzerTheme.colors
    val leave = rememberLeave(editing && !saving && text != draft.orEmpty()) { editing = false }

    if (draft != null) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(c.fill)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = c.ink2)
            SelectionContainer {
                Text(draft, style = MaterialTheme.typography.bodyMedium, color = c.ink, modifier = Modifier.testTag("call-draft-text"))
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                EzerButton(
                    text = S.calls.draftCopy,
                    onClick = {
                        context.getSystemService(ClipboardManager::class.java)?.let { clipboard ->
                            clipboard.setPrimaryClip(ClipData.newPlainText(title, draft))
                            context.showNotice(copied)
                        }
                    },
                    kind = ButtonKind.Tonal,
                    size = ButtonSize.Small,
                    modifier = Modifier.testTag("call-draft-copy"),
                )
                if (onSave != null) {
                    EzerButton(
                        text = S.calls.draftEdit,
                        onClick = { text = draft; error = false; editing = true },
                        kind = ButtonKind.Text,
                        size = ButtonSize.Small,
                        modifier = Modifier.testTag("call-draft-edit"),
                    )
                }
            }
        }
    } else if (onSave != null) {
        EzerButton(
            text = S.calls.draftCreate,
            onClick = { text = ""; error = false; editing = true },
            kind = ButtonKind.Tonal,
            size = ButtonSize.Small,
            modifier = Modifier.fillMaxWidth().testTag("call-draft-create"),
        )
    }

    if (editing && onSave != null) EzerDialog(
        onDismissRequest = { if (!saving) leave() },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                EzerTextField(
                    value = text,
                    onValueChange = { if (it.length <= CallHistory.MAX_DRAFT_LENGTH) { text = it; error = false } },
                    enabled = !saving,
                    minLines = 3,
                    maxLines = 8,
                    label = { Text(title) },
                    placeholder = { Text(S.calls.draftPlaceholder) },
                    supportingText = { Text("${text.length}/${CallHistory.MAX_DRAFT_LENGTH}") },
                    modifier = Modifier.fillMaxWidth().testTag("call-draft-input"),
                )
                if (error) Text(saveFailed, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving && text.isNotBlank(),
                modifier = Modifier.testTag("call-draft-save"),
                onClick = {
                    saving = true
                    scope.launch {
                        try {
                            val result = onSave(text.trim())
                            error = !result.ok
                            if (result.ok) editing = false
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            error = true
                        } finally {
                            saving = false
                        }
                    }
                },
            ) { Text(S.calls.save) }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = leave) {
                Text(S.calls.cancel)
            }
        },
    )
}
