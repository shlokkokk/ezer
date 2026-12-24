package com.shlok.ezer.backup.ui

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.export.AllExported
import com.shlok.ezer.export.ChatToExport
import com.shlok.ezer.export.ConversationExportSource
import com.shlok.ezer.export.ExportRuntime
import com.shlok.ezer.export.NoRoom
import com.shlok.ezer.export.exportFormatLabel
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.tools
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.SegmentedControl
import com.shlok.ezer.ui.components.StateCard
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.theme.EzerIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** A PDF is drawn page by page by the system, one chat at a time. For all chats at once these three are enough: HTML prints to PDF. */
private val FORMATS = listOf("markdown", "html", "json")

internal sealed interface AllState {
    data object Idle : AllState
    data class Running(val done: Int, val total: Int) : AllState
    data class Done(val result: AllExported) : AllState
    data class Failed(val noRoom: Boolean) : AllState
    data object Nothing : AllState
}

/** Every chat as a file people can read, unlike a backup, which only Ezer can read. */
@Composable
internal fun ExportAllSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<AllState>(AllState.Idle) }
    var job by remember { mutableStateOf<Job?>(null) }
    var format by rememberSaveable { mutableIntStateOf(0) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null && state !is AllState.Running) job = scope.launch { exportAll(context, FORMATS[format], uri) { state = it } }
    }
    ExportAllCard(state, onStart = { choosing = true }, onCancel = { job?.cancel() }, onDismiss = { state = AllState.Idle })
    if (choosing) EzerDialog(
        onDismissRequest = { choosing = false },
        title = { Text(S.tools.exportAll) },
        text = {
            Column {
                Text(S.tools.exportAllBody)
                SegmentedControl(FORMATS.map { exportFormatLabel(it) }, format, { format = it }, Modifier.padding(top = 14.dp), tags = FORMATS.map { "export-all-$it" })
            }
        },
        confirmButton = {
            TextButton({ choosing = false; save.launch("ezer-chats-${LocalDate.now()}.zip") }, Modifier.testTag("export-all-go")) { Text(S.tools.exportButton) }
        },
        dismissButton = { TextButton({ choosing = false }) { Text(S.design.cancel) } },
    )
}

@Composable
internal fun ExportAllCard(state: AllState, onStart: () -> Unit, onCancel: () -> Unit, onDismiss: () -> Unit) {
    GroupCard {
        ListRow(EzerIcons.Doc, S.tools.exportAll, S.tools.exportAllSub, first = true, modifier = Modifier.testTag("export-all"), onClick = { if (state !is AllState.Running) onStart() }) { RowChevron() }
    }
    if (state == AllState.Idle) return
    Spacer(Modifier.height(12.dp))
    val (title, sub) = when (state) {
        is AllState.Running -> S.tools.exportAllRunning(done = state.done, count = state.total) to S.tools.backupWorkingSub
        is AllState.Done -> S.tools.exportAllDone(count = state.result.chats) to state.result.skipped.takeIf { it > 0 }?.let { S.tools.exportAllSkipped(count = it) }
        is AllState.Failed -> S.tools.backupExportFailedTitle to if (state.noRoom) S.tools.exportAllNoRoom else S.tools.exportAllFailed
        else -> S.tools.exportNoMessages to null
    }
    val running = state is AllState.Running
    StateCard(
        if (state is AllState.Done) EzerIcons.Check else EzerIcons.Info, title, sub,
        tone = when (state) { is AllState.Done -> TileTone.Ok; is AllState.Failed -> TileTone.Bad; else -> TileTone.Neutral },
        modifier = Modifier.testTag("export-all-state"),
    ) {
        TextButton(if (running) onCancel else onDismiss, Modifier.testTag("export-all-close")) { Text(if (running) S.design.cancel else S.tools.backupDismiss) }
    }
}

private suspend fun exportAll(context: Context, format: String, to: Uri, show: (AllState) -> Unit) {
    var finished = false
    try {
        val store = ConversationStore.shared(context)
        val chats = withContext(Dispatchers.IO) { store.list(includeArchived = true).filter { it.turnCount > 0 } }
        if (chats.isEmpty()) return show(AllState.Nothing)
        show(AllState.Running(0, chats.size))
        val result = ExportRuntime(context).exportAll(
            chats.map { c -> ChatToExport(c.id, c.title, c.updatedAt) { ConversationExportSource(context, c.id, store.records(c.id)).let { it to it } } }, format, to,
        ) { done -> show(AllState.Running(done, chats.size)) }
        finished = true
        show(AllState.Done(result))
    } catch (e: CancellationException) {
        show(AllState.Idle)
        throw e
    } catch (e: Exception) {
        EzerLog.w("ExportAll", "the chats could not be exported", e)
        show(AllState.Failed(e is NoRoom))
    } finally {
        // Half a ZIP opens nowhere and looks like a finished one.
        if (!finished) withContext(NonCancellable + Dispatchers.IO) { runCatching { DocumentsContract.deleteDocument(context.contentResolver, to) } }
    }
}
