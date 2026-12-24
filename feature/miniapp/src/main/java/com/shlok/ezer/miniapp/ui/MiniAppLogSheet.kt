package com.shlok.ezer.miniapp.ui

import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.UNDO_REMOVED_EDITS
import com.shlok.ezer.core.miniapp.LogLine
import com.shlok.ezer.miniapp.MiniApps
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.RowValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.miniapp

enum class UndoOutcome(val message: () -> String) {
    Done(S.miniapp::uiUndone),
    EditsRemoved(S.miniapp::logUndoRemovedEdits),
    Partial(S.miniapp::logUndoPartial),
    AlreadyUndone(S.miniapp::logUndoAlready),
    NothingLeft(S.miniapp::logUndoNothing),
    Failed(S.miniapp::chatUndoFailed),
}

internal fun undoOutcome(r: ActionResult?): UndoOutcome = when {
    r is ActionResult.Wrote -> when {
        r.note.isNullOrBlank() -> UndoOutcome.Done
        r.note.orEmpty().split("; ").all { it.startsWith("$UNDO_REMOVED_EDITS:") } -> UndoOutcome.EditsRemoved
        else -> UndoOutcome.Partial
    }
    r is ActionResult.Rejected && r.code == "already_undone" -> UndoOutcome.AlreadyUndone
    r is ActionResult.Rejected && r.code == "nothing_to_undo" -> UndoOutcome.NothingLeft
    else -> UndoOutcome.Failed
}

enum class LogSource(val label: (() -> String)?) {
    You(S.miniapp::logByYou),
    Ezer(S.miniapp::logByEzer),
    Computer(S.miniapp::logByComputer),
    Feed(S.miniapp::logByFeed),
    Script(S.miniapp::logByScript),
    Import(S.miniapp::logByImport),
    Other(null),
}

internal fun logSource(source: String): LogSource = when {
    source == "user" -> LogSource.You
    source.startsWith("ezer:") -> LogSource.Ezer
    source == "mcp" -> LogSource.Computer
    source.startsWith("feed:") -> LogSource.Feed
    source.startsWith("script:") -> LogSource.Script
    source == "import" -> LogSource.Import
    else -> LogSource.Other
}

internal data class LogBatch(
    val batch: Long,
    val atMs: Long,
    val source: String,
    val actions: List<String>,
    val summaries: List<String>,
    val undoable: Boolean,
)

internal fun logBatches(lines: List<LogLine>, undone: Set<Long>): List<LogBatch> =
    lines.groupBy { it.batch }.map { (batch, ls) ->
        val first = ls.first()
        LogBatch(
            batch, ls.maxOf { it.atMs }, first.source, ls.map { it.action }.distinct(), ls.map { it.summary },
            undoable = first.source != "user" && batch !in undone,
        )
    }

private const val LOG_LINES = 100

@Composable
fun MiniAppLogSheet(appId: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val mini = remember { MiniApps.get(context) }
    val scope = rememberCoroutineScope()
    val version = mini.changes.collectAsStateWithLifecycle().value[appId]
    val batches by produceState<List<LogBatch>?>(null, version) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val engine = mini.store.engine(appId, ZoneId.systemDefault())
                logBatches(engine.recent(LOG_LINES), engine.undone())
            }.getOrDefault(emptyList())
        }
    }
    var undoing by remember { mutableStateOf<Long?>(null) }

    fun undo(batch: Long) {
        if (undoing != null) return
        undoing = batch
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { mini.port.undo(appId, batch, "user") }.getOrNull() }
            undoing = null
            context.showNotice(undoOutcome(r).message())
        }
    }

    MiniAppSheet(S.miniapp.menuLog, "miniapp-log", onDismiss) {
        val list = batches ?: return@MiniAppSheet
        if (list.isEmpty()) {
            EmptyNote(S.miniapp.logEmpty)
            return@MiniAppSheet
        }
        list.forEachIndexed { i, b ->
            val source = logSource(b.source).label?.invoke() ?: b.source
            ListRow(
                null, b.summaries.joinToString(" · "),
                subtitle = "${shortTime(b.atMs)} · $source · ${b.actions.joinToString(", ")}",
                first = i == 0, titleMaxLines = 2, modifier = Modifier.testTag("miniapp-log-${b.batch}"),
            ) {
                when {
                    b.undoable -> EzerButton(
                        S.miniapp.chatUndo, { undo(b.batch) },
                        Modifier.testTag("miniapp-log-undo-${b.batch}"), kind = ButtonKind.Tonal, size = ButtonSize.Small,
                        enabled = undoing == null,
                    )
                    b.source != "user" -> RowValue(S.miniapp.uiUndone)
                }
            }
        }
        FooterNote(S.miniapp.logNote)
    }
}
