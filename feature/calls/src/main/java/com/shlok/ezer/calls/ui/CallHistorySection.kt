package com.shlok.ezer.calls.ui

import com.shlok.ezer.ui.components.EmptyNote
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import com.shlok.ezer.calls.CallAudioConflicts
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.calls.CallActionResult
import com.shlok.ezer.calls.CallDirection
import com.shlok.ezer.calls.CallTaskBrief
import com.shlok.ezer.calls.CallRecord
import com.shlok.ezer.calls.CallTranscriptLine
import com.shlok.ezer.calls.SummaryStatus
import com.shlok.ezer.ui.components.*
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.Strings
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.calls

private enum class HistoryFilter(val label: () -> String) {
    ALL(S.calls::historyAll), OPEN(S.calls::historyOpen), DONE(S.calls::historyDone),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CallHistorySection(
    history: List<CallRecord>,
    historyWriteFailed: Boolean,
    onMark: suspend (String, Boolean) -> CallActionResult,
    onDelete: suspend (String) -> CallActionResult,
    onRetrySummary: suspend (String) -> CallActionResult,
    onClear: suspend () -> CallActionResult,
    focusRecordId: String? = null,
    onReuseTask: ((String, CallTaskBrief) -> Unit)? = null,
    onSaveDraft: (suspend (String, String) -> CallActionResult)? = null,
    recordings: CallRecordingAccess? = null,
) {
    var filter by rememberSaveable { mutableStateOf(HistoryFilter.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var showAll by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDelete by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingClear by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<CallActionResult?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(focusRecordId, history) {
        if (focusRecordId != null && history.any { it.id == focusRecordId }) {
            filter = HistoryFilter.ALL
            query = ""
            showAll = true
            expanded = focusRecordId
        }
    }
    val failure = S.calls.actionFailed
    val clearFailure = S.calls.historyClearFailed
    val summaryFailure = S.calls.summaryFailed
    val cleared = S.calls.historyCleared
    val deleted = S.calls.historyDeleted
    val summaryUpdated = S.calls.historySummaryUpdated
    val handled = S.calls.historyDone
    val unhandled = S.calls.historyOpen
    val incoming = directionLabel(CallDirection.INCOMING)
    val outgoing = directionLabel(CallDirection.OUTGOING)
    val results = remember(history, filter, query, incoming, outgoing) {
        val text = query.trim()
        val digits = text.filter(Char::isDigit).takeIf {
            it.isNotEmpty() && text.all { char -> char.isDigit() || char in "+ ().-" }
        }
        history.filter { record ->
            val matchesFilter = when (filter) {
                HistoryFilter.ALL -> true
                HistoryFilter.OPEN -> !record.handled
                HistoryFilter.DONE -> record.handled
            }
            val direction = if (record.direction == CallDirection.INCOMING) incoming else outgoing
            matchesFilter && (text.isEmpty() || record.number.orEmpty().contains(text, ignoreCase = true) ||
                (digits != null && record.number.orEmpty().filter(Char::isDigit).contains(digits)) ||
                direction.contains(text, ignoreCase = true) || record.resultDisplay().contains(text, ignoreCase = true) ||
                record.transcript.any { it.text.contains(text, ignoreCase = true) } ||
                record.summary?.let { summary ->
                    listOfNotNull(summary.purpose, summary.conclusion, summary.followUpDraft).plus(summary.highlights)
                        .plus(summary.uncertainties).plus(summary.actions.map { it.text })
                        .any { it.contains(text, ignoreCase = true) }
                } == true ||
                record.task?.let { task ->
                    (listOf(task.goal, task.context, task.constraints) + task.questions).any {
                        it.contains(text, ignoreCase = true)
                    }
                } == true)
        }
    }

    fun change(success: String, errorMessage: String? = null, action: suspend () -> CallActionResult) {
        if (busy) return
        busy = true
        feedback = null
        scope.launch {
            try {
                val result = action()
                feedback = if (result.ok) CallActionResult(true, success)
                    else if (errorMessage != null) CallActionResult(false, errorMessage) else result
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                feedback = CallActionResult(false, errorMessage ?: failure)
            } finally { busy = false }
        }
    }

    if (historyWriteFailed) FooterNote(
        S.calls.historyWriteFailed,
        color = MaterialTheme.colorScheme.error,
    )
    feedback?.let { result ->
        FooterNote(result.text.display(), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = if (result.ok) EzerTheme.colors.ink3 else MaterialTheme.colorScheme.error)
    }
    if (history.isEmpty()) {
        EmptyNote(S.calls.historyEmpty, icon = EzerIcons.Clock)
    } else {
        // Clearing the search keeps the status filter; only "reset filters" goes back to everything.
        SearchField(query, { query = it; showAll = false }, S.calls.historySearch,
            Modifier.testTag("call-history-search"),
            onClear = { query = ""; showAll = false; expanded = null }, clearTag = "call-history-clear-search")
        FlowRow(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HistoryFilter.entries.forEach { choice ->
                SelectChip(
                    choice.label(), filter == choice, { filter = choice; showAll = false },
                    Modifier.testTag("call-history-filter-${choice.name.lowercase()}"), small = true,
                )
            }
        }
        if (results.isEmpty()) {
            GroupCard {
                ListRow(EzerIcons.Search, S.calls.historyNoMatch, first = true)
                ListRow(
                    EzerIcons.Refresh,
                    S.calls.resetHistoryFilters,
                    titleColor = EzerTheme.colors.ink,
                    tone = TileTone.Accent,
                    onClick = { query = ""; filter = HistoryFilter.ALL; showAll = false; expanded = null },
                    modifier = Modifier.testTag("call-history-reset-filters"),
                )
            }
        } else GroupCard {
            val visible = if (showAll) results else results.take(3)
            visible.forEachIndexed { index, record ->
                key(record.id) {
                    CallHistoryItem(
                        record, expanded == record.id, first = index == 0, busy = busy,
                        onExpand = { expanded = if (expanded == record.id) null else record.id },
                        onMark = {
                            val next = !record.handled
                            change(if (next) handled else unhandled) { onMark(record.id, next) }
                        },
                        onDelete = { pendingDelete = record.id },
                        onSaveDraft = onSaveDraft?.let { save -> { text -> save(record.id, text) } },
                        recordings = recordings,
                        onRetrySummary = { change(summaryUpdated, summaryFailure) { onRetrySummary(record.id) } },
                        onReuse = if (record.number != null && record.task != null && onReuseTask != null) {
                            { onReuseTask(record.number, record.task) }
                        } else null,
                    )
                }
            }
            if (results.size > 3) {
                TextButton(
                    onClick = { showAll = !showAll },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (showAll) S.calls.historyLess
                        else S.calls.historyMore(count = results.size))
                }
            }
        }
    }
    if (history.isNotEmpty() || historyWriteFailed) {
        GroupCard {
            ListRow(
                EzerIcons.Trash,
                S.calls.historyClear,
                first = true,
                titleColor = EzerTheme.colors.bad,
                tone = TileTone.Bad,
                onClick = if (!busy) ({ pendingClear = true }) else null,
                modifier = Modifier.testTag("call-history-clear"),
            )
        }
    }

    if (pendingClear) EzerDialog(
        onDismissRequest = { pendingClear = false },
        title = { Text(S.calls.historyClearTitle) },
        text = { Text(S.calls.historyClearConfirm) },
        confirmButton = {
            TextButton(onClick = {
                pendingClear = false
                change(cleared, clearFailure) { onClear() }
            }, enabled = !busy, modifier = Modifier.testTag("call-history-clear-confirm")) {
                Text(S.calls.historyClear, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = { pendingClear = false }) { Text(S.calls.cancel) }
        },
    )

    val toDelete = history.firstOrNull { it.id == pendingDelete }
    if (toDelete != null) EzerDialog(
        onDismissRequest = { pendingDelete = null },
        title = { Text(S.calls.historyDeleteTitle) },
        text = {
            val locale = androidx.compose.ui.platform.LocalLocale.current.platformLocale
            val formatter = remember(locale) { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale) }
            val whenCalled = remember(toDelete.startedAtMs, formatter) { formatter.format(Date(toDelete.startedAtMs)) }
            val number = toDelete.number?.let { "\u2066$it\u2069" } ?: S.calls.unknownNumber
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("$number · $whenCalled", style = MaterialTheme.typography.bodyMedium)
                Text(S.calls.historyDeleteConfirm)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                pendingDelete = null
                change(deleted) { onDelete(toDelete.id) }
            }, enabled = !busy, modifier = Modifier.testTag("call-history-delete-confirm")) {
                Text(S.calls.historyDelete, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text(S.calls.cancel) } },
    )
}

@Composable
private fun CallHistoryItem(
    record: CallRecord, expanded: Boolean, first: Boolean, busy: Boolean,
    onExpand: () -> Unit, onMark: () -> Unit, onDelete: () -> Unit, onRetrySummary: () -> Unit,
    onReuse: (() -> Unit)?,
    onSaveDraft: (suspend (String) -> CallActionResult)?,
    recordings: CallRecordingAccess? = null,
) {
    var showTask by rememberSaveable(record.id) { mutableStateOf(false) }
    var showTranscript by rememberSaveable(record.id) { mutableStateOf(false) }
    val context = LocalContext.current
    val locale = androidx.compose.ui.platform.LocalLocale.current.platformLocale
    val formatter = remember(locale) { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale) }
    val start = remember(record.startedAtMs, formatter) { formatter.format(Date(record.startedAtMs)) }
    val end = remember(record.endedAtMs, formatter) { formatter.format(Date(record.endedAtMs)) }
    val direction = directionLabel(record.direction)
    val status = (if (record.handled) S.calls.historyDone else S.calls.historyOpen)
    val name = record.number?.let { "\u2066$it\u2069" } ?: S.calls.unknownNumber
    val expansion = (if (expanded) S.calls.collapse else S.calls.transcript)
    val shortTime = remember(record.startedAtMs, locale) { callShortTime(record.startedAtMs, locale) }
    val c = EzerTheme.colors
    val incoming = record.direction == CallDirection.INCOMING
    val toneColor = if (incoming) c.ok else c.accent
    Column(Modifier.fillMaxWidth().testTag("call-history-item-${record.id}").semantics { stateDescription = "$status · $expansion" }) {
        if (!first) HorizontalDivider()
        Row(
            Modifier.fillMaxWidth()
                .clickable(role = Role.Button, onClick = onExpand)
                .heightIn(min = 60.dp)
                .padding(horizontal = EzerTheme.rowInset, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IconTile(
                icon = if (incoming) EzerIcons.Handset else EzerIcons.Phone,
                tone = if (incoming) TileTone.Ok else TileTone.Accent,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    record.task?.goal ?: name,
                    style = MaterialTheme.typography.bodyLarge,
                    color = c.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = toneColor.copy(alpha = 0.13f),
                        border = BorderStroke(1.dp, toneColor.copy(alpha = 0.28f)),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(Modifier.size(6.dp).background(toneColor, CircleShape))
                            Text(
                                direction,
                                style = EzerType.Caption.copy(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                color = toneColor,
                                maxLines = 1,
                            )
                        }
                    }
                    if (record.task != null) {
                        Text(
                            name,
                            style = MaterialTheme.typography.bodySmall,
                            color = c.ink3,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!record.handled) Box(Modifier.size(7.dp).background(c.accent, CircleShape))
                Text(shortTime, style = EzerType.Value, color = c.ink3, maxLines = 1)
                CallExpandPill(expanded)
            }
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            val resultText = record.resultDisplay()
            Column(Modifier.fillMaxWidth().padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                HorizontalDivider()
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = c.fill,
                    border = BorderStroke(1.dp, c.ink3.copy(alpha = 0.14f)),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SelectionContainer(Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        if (incoming) EzerIcons.Handset else EzerIcons.Phone,
                                        null,
                                        Modifier.size(14.dp),
                                        tint = toneColor,
                                    )
                                    Text(name, style = MaterialTheme.typography.titleSmall, color = c.ink)
                                }
                            }
                            Surface(
                                modifier = Modifier.widthIn(max = 170.dp),
                                shape = CircleShape,
                                color = c.ink3.copy(alpha = 0.12f),
                            ) {
                                Text(
                                    resultText,
                                    Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    style = EzerType.Caption.copy(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                    color = c.ink2,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Text(
                            S.calls.historyPeriod(start = start, end = end),
                            style = MaterialTheme.typography.bodySmall,
                            color = c.ink3,
                        )
                        if (CallAudioConflicts.oneWay(record)) {
                            Text(
                                CallAudioConflicts.hint(LocalContext.current),
                                Modifier.testTag("call-record-audio-conflict"),
                                style = MaterialTheme.typography.bodySmall,
                                color = c.ink2,
                            )
                        }
                    }
                }
                record.summary?.let { summary ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.fill).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        summary.purpose?.let { Text(S.calls.labelValue(label = S.calls.summaryPurpose, words = it), style = MaterialTheme.typography.bodyMedium, color = c.ink) }
                        if (summary.highlights.isNotEmpty()) {
                            Text(S.calls.summaryHighlights, style = MaterialTheme.typography.labelLarge, color = c.ink2)
                            summary.highlights.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium, color = c.ink) }
                        }
                        summary.conclusion?.let { Text(S.calls.labelValue(label = S.calls.summaryConclusion, words = it), style = MaterialTheme.typography.bodyMedium, color = c.ink) }
                        if (summary.uncertainties.isNotEmpty()) {
                            Text(S.calls.summaryUncertainties, style = MaterialTheme.typography.labelLarge, color = c.ink2)
                            summary.uncertainties.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium, color = c.ink) }
                        }
                        if (summary.actions.isNotEmpty()) {
                            Text(S.calls.summaryActions, style = MaterialTheme.typography.labelLarge, color = c.ink2)
                            summary.actions.forEach { item ->
                                val state = when (item.status) {
                                    com.shlok.ezer.calls.CallFollowUp.Status.PENDING -> S.calls.summaryPending
                                    com.shlok.ezer.calls.CallFollowUp.Status.DONE -> S.calls.summaryDone
                                    com.shlok.ezer.calls.CallFollowUp.Status.UNKNOWN -> S.calls.summaryUnknown
                                }
                                Text(S.calls.labelValue(label = state, words = item.text), style = MaterialTheme.typography.bodyMedium, color = c.ink)
                            }
                        }
                    }
                }
                if (record.summaryStatus == SummaryStatus.READY && record.summary != null) {
                    CallFollowUpDraft(record.id, record.summary.followUpDraft, onSaveDraft)
                }
                if (record.summaryStatus == SummaryStatus.PENDING) {
                    Text(S.calls.summaryGenerating, style = MaterialTheme.typography.bodySmall, color = c.ink3)
                } else if (record.summaryStatus == SummaryStatus.FAILED) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(S.calls.summaryFailed, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        EzerButton(
                            text = S.calls.summaryRetry,
                            onClick = onRetrySummary,
                            enabled = !busy,
                            kind = ButtonKind.Tonal,
                            size = ButtonSize.Small,
                            modifier = Modifier.testTag("call-summary-retry"),
                        )
                    }
                }
                record.task?.let { task ->
                    Text(S.calls.recordResultUnconfirmed,
                        style = MaterialTheme.typography.bodySmall, color = c.ink3)
                    CallHistoryAccordionCard(
                        icon = EzerIcons.ListChecks,
                        title = S.calls.recordBrief,
                        expanded = showTask,
                        testTag = "call-record-task-toggle",
                        onToggle = { showTask = !showTask },
                    ) {
                        SelectionContainer {
                            Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(S.calls.recordGoal, style = MaterialTheme.typography.labelMedium, color = c.ink2)
                                Text(task.goal, style = MaterialTheme.typography.bodyMedium, color = c.ink)
                                if (task.questions.isNotEmpty()) {
                                    Text(S.calls.recordQuestions, style = MaterialTheme.typography.labelMedium, color = c.ink2)
                                    task.questions.forEachIndexed { index, question ->
                                        Text("${index + 1}. $question", style = MaterialTheme.typography.bodyMedium, color = c.ink)
                                    }
                                }
                                if (task.context.isNotBlank()) {
                                    Text(S.calls.recordContext, style = MaterialTheme.typography.labelMedium, color = c.ink2)
                                    Text(task.context, style = MaterialTheme.typography.bodyMedium, color = c.ink)
                                }
                                if (task.constraints.isNotBlank()) {
                                    Text(S.calls.recordConstraints, style = MaterialTheme.typography.labelMedium, color = c.ink2)
                                    Text(task.constraints, style = MaterialTheme.typography.bodyMedium, color = c.ink)
                                }
                            }
                        }
                    }
                    if (onReuse != null) {
                        EzerButton(
                            text = S.calls.recordReuse,
                            onClick = onReuse,
                            kind = ButtonKind.Secondary,
                            size = ButtonSize.Small,
                            modifier = Modifier.fillMaxWidth().testTag("call-record-reuse"),
                        )
                    }
                }
                CallHistoryAccordionCard(
                    icon = EzerIcons.Message,
                    title = S.calls.originalTranscript,
                    expanded = showTranscript,
                    testTag = "call-record-transcript-toggle",
                    onToggle = { showTranscript = !showTranscript },
                ) {
                    if (record.transcript.isEmpty()) {
                        Text(S.calls.noTranscript,
                            style = MaterialTheme.typography.bodySmall, color = c.ink3,
                            modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp))
                    } else SelectionContainer {
                        Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            record.transcript.forEach { CallTranscriptText(it) }
                        }
                    }
                }
                if (expanded) recordings?.let { CallRecordingPlayer(record.id, it) }
                record.audioReport?.let { report ->
                    val label = S.design.diagnosticsCopy
                    val copied = S.design.diagnosticsCopied
                    EzerButton(
                        text = label,
                        onClick = {
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            if (clipboard != null) {
                                clipboard.setPrimaryClip(ClipData.newPlainText(label, report.supportSummary()))
                                context.showNotice(copied)
                            }
                        },
                        kind = ButtonKind.Text,
                        size = ButtonSize.Small,
                        modifier = Modifier.fillMaxWidth().testTag("call-record-diagnostics-copy"),
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    EzerButton(
                        text = (if (record.handled) S.calls.historyReopen else S.calls.historyMarkDone),
                        onClick = onMark,
                        enabled = !busy,
                        kind = ButtonKind.Tonal,
                        size = ButtonSize.Small,
                        modifier = Modifier.weight(1f).testTag("call-history-mark"),
                    )
                    TextButton(
                        onClick = onDelete,
                        enabled = !busy,
                        modifier = Modifier.weight(1f).testTag("call-history-delete"),
                    ) {
                        Text(S.calls.historyDelete,
                            color = if (busy) c.ink3 else c.bad)
                    }
                }
            }
        }
    }
}

