package com.shlok.ezer.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.record.RunRecordStore
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Under the last task, while the chat still previews. An older preview may no longer fit what is on the phone. */
internal fun LazyListScope.previewRow(ui: ChatUiState, vm: ChatViewModel, check: Prerequisites.Check) {
    val run = previewedRun(ui.approval, ui.exchanges.lastOrNull()) ?: return
    item("preview") { if (rememberPreviewed(run)) PreviewDone { vm.doPreviewedNow(check) } }
}

internal fun previewedRun(approval: ApprovalUi, last: Exchange?): String? =
    last?.takeIf { approval.own == ApprovalMode.Preview && it.status is ExchangeStatus.Done }?.recordedRun

/** The record of the run says it, because the mode of the chat may have changed since. */
@Composable
private fun rememberPreviewed(runId: String): Boolean {
    val context = LocalContext.current
    val previewed by produceState(false, runId) {
        value = withContext(Dispatchers.IO) {
            runCatching { RunRecordStore.of(context).events(runId).any { it is RunEvent.State && it.name == RunEvent.State.PREVIEW } }.getOrDefault(false)
        }
    }
    return previewed
}

@Composable
internal fun PreviewDone(onDo: () -> Unit) {
    val c = EzerTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 8.dp).clip(EzerShapes.Card).background(c.neutralSoft)
            .padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp).testTag("preview-done"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(EzerIcons.Eye, null, Modifier.size(18.dp), tint = c.ink2)
        Text(S.chat.previewDone, Modifier.weight(1f), style = EzerType.Caption, color = c.ink)
        EzerButton(S.chat.previewDoIt, onDo, Modifier.testTag("preview-do"), kind = ButtonKind.Primary, size = ButtonSize.Small)
    }
}
