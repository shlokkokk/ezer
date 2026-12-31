package com.shlok.ezer.task.ui

import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.components.rememberLoaded
import com.shlok.ezer.ui.components.LoadedContent
import com.shlok.ezer.ui.components.Loaded
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.run.record.RunMetrics
import com.shlok.ezer.core.engine.run.record.RunMetricsStore
import com.shlok.ezer.core.engine.run.record.RunSummary
import com.shlok.ezer.core.run.record.RunStats
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.Unfold
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RowActions
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.SegmentedControl
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import java.util.Locale
import kotlin.math.roundToLong
import com.shlok.ezer.i18n.TokenFormat
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.task

object RunMetricsCopy {
    val MODEL: String get() = S.task.metricsModel
    val OBSERVE: String get() = S.task.metricsObserve
    val ACT: String get() = S.task.metricsAct
    val OTHER: String get() = S.task.metricsOther
    val STATS_TITLE: String get() = S.design.metricsTitle
    val STATS_SUBTITLE: String get() = S.task.metricsSub
    val STATS_EMPTY: String get() = S.task.metricsEmpty
    val STATS_NOTE: String get() = S.task.metricsNote(most = RunMetricsStore.DEFAULT_KEEP)
    val COPY: String get() = S.task.metricsCopy
    val SHARE: String get() = S.task.metricsShare

    
    val RANGES: List<Int?> = listOf(10, 30, 100, null)
    val RANGE_LABELS get() = listOf(S.task.metricsLast10, S.task.metricsRuns(count = 30), S.task.metricsRuns(count = 100), S.design.usageAll)

    
    fun duration(ms: Long): String {
        val t = ms.coerceAtLeast(0)
        if (t < 59_950) {
            val tenths = Math.round(t / 100.0)
            return S.task.durationSecondsDecimal(seconds = if (tenths % 10 == 0L) "${tenths / 10}" else String.format(Locale.ROOT, "%.1f", tenths / 10.0))
        }
        val s = Math.round(t / 1000.0)
        if (s < 3600) return S.task.durationMS(minutes = s / 60, seconds = s % 60)
        return S.task.durationHM(hours = s / 3600, minutes = s % 3600 / 60)
    }

    
    fun summaryLine(m: RunMetrics): String = listOfNotNull(
        S.task.metricsTotal(time = duration(m.totalMs)),
        S.task.metricsRoundTrips(modelCalls = m.modelCalls),
        "${TokenFormat.tokens(m.tokens)} ${TokenFormat.UNIT}",
        m.firstFeedbackMs?.let { S.task.metricsFirstFeedbackAt(time = duration(it)) },
    ).joinToString(" · ")

    
    fun share(ms: Long, totalMs: Long): String =
        if (totalMs <= 0) duration(ms) else "${duration(ms)} · ${TokenFormat.percent(ms.toDouble() / totalMs)}"

    
    fun breakdown(m: RunMetrics): List<Pair<String, String>> = buildList {
        add(MODEL to share(m.modelMs, m.totalMs))
        add(OBSERVE to share(m.observeMs, m.totalMs))
        add(ACT to share(m.actMs, m.totalMs))
        add(OTHER to share(m.otherMs, m.totalMs))
        if (m.retryWaitMs > 0) add(S.task.metricsRetryWait to duration(m.retryWaitMs))
        add(S.design.metricsInputTokens to TokenFormat.tokens(m.inputTokens))
        add(S.design.metricsOutputTokens to TokenFormat.tokens(m.outputTokens))
        add(S.design.usageCached to TokenFormat.tokens(m.cachedTokens))
        if (m.callsWithoutUsage > 0) add(S.task.metricsNoUsage to S.design.times(count = m.callsWithoutUsage))
        m.allCalls?.let { add(S.task.metricsAllCalls to S.task.metricsAllCallsValue(count = it)) }
        m.allHttpCalls?.let { add(S.task.metricsAllHttpCalls to S.design.times(count = it)) }
        add(S.task.metricsSteps to S.task.chatStepsN(steps = m.steps))
        add(S.task.metricsObserveAct to S.task.metricsObserveActValue(looks = m.observeCalls, actions = m.actCalls))
    }

    
    fun statsRows(s: RunStats): List<Pair<String, String>> = listOf(
        S.task.metricsCounted to S.task.metricsNRuns(runs = s.runs),
        S.task.metricsSuccessRate to S.task.metricsSuccessValue(percent = TokenFormat.percent(s.successRate), succeeded = s.succeeded, runs = s.runs),
        S.task.metricsMedianTime to duration(s.medianTotalMs),
        S.task.metricsMedianFeedback to (s.medianFirstFeedbackMs?.let(::duration) ?: "—"),
        S.task.metricsAvgRoundTrips to S.task.metricsAvgRoundTripsValue(average = String.format(Locale.ROOT, "%.1f", s.avgModelCalls)),
        S.task.metricsAvgTokens to TokenFormat.tokens(s.avgTokens.roundToLong()),
    )

    
    fun splitRows(s: RunStats): List<Pair<String, String>> = listOf(
        MODEL to TokenFormat.percent(ratio(s.modelMs, s.totalMs)),
        OBSERVE to TokenFormat.percent(ratio(s.observeMs, s.totalMs)),
        ACT to TokenFormat.percent(ratio(s.actMs, s.totalMs)),
        OTHER to TokenFormat.percent(ratio(s.otherMs, s.totalMs)),
    )

