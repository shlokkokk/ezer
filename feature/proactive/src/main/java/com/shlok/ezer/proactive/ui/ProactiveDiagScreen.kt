package com.shlok.ezer.proactive.ui

import com.shlok.ezer.proactive.LearnFeed
import com.shlok.ezer.proactive.LearnState
import com.shlok.ezer.proactive.LearnStatus
import com.shlok.ezer.proactive.ProactiveRuntime
import com.shlok.ezer.proactive.TriageState
import com.shlok.ezer.proactive.TriageStatus

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.cap.phone.a11y.launchableApps
import com.shlok.ezer.core.engine.proactive.NoticeFilter
import com.shlok.ezer.core.engine.proactive.NoticeRecord
import com.shlok.ezer.core.engine.proactive.TriageDecision
import com.shlok.ezer.core.engine.proactive.TriageConsent
import com.shlok.ezer.core.engine.proactive.TriageGate
import com.shlok.ezer.core.engine.proactive.TriageMark
import com.shlok.ezer.core.engine.proactive.TriageNote
import com.shlok.ezer.core.engine.proactive.TriageTarget
import com.shlok.ezer.core.engine.proactive.TriageVerdict
import com.shlok.ezer.core.engine.model.ProactiveBudget
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.core.engine.proactive.ObservedContact
import com.shlok.ezer.core.engine.proactive.NoticeInbox
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.proactive
import com.shlok.ezer.strings.design

private const val HISTORY_SHOWN = 5

@Composable
fun ProactiveDiagScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val runtime = com.shlok.ezer.proactive.ProactiveRuntime.of(context)
    val enabled by runtime.enabled.collectAsStateWithLifecycle()
    val connected by runtime.isConnected.collectAsStateWithLifecycle()
    val allowed by runtime.allowed.state.collectAsStateWithLifecycle()
    val inbox by runtime.inbox.state.collectAsStateWithLifecycle()
    val triage by runtime.triageState.collectAsStateWithLifecycle()
    val learnState by runtime.learnState.collectAsStateWithLifecycle()
    val contactsView by runtime.learnContactsView.collectAsStateWithLifecycle()
    val limit by runtime.triageLimit.collectAsStateWithLifecycle()
    val hints by runtime.hints.collectAsStateWithLifecycle()
    var target by remember { mutableStateOf<TriageTarget?>(null) }
    LaunchedEffect(enabled) { target = if (enabled) runtime.triageTarget() else null }
    var authorized by remember { mutableStateOf(runtime.authorized()) }
    LaunchedEffect(connected) { authorized = runtime.authorized() }
    var labels by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(Unit) {
        labels = withContext(Dispatchers.IO) {
            runCatching { launchableApps(context.packageManager, context.packageName) }.getOrDefault(emptyList()).toMap()
        }
    }
    var usageTick by remember { mutableStateOf(0) }
    if (enabled) {
        val version by remember { runtime.usageVersion() }.collectAsStateWithLifecycle()
        LaunchedEffect(version) { usageTick++ }
    }
    val (tokens, calls) = remember(enabled, usageTick, triage, learnState) { if (enabled) runtime.triageUsage() else 0L to 0L }
    val budgetOut = enabled && ProactiveBudget.exhausted(tokens, calls, limit) != null
    val timeFormat = remember { android.text.format.DateFormat.getTimeFormat(context) }
    val dateFormat = remember { android.text.format.DateFormat.getMediumDateFormat(context) }
    PageScaffold(S.design.proactiveDiagTitle, onBack) {
        Diagnostics(
            runtime, enabled, connected, authorized, TriageGate.of(true, target?.let(TriageConsent::of), target), inbox, triage, learnState, budgetOut, allowed,
            contactsView.contacts,
            S.proactive.triageBudget(tokens = tokenBudgetNumber(tokens), tokenLimit = tokenBudgetNumber(limit), calls = calls.toInt(), callLimit = ProactiveBudget.callLimit(limit).toInt()),
            S.proactive.noticeHintFeedback(seen = hints.seenTotal, handled = hints.dismissedUnseenTotal),
            { labels[it] ?: it }, timeFormat, dateFormat,
        )
    }
}

