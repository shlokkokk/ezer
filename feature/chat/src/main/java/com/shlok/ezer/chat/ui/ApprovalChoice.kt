package com.shlok.ezer.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.i18n.ApprovalCopy
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.strings.platform
import com.shlok.ezer.ui.components.ApprovalRows
import com.shlok.ezer.ui.components.EzerSheet
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.flow.update

/** How often Ezer asks in this chat. [own] is null while the chat follows [general], the setting for everything. */
data class ApprovalUi(val available: Boolean = false, val own: ApprovalMode? = null, val general: ApprovalMode = ApprovalMode.Balanced) {
    val now: ApprovalMode get() = own ?: general

    /** Balanced is what everybody has at first. It needs no label unless this chat chose it against the setting. */
    val labelled: Boolean get() = available && (now != ApprovalMode.Balanced || own != null)
}

internal fun ChatViewModel.refreshApproval() {
    val prefs = approvals ?: return
    val own = chatSettings(ui.value.conversationId)?.approval?.let { prefs.mode(it) }
    session._ui.update { it.copy(approval = ApprovalUi(true, own, prefs.mode())) }
}

fun ChatViewModel.chooseApproval(mode: ApprovalMode?) {
    val prefs = approvals ?: return
    if (mode == ApprovalMode.Autonomous) prefs.agree()
    updateSettings { old ->
        val before = if (mode != ApprovalMode.Preview) null else if (old.approval == ApprovalMode.Preview) old.beforePreview else old.approval
        old.copy(approval = mode, beforePreview = before)
    }
}

/** The chat goes back to how it asked before the preview, and the task is sent once more, for real. */
fun ChatViewModel.doPreviewedNow(check: Prerequisites.Check): Boolean {
    val before = chatSettings(ui.value.conversationId)?.beforePreview
    chooseApproval(before)
    return send(S.chat.previewDoItText, check).also { sent -> if (!sent) chooseApproval(ApprovalMode.Preview) }
}

@Composable
internal fun ApprovalChip(ui: ApprovalUi, onClick: () -> Unit, modifier: Modifier = Modifier) {
    if (!ui.labelled) return
    val c = EzerTheme.colors
    Row(
        modifier.heightIn(min = 32.dp).clip(CircleShape).background(c.neutralSoft)
            .clickable(onClickLabel = S.platform.approvalTitle, onClick = onClick)
            .padding(horizontal = 9.dp).testTag("approval-chip"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(EzerIcons.Shield, null, Modifier.size(13.dp), tint = c.ink2)
        Text(ApprovalCopy.name(ui.now), Modifier.widthIn(max = 120.dp), style = EzerType.Hint, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

internal fun approvalText(ui: ApprovalUi): String =
    if (ui.own == null) "${S.chat.modelChipFollow} · ${ApprovalCopy.name(ui.general)}" else ApprovalCopy.name(ui.own)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ApprovalSheet(ui: ApprovalUi, onPick: (ApprovalMode?) -> Unit, onDismiss: () -> Unit) {
    val c = EzerTheme.colors
    EzerSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 8.dp).testTag("approval-sheet")) {
            Text(S.chat.approvalSheetTitle, Modifier.padding(horizontal = EzerTheme.rowInset), style = EzerType.BodyStrong, color = c.ink)
            Text(S.chat.approvalSheetNote, Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 4.dp), style = EzerType.Caption, color = c.ink3)
            fun pick(mode: ApprovalMode?) { onPick(mode); onDismiss() }
            RadioRow(S.chat.modelChipFollow, ui.own == null, { pick(null) }, subtitle = ApprovalCopy.name(ui.general), first = true)
            ApprovalRows(ui.own, { pick(it) }, first = false, preview = true)
        }
    }
}