@Composable
internal fun CallTranscriptText(line: CallTranscriptLine) {
    Column {
        val who = callTranscriptSpeakerLabel(line.role)
        val label = if (line.atMs > 0L) "$who  ${transcriptClock(line.atMs)}" else who
        Text(label, style = MaterialTheme.typography.labelMedium, color = EzerTheme.colors.ink3)
        Text(line.text, style = MaterialTheme.typography.bodyMedium)
    }
}

internal fun transcriptClock(atMs: Long): String =
    java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date(atMs))

/** One role mapping for the full transcript and the compact latest-line preview. */
internal fun callTranscriptSpeakerLabel(role: String): String = when (role) {
    "assistant" -> Strings.assistant
    "system" -> S.calls.dtmfStatusLabel
    CallTranscriptLine.OWNER_UNRELAYED -> S.calls.transcriptOwnerUnrelayed
    else -> S.calls.caller
}

@Composable
private fun CallExpandPill(expanded: Boolean) {
    val c = EzerTheme.colors
    val rotation by animateFloatAsState(if (expanded) -90f else 90f, label = "call-expand-rotation")
    Surface(
        shape = CircleShape,
        color = if (expanded) c.accent.copy(alpha = 0.14f) else c.fill,
        border = BorderStroke(1.dp, if (expanded) c.accent.copy(alpha = 0.35f) else c.ink3.copy(alpha = 0.18f)),
    ) {
        Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
            Icon(
                EzerIcons.Chevron,
                null,
                Modifier.size(13.dp).rotate(rotation),
                tint = if (expanded) c.accent else c.ink2,
            )
        }
    }
}