@Composable
private fun Diagnostics(
    runtime: ProactiveRuntime,
    enabled: Boolean,
    connected: Boolean,
    authorized: Boolean,
    gate: TriageGate,
    inbox: NoticeInbox.Snapshot,
    triage: TriageState,
    learn: LearnState,
    budgetOut: Boolean,
    allowed: Set<String>,
    contacts: List<ObservedContact>,
    
    usage: String,
    
    hintFeedback: String,
    label: (String) -> String,
    timeFormat: java.text.DateFormat,
    dateFormat: java.text.DateFormat,
) {
    GroupCard {
        val state = when {
            connected -> S.proactive.stateConnected
            !authorized -> S.proactive.stateUnauthorized
            else -> S.proactive.stateUnbound
        }
        ListRow(null, S.proactive.listener(state = state), first = true)
        ListRow(null, S.proactive.counts(received = inbox.received, kept = inbox.kept))
        ListRow(null, usage)
        ListRow(null, hintFeedback)
        if (enabled && gate == TriageGate.Ready) {
            val c = triage.counts
            val counts = S.proactive.triageCounts(waiting = c.pending + c.sending, judged = c.judged, failed = c.failed, cooling = c.cooling)
            val line = when {
                triage.status == TriageStatus.TokensUsedUp -> S.proactive.triageStateTokens
                triage.status == TriageStatus.CallsUsedUp -> S.proactive.triageStateCalls
                triage.status == TriageStatus.Busy -> S.proactive.triageStateBusy
                triage.status == TriageStatus.Unreachable -> S.proactive.triageStateUnreachable
                triage.status == TriageStatus.Sending -> counts + " · " + S.proactive.triageSending
                else -> counts
            }
            ListRow(null, line, counts.takeIf { it != line && triage.status != TriageStatus.Sending })
            if (c.failed > 0 || triage.status == TriageStatus.Unreachable) {
                ListRow(null, S.proactive.triageRetry, onClick = { runtime.retryTriage() })
            }
            val learnCounts = S.proactive.learnState(waiting = learn.pending, inMemory = learn.buffered)
            val learnLine = when {
                budgetOut || learn.status == LearnStatus.BudgetUsedUp -> S.proactive.learnStateBudget
                learn.status == LearnStatus.Busy -> S.proactive.triageStateBusy
                learn.status == LearnStatus.StoreUnavailable -> S.proactive.learnStateStore
                learn.status == LearnStatus.Sending -> learnCounts + " · " + S.proactive.learnStateSending
                else -> learnCounts
            }
            val last = learn.lastDistilledAtMs?.let {
                S.proactive.learnLast(time = dateFormat.format(java.util.Date(it)) + " " + timeFormat.format(java.util.Date(it)))
            } ?: S.proactive.learnNever
            ListRow(null, learnLine, if (learnLine == learnCounts) last else "$learnCounts · $last")
        }
    }

    val counted = allowed.filterNot(NoticeFilter::isSelf).sortedBy { label(it).lowercase() }
    if (counted.isNotEmpty()) {
        GroupLabel(S.proactive.learnApps)
        GroupCard {
            counted.forEachIndexed { i, pkg ->
                val f = learn.feed[pkg] ?: LearnFeed()
                val mine = contacts.filter { it.packageName == pkg }
                val reasons = f.contactDropped.entries.sortedBy { it.key.ordinal }.joinToString(", ") { "${it.key.name} ${it.value}" }
                ListRow(
                    null, label(pkg),
                    S.proactive.learnFeed(captured = f.captured, learned = f.distilled, batches = f.batches, failed = f.failed, kept = f.accepted, rejected = f.droppedTotal),
                    first = i == 0,
                    detail = S.proactive.learnContactsFeed(contacts = mine.size, names = mine.map { it.name }.distinct().size, kept = f.contactsAccepted, rejected = f.contactDroppedTotal) + if (reasons.isEmpty()) "" else " ($reasons)",
                )
            }
        }
    }

    GroupLabel(S.proactive.inbox)
    GroupCard {
        val latest = inbox.records.asReversed().take(20)
        if (latest.isEmpty()) EmptyNote(S.proactive.inboxEmpty)
        latest.forEach { r ->
            Column(Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 10.dp)) {
                Text(
                    "${label(r.packageName)} · ${timeFormat.format(java.util.Date(r.postedAtMs))}",
                    style = EzerType.Hint, color = EzerTheme.colors.ink3,
                )
                if (r.title.isNotBlank()) Text(r.title, style = EzerType.Body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val earlier = inbox.history[r.key].orEmpty().dropLast(1)
                if (earlier.size > HISTORY_SHOWN) {
                    Text(S.proactive.historyMore(count = earlier.size - HISTORY_SHOWN), style = EzerType.Hint, color = EzerTheme.colors.ink3)
                }
                earlier.takeLast(HISTORY_SHOWN).forEach { line ->
                    Text(line.text, style = EzerType.Hint, color = EzerTheme.colors.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (r.said.isNotBlank()) Text(r.said, style = EzerType.Body, color = EzerTheme.colors.ink2, maxLines = 6, overflow = TextOverflow.Ellipsis)
                if (enabled) triageLabel(triage.marks, r)?.let { tag ->
                    Text(tag, style = EzerType.Hint, color = EzerTheme.colors.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("proactive-triage-label"))
                }
            }
        }
    }
}

@Composable
private fun triageLabel(marks: Map<String, TriageMark>, r: NoticeRecord): String? {
    val any = marks[r.key] ?: return null
    if (any.postedAtMs != r.postedAtMs) {
        val newer = S.proactive.triageNewer
        return when (any) {
            is TriageMark.Done -> verdictLabel(any.verdict, newer)
            is TriageMark.Failed -> S.proactive.triageFailed + " · " + newer
        }
    }
    if (any is TriageMark.Failed) return S.proactive.triageFailed
    return verdictLabel((any as TriageMark.Done).verdict, null)
}

@Composable
private fun verdictLabel(v: TriageVerdict, hint: String?): String {
    val decision = (when (v.decision) {
        TriageDecision.Ignore -> S.proactive.triageIgnore
        TriageDecision.Remember -> S.proactive.triageRemember
        TriageDecision.Surface -> S.proactive.triageSurface
    })
    val why = when (v.note) {
        TriageNote.NoVerdict -> S.proactive.triageNoVerdict
        TriageNote.SurfaceCapped -> S.proactive.triageCapped
        null -> v.reason
    }
    return listOfNotNull(decision, hint, why.takeIf { it.isNotBlank() }).joinToString(" · ")
}

private fun tokenBudgetNumber(value: Long): String = java.text.NumberFormat.getIntegerInstance().format(value)