    fun copied(n: Int) = S.task.metricsCopied(count = n)
    val EXPORT_FAILED: String get() = S.task.metricsExportFailed

    private fun ratio(a: Long, b: Long) = if (b <= 0) 0.0 else a.toDouble() / b
}

@Composable
fun RunMetricsSummary(m: RunMetrics) {
    val c = EzerTheme.colors
    var open by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.testTag("run-metrics-summary")
            .padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, top = 10.dp, bottom = 10.dp),
    ) {
        Text(RunMetricsCopy.summaryLine(m), style = EzerType.Caption, color = c.ink2)
        Text(if (open) S.design.collapse else S.task.metricsWhereTime, Modifier.padding(top = 2.dp), style = EzerType.Hint, color = c.accent)
    }
    Unfold(open) { RunMetricsCopy.breakdown(m).forEach { (k, v) -> ListRow(null, k) { RowValue(v) } } }
}

@Composable
fun RunStatsScreen(store: RunMetricsStore, onBack: () -> Unit) {
    val context = LocalContext.current
    var range by rememberSaveable { mutableIntStateOf(1) }
    val read = rememberLoaded(store) { store.all() }
    val all = read.value
    val picked = remember(all, range) { all?.let { list -> RunMetricsCopy.RANGES[range]?.let { list.takeLast(it) } ?: list } }
    val stats = remember(picked) { picked?.takeIf { it.isNotEmpty() }?.let(RunSummary::of) }
    RunStatsContent(
        stats, range, { range = it },
        onCopy = { picked?.let { copyJson(context, it) } },
        onShare = { picked?.let { shareJson(context, it) } },
        onBack = onBack,
        loaded = read,
    )
}

@Composable
fun RunStatsContent(
    stats: RunStats?,
    range: Int,
    onRange: (Int) -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onBack: () -> Unit,
    loaded: Loaded<*>? = null,
) {
    PageScaffold(RunMetricsCopy.STATS_TITLE, onBack) {
        SegmentedControl(RunMetricsCopy.RANGE_LABELS, range, onRange, tags = RunMetricsCopy.RANGES.map { "run-stats-range-${it ?: "all"}" })
        if (loaded != null && loaded.value == null) return@PageScaffold LoadedContent(loaded) {}
        if (stats == null) {
            EmptyNote(RunMetricsCopy.STATS_EMPTY, Modifier.padding(top = 48.dp), EzerIcons.Clock)
            return@PageScaffold
        }
        GroupLabel(S.task.metricsOverview)
        GroupCard { RunMetricsCopy.statsRows(stats).forEachIndexed { i, (k, v) -> ListRow(null, k, first = i == 0) { RowValue(v) } } }
        GroupLabel(S.task.metricsTimeSplit)
        GroupCard { RunMetricsCopy.splitRows(stats).forEachIndexed { i, (k, v) -> ListRow(null, k, first = i == 0) { RowValue(v) } } }
        GroupLabel(S.task.metricsExport)
        GroupCard(note = RunMetricsCopy.STATS_NOTE) {
            ListRow(null, S.task.metricsSummaryOf(runs = stats.runs), note = S.task.metricsSummarySub, first = true)
            RowActions {
                EzerButton(RunMetricsCopy.COPY, onCopy, Modifier.testTag("run-stats-copy"), size = ButtonSize.Small)
                EzerButton(RunMetricsCopy.SHARE, onShare, Modifier.testTag("run-stats-share"), kind = ButtonKind.Tonal, size = ButtonSize.Small)
            }
        }
    }
}

private fun copyJson(context: Context, list: List<RunMetrics>) {
    val ok = runCatching {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(RunMetricsCopy.STATS_TITLE, RunMetricsStore.export(list)))
    }.isSuccess
    context.showNotice(if (ok) RunMetricsCopy.copied(list.size) else RunMetricsCopy.EXPORT_FAILED)
}

private fun shareJson(context: Context, list: List<RunMetrics>) {
    runCatching {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, RunMetricsStore.export(list))
        context.startActivity(Intent.createChooser(send, RunMetricsCopy.STATS_TITLE))
    }.onFailure { context.showNotice(RunMetricsCopy.EXPORT_FAILED) }
}