@Composable
private fun CallHistoryAccordionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    expanded: Boolean,
    testTag: String,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    val c = EzerTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = c.fill,
        border = BorderStroke(1.dp, if (expanded) c.accent.copy(alpha = 0.30f) else c.ink3.copy(alpha = 0.14f)),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onToggle)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag(testTag),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(icon, null, Modifier.size(16.dp), tint = if (expanded) c.accent else c.ink2)
                    Text(title, style = MaterialTheme.typography.labelLarge, color = c.ink)
                }
                CallExpandPill(expanded)
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column {
                    HorizontalDivider(color = c.ink3.copy(alpha = 0.12f))
                    Spacer(Modifier.height(8.dp))
                    content()
                }
            }
        }
    }
}

internal fun callShortTime(at: Long, locale: java.util.Locale): String {
    val now = java.util.Calendar.getInstance()
    val then = java.util.Calendar.getInstance().apply { timeInMillis = at }
    val sameDay = now.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR) &&
        now.get(java.util.Calendar.DAY_OF_YEAR) == then.get(java.util.Calendar.DAY_OF_YEAR)
    val format = if (sameDay) DateFormat.getTimeInstance(DateFormat.SHORT, locale) else DateFormat.getDateInstance(DateFormat.SHORT, locale)
    return format.format(Date(at))
}
