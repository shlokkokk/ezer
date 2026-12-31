package com.shlok.ezer.task.ui

import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.components.EzerTextField
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.shlok.ezer.core.engine.run.trace.TraceArchive
import com.shlok.ezer.core.engine.run.trace.TraceRow
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.Unfold
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.task

private const val TRACE_REFRESH_MS = 1_000L

@Composable
internal fun RunTraceSection(runId: String) {
    val context = LocalContext.current
    val store = com.shlok.ezer.record.DetailedTraces.of(context).store
    val loaded by produceState<Pair<TraceArchive, List<TraceRow>>?>(null, runId) {
        var archive: TraceArchive? = null
        while (true) {
            val live = store.recording(runId)
            withContext(Dispatchers.IO) {
                (archive ?: store.archive(runId))?.let { it to try { it.rows() } catch (_: IOException) { emptyList() } }
            }?.let { archive = it.first; value = it }
            if (!live) break
            delay(TRACE_REFRESH_MS)
        }
    }
    loaded?.let { (archive, rows) -> TraceDetails(archive, rows) }
}

@Composable
private fun TraceDetails(archive: TraceArchive, all: List<TraceRow>) {
    val root = all.firstOrNull()
    var expanded by rememberSaveable(archive.runId) { mutableStateOf(false) }
    GroupCard {
        ListRow(EzerIcons.Code, S.task.traceTitle,
            if (root == null || root.status == "partial") S.task.tracePartial else S.task.traceRecorded,
            first = true, onClick = { expanded = !expanded }) { RowChevron(expanded) }
        Unfold(expanded && root != null) {
            val worst = all.maxByOrNull { it.uncached ?: -1 }
            for (row in all.drop(1)) key(row.id) { TraceEntryRow(archive, row, row == worst && row.uncached != null) }
            TraceExportControls(archive)
            TraceSendRow(archive)
        }
    }
}

@Composable
private fun TraceEntryRow(archive: TraceArchive, row: TraceRow, worst: Boolean) {
    var open by rememberSaveable(row.id) { mutableStateOf(false) }
    val unknown = S.design.traceUnknown
    val attempt = row.attempt
    val title = if (attempt == null) S.task.traceTool(step = row.step ?: 0, tool = row.name)
        else S.task.traceAttempt(step = row.step ?: 0, attempt = attempt, call = row.name)
    val status = (when (row.status) {
        "ok" -> S.task.traceOk
        "error" -> S.task.traceError
        "cancelled" -> S.task.traceCancelled
        else -> S.task.tracePartial
    })
    val detail = buildString {
        append(status).append(" · ").append(row.durationMs).append(" ms")
        if (attempt != null) appendLine().append(S.task.traceCounts(input = row.input?.toString() ?: unknown, cached = row.cached?.toString() ?: unknown, uncached = row.uncached?.toString() ?: unknown, output = row.output?.toString() ?: unknown))
        if (worst) append(" · ").append(S.task.traceLargest)
        row.difference?.let { appendLine().append(S.task.traceDiff(place = it)) }
        row.contextChange?.let { appendLine().append(it) }
        row.toolCallId?.let { appendLine().append(it) }
        if (attempt != null && !row.captured) appendLine().append(S.task.traceNoBody)
    }
    ListRow(null, title, detail, onClick = if (row.captured) ({ open = !open }) else null) {
        if (row.captured) RowChevron(open)
    }
    Unfold(open) {
        var page by rememberSaveable(row.id) { mutableIntStateOf(0) }
        val body by produceState<TraceArchive.Page?>(null, archive, row.id, page) {
            value = withContext(Dispatchers.IO) { runCatching { archive.bodyPage(row.id, page * 3000) }.getOrNull() }
        }
        body?.let { result ->
            Column(Modifier.padding(horizontal = EzerTheme.rowInset)) {
                SelectionContainer { Text(result.text.ifEmpty { unknown }, style = EzerType.Hint) }
                if (page > 0 || result.hasMore) Row {
                    TextButton(onClick = { page-- }, enabled = page > 0) { Text("‹") }
                    Text((page + 1).toString())
                    TextButton(onClick = { page++ }, enabled = result.hasMore) { Text("›") }
                }
            }
        }
    }
}

@Composable
private fun TraceExportControls(archive: TraceArchive) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var includeBody by rememberSaveable(archive.runId) { mutableStateOf(false) }
    var result by rememberSaveable(archive.runId) { mutableStateOf<Boolean?>(null) }
    val zip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) scope.launch {
            result = saveTrace(archive, true) { context.contentResolver.openOutputStream(uri) }
        }
    }
    val proto = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-protobuf")) { uri ->
        if (uri != null) scope.launch {
            result = saveTrace(archive, false) { context.contentResolver.openOutputStream(uri) }
        }
    }
    ListRow(null, S.task.traceAttach, note = S.task.traceAttachHint) { EzerSwitch(includeBody, { includeBody = it }) }
    ListRow(EzerIcons.Doc, S.task.traceSave, onClick = {
        if (includeBody) zip.launch("ezer-trace-${archive.runId}.zip") else proto.launch("ezer-trace-${archive.runId}.pb")
    }) { RowChevron() }
    result?.let { saved ->
        Text(if (saved) S.task.traceSaved else S.task.traceFailed, Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 6.dp), style = EzerType.Hint)
    }
}

private suspend fun saveTrace(archive: TraceArchive, includeBody: Boolean, open: () -> java.io.OutputStream?): Boolean =
    withContext(Dispatchers.IO) {
        try {
            (open() ?: throw IOException("No destination")).use { archive.save(it, includeBody) }
            true
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { false }
    }

@Composable
fun TraceSettingsRows() {
    val traces = com.shlok.ezer.record.DetailedTraces.of(LocalContext.current)
    val scope = LocalLifecycleOwner.current.lifecycleScope
    var traceEnabled by remember { mutableStateOf(traces.enabled) }
    var traceLimitMiB by remember { mutableIntStateOf(traces.limitMiB) }
    var editingLimit by rememberSaveable { mutableStateOf(false) }
    fun onTrace(enabled: Boolean) {
        traces.setEnabled(enabled)
        traceEnabled = traces.enabled
    }

    ListRow(null, S.task.traceSwitch, S.task.traceSwitchDetail, first = true) {
        EzerSwitch(traceEnabled, ::onTrace, Modifier.testTag("dev-trace"))
    }
    ListRow(null, S.task.traceStorageLimit, S.task.traceStorageHint, onClick = { editingLimit = true }) {
        RowValue(S.task.traceStorageValue(size = traceLimitMiB))
        RowChevron()
    }
    if (editingLimit) {
        var text by rememberSaveable { mutableStateOf(traceLimitMiB.toString()) }
        val limit = text.toIntOrNull()?.takeIf { it > 0 }
        EzerDialog(
            onDismissRequest = { editingLimit = false },
            title = { Text(S.task.traceStorageLimit) },
            text = {
                EzerTextField(text, { text = it }, singleLine = true, label = { Text("MiB") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            },
            confirmButton = {
                TextButton(enabled = limit != null, onClick = {
                    if (limit != null) scope.launch {
                        withContext(Dispatchers.IO) { traces.setLimitMiB(limit) }
                        traceLimitMiB = traces.limitMiB
                    }
                    editingLimit = false
                }) { Text(S.design.save) }
            },
            dismissButton = { TextButton(onClick = { editingLimit = false }) { Text(S.design.cancel) } },
        )
    }
}
