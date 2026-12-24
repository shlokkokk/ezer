package com.shlok.ezer.chat.ui

import androidx.compose.foundation.layout.Column
import com.shlok.ezer.ui.components.EzerSheet
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.chat.ConversationCall
import com.shlok.ezer.i18n.callTime
import com.shlok.ezer.i18n.elapsedClock
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CallRecordsSheet(calls: List<ConversationCall>, current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val c = EzerTheme.colors
    val context = LocalContext.current
    EzerSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp).testTag("voicecall-records-sheet")) {
            Text(S.chat.voicecallRecords, Modifier.padding(horizontal = EzerTheme.rowInset), style = EzerType.BodyStrong, color = c.ink)
            Text(
                if (calls.isEmpty()) S.chat.voicecallRecordsEmpty else S.chat.voicecallRecordsHint,
                Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 4.dp), style = EzerType.Caption, color = c.ink3,
            )
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                itemsIndexed(calls.asReversed(), key = { _, it -> it.id }) { i, call ->
                    val live = call.endMs == null && call.id == current
                    val detail = when {
                        live -> S.chat.voicecallLogLive
                        call.endMs != null && !call.spoke -> "${elapsedClock(call.durationMs ?: 0L)} · ${S.chat.voicecallRecordsSilent}"
                        else -> call.durationMs?.let(::elapsedClock)
                    }
                    ListRow(
                        EzerIcons.Wave, callTime(context, call.startMs), subtitle = detail, first = i == 0,
                        onClick = { onPick(call.id) },
                        modifier = Modifier.testTag("voicecall-record"),
                    )
                }
            }
        }
    }
}
