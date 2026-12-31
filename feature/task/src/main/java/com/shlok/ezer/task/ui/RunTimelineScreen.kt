package com.shlok.ezer.task.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.shlok.ezer.diag.CrashGuard
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.i18n.TaskUiCopy
import com.shlok.ezer.i18n.TokenFormat
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.task
import com.shlok.ezer.ui.MarkdownModel
import com.shlok.ezer.ui.MarkdownText
import com.shlok.ezer.ui.components.DirectionalIcon
import com.shlok.ezer.ui.components.DrawnCheck
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.LazyPage
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.LoadingNote
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.Screenshot
import com.shlok.ezer.ui.components.StepItem
import com.shlok.ezer.ui.components.StepState
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.components.Unfold
import com.shlok.ezer.ui.components.arrives
import com.shlok.ezer.ui.components.justTurned
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.components.sinksWhenPressed
import com.shlok.ezer.ui.components.turnsWhen
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val LIVE_REFRESH_MS = 1_000L

@Composable
fun RunTimelineScreen(
    vm: RunTimelineViewModel, onBack: () -> Unit,
    onReport: () -> Unit, onReplay: () -> Unit, onSources: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val ui by produceState<TimelineUi>(TimelineUi.Loading, vm) {
        while (true) {
            val next = withContext(Dispatchers.IO) { vm.load() }
            value = next
            if ((next as? TimelineUi.Ready)?.header?.running != true) break
            delay(LIVE_REFRESH_MS)
        }
    }
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saveLog = rememberLauncherForActivityResult(CreateDocument("application/x-ndjson")) { uri ->
        if (uri != null) scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val log = vm.usageLog()
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(log) }
                }.isSuccess
            }
            context.showNotice(if (saved) S.task.timelineExported else S.task.timelineExportFailed)
        }
    }
    var sharing by remember { mutableStateOf(false) }
    val resources = androidx.compose.ui.platform.LocalResources.current
    val shareRecord: () -> Unit = {
        if (!sharing) {
            sharing = true
            scope.launch {
                val uri = withContext(Dispatchers.IO) {
                    runCatching {
                        EzerLog.flush()
                        EzerLog.snapshotLogcat()
                        val crashes = runCatching { CrashGuard.records(context.applicationContext as android.app.Application).list().map { it.file } }.getOrDefault(emptyList())
                        val dir = java.io.File(context.cacheDir, "report-share").apply { mkdirs() }
                        val file = java.io.File(dir, "Ezer-run-${vm.runId}.zip")
                        file.outputStream().use { vm.exportRecord(java.io.File(context.cacheDir, "run-export"), it, EzerLog.files(), crashes) }
                        FileProvider.getUriForFile(context, "${context.packageName}.reportfiles", file)
                    }.onFailure { EzerLog.w("EzerTimeline", "could not export run ${vm.runId}", it) }.getOrNull()
                }
                sharing = false
                if (uri == null) {
                    context.showNotice(S.task.timelineExportRunFailed, long = true)
                } else {
                    val send = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = ClipData.newUri(context.contentResolver, "", uri)
                    val chooserTitle = S.task.timelineExportRun
                    runCatching { context.startActivity(Intent.createChooser(send, chooserTitle)) }
                        .onFailure { context.showNotice(S.task.timelineExportRunFailed, long = true) }
                }
            }
        }
    }

    val export = {
        try {
            saveLog.launch("ezer-usage-${vm.runId}.jsonl")
        } catch (_: ActivityNotFoundException) {
            context.showNotice(S.task.timelineExportFailed)
        }
    }
    LazyPage(S.task.timelineTitle, onBack, rememberLazyListState()) {
        when (val u = ui) {
            TimelineUi.Loading -> item("loading") { LoadingNote() }
            TimelineUi.Expired -> item("expired") { EmptyNote(TimelineUi.EXPIRED_TEXT, Modifier.padding(top = 80.dp), EzerIcons.Clock) }
            is TimelineUi.Ready -> {
                item("header") { HeaderGroup(u.header, u.steps.size, onShareRecord = shareRecord, onExport = export) }
                if (u.pages.report) item("pages") {
                    GroupCard {
                        ListRow(null, S.task.reportTitle, onClick = onReport) { RowChevron() }
                        if (u.pages.replay) ListRow(null, S.task.playbackTitle, onClick = onReplay) { RowChevron() }
                        if (u.pages.sources) ListRow(null, S.design.proofTitle, S.task.proofRowNote, onClick = onSources) { RowChevron() }
                    }
                }
                item("trace") { RunTraceSection(vm.runId) }
                if (u.steps.isNotEmpty()) {
                    item("label") { GroupLabel(S.task.timelineTotalSteps(count = u.steps.size)) }
                    item("steps") {
                        GroupCard {
                            u.steps.forEachIndexed { i, s -> TimelineRow(s, first = i == 0, last = i == u.steps.lastIndex, vm) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderGroup(h: TimelineHeader, stepCount: Int, onShareRecord: () -> Unit, onExport: () -> Unit) {
    val c = EzerTheme.colors
    var more by rememberSaveable { mutableStateOf(false) }
    ResultSummaryCard(h, stepCount)
    if (h.criteria.isNotEmpty()) {
        GroupCard {
            Column(Modifier.fillMaxWidth().padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, top = 13.dp, bottom = 13.dp)) {
                val ids = h.confirmedIds
                Text(if (ids == null) S.task.timelineCriteria else
                    S.platform.chatConfirmedGoals(confirmed = ids.size, total = h.criteria.size), style = EzerType.Label, color = c.ink3)
                h.criteria.forEachIndexed { i, text ->
                    Text(
                        if (ids != null) "${if (i + 1 in ids) "✓" else "○"}  $text" else if (h.criteria.size > 1) "${i + 1}. $text" else text, Modifier.padding(top = 4.dp),
                        style = EzerType.Caption, color = c.ink2,
                    )
                }
            }
        }
    }
    GroupCard {
        ListRow(null, S.task.timelineMore, onClick = { more = !more }) {
            RowValue(if (more) S.design.collapse else S.design.expand)
            RowChevron(more)
        }
        Unfold(more) {
            h.metrics?.let { RunMetricsSummary(it) }
            h.metrics?.cost?.let(TaskUiCopy::costEstimate)?.let { cost ->
                ListRow(null, S.task.timelineCost) { RowValue(cost) }
            }
            h.stepLimit?.let { limit ->
                ListRow(null, S.task.timelineStepLimit) {
                    RowValue(S.task.timelineStepLimitValue(used = h.stepsUsed, most = limit))
                }
            }
            h.persona?.let { persona ->
                ListRow(null, S.design.personaTitle) { RowValue(persona) }
            }
            if (h.verdict != S.task.verifyNone) ListRow(null, S.task.timelineCheck) { RowValue(h.verdict) }
            ListRow(null, S.task.timelineModelCalls) { RowValue(S.design.times(count = h.modelCalls)) }
            if (h.usedMemory.isNotEmpty()) {
                ListRow(null, S.task.timelineMemoryUsed) { RowValue(S.task.items(count = h.usedMemory.size)) }
                Column(Modifier.padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, bottom = 8.dp)) {
                    h.usedMemory.forEach { memory ->
                        Text("· $memory", Modifier.padding(top = 3.dp), style = EzerType.Hint, color = c.ink2)
                    }
                }
            }
            ListRow(null, S.task.timelineExportRun, note = S.task.timelineExportRunHint, onClick = onShareRecord) { RowChevron() }
            ListRow(null, S.task.timelineExport, note = S.task.timelineExportHint, onClick = onExport) { RowChevron() }
            Text(
                S.task.timelineTimingNote,
                Modifier.fillMaxWidth().padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, top = 4.dp, bottom = 12.dp),
                style = EzerType.Hint, color = c.ink3,
            )
        }
    }
}

@Composable
private fun ResultSummaryCard(h: TimelineHeader, stepCount: Int) {
    val c = EzerTheme.colors
    val watched = justTurned(h.outcomeTone == TileTone.Ok)
    val icon = if (h.outcomeTone == TileTone.Bad) EzerIcons.Close else EzerIcons.Info
    val title = if (h.running) S.task.timelineRunning else h.outcome
    GroupCard {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val (bg, fg) = h.outcomeTone.colors(c)
            Box(Modifier.size(36.dp).background(bg, CircleShape), contentAlignment = Alignment.Center) {
                if (h.outcomeTone == TileTone.Ok) DrawnCheck(fg, Modifier.size(20.dp), draws = watched)
                else Icon(icon, null, Modifier.size(20.dp), tint = fg)
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = EzerType.BodyStrong, color = c.ink)
                if (h.goal.isNotBlank()) Text(
                    MarkdownModel.toPlainText(h.goal), Modifier.padding(top = 2.dp),
                    style = EzerType.Caption, color = c.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))
        Row(Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 12.dp)) {
            SummaryStat(S.task.timelineDuration, h.duration ?: "—")
            SummaryStat(S.task.metricsSteps, stepCount.toString())
            SummaryStat(S.task.timelineTokens, TokenFormat.tokens(h.tokensUsed))
        }
    }
}

@Composable
private fun RowScope.SummaryStat(label: String, value: String) {
    val c = EzerTheme.colors
    Column(Modifier.weight(1f)) {
        Text(label, style = EzerType.Hint, color = c.ink3)
        Text(value, Modifier.padding(top = 2.dp), style = EzerType.BodyStrong, color = c.ink, maxLines = 1)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimelineRow(s: TimelineStep, first: Boolean, last: Boolean, vm: RunTimelineViewModel) {
    val c = EzerTheme.colors
    var open by rememberSaveable(s.step) { mutableStateOf(false) }
    val shot = s.screenshotId
    val failed = s.failed
    val hasMore = s.said.isNotEmpty() || s.activities.isNotEmpty() || s.tags.isNotEmpty() || shot != null
    val mcpLabels = s.activities.filter { it.kind == "mcp" }.map { it.label }.distinct()
    val context = LocalContext.current
    val target = s.targetName?.takeIf { it.isNotBlank() }
    val detail = s.detail?.takeIf { it.isNotBlank() }
    val appName = remember(detail) { detail?.let { packageLabel(context, it) } }
    val action = if (mcpLabels.isNotEmpty()) mcpLabels.joinToString(" · ")
        else RunTimelineViewModel.actionLabel(s.tool, target, detail, appName)
            .ifEmpty { s.activities.firstOrNull()?.let { listOfNotNull(it.label, it.target).joinToString(" · ") }.orEmpty() }
    val title = action.ifBlank { s.result ?: if (s.said.isNotEmpty()) S.task.timelineReply else "" }
    val touch = remember { MutableInteractionSource() }
    val showResult = s.result != null && s.result != title
    StepItem(
        if (failed) StepState.Failed else StepState.Done, first, last,
        Modifier.arrives().then(
            if (hasMore) Modifier.clickable(touch, LocalIndication.current, role = Role.Button) { open = !open }.sinksWhenPressed(touch)
                .semantics { if (open) collapse { open = false; true } else expand { open = true; true } }
            else Modifier,
        ).padding(start = 16.dp),
        dotY = 22.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(end = 16.dp, top = 11.dp, bottom = 11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title, Modifier.weight(1f),
                    style = EzerType.Body, color = c.ink, maxLines = if (open || LocalDensity.current.fontScale > 1.3f) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                )
                if (showResult) s.result?.let { result ->
                    val (bg, fg) = when {
                        failed -> c.badSoft to c.bad
                        result == S.platform.resultEffective -> c.okSoft to c.ok
                        else -> c.neutralSoft to c.ink2
                    }
                    Text(
                        if (failed) S.task.resultError else result, Modifier.padding(start = 8.dp).widthIn(max = 120.dp).background(bg, EzerShapes.Pill).padding(horizontal = 8.dp, vertical = 2.dp),
                        style = EzerType.Hint, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (hasMore) DirectionalIcon(EzerIcons.Chevron, null, Modifier.padding(start = 6.dp).size(EzerSize.SmallIcon).turnsWhen(open), tint = c.ink3)
            }
            Text(listOf(S.design.stepNumber(number = s.step), RunTimelineViewModel.timingLabel(s.timing)).filter(String::isNotBlank).joinToString(" · "), Modifier.padding(top = 2.dp), style = EzerType.Hint, color = c.ink3)
            // The reason is worth reading in full, and a label at the end of the row has no room for it.
            if (failed && s.result != null && s.result != S.task.resultError && showResult)
                Text(s.result, Modifier.padding(top = 2.dp), style = EzerType.Hint, color = c.bad)
            Unfold(open && hasMore) {
                if (s.said.isNotEmpty()) {
                    MarkdownText(s.said, EzerType.Caption.copy(color = c.ink2), Modifier.padding(top = 9.dp))
                }
                s.activities.forEach { a ->
                    val action = if (a.count > 1) S.task.timelineViewedTimes(count = a.count) else a.label
                    val effect = TaskUiCopy.effectLabel(a.effect)
                    Text(
                        listOfNotNull(action, a.target?.takeIf(String::isNotBlank), effect.takeIf(String::isNotBlank)).joinToString(" · "),
                        Modifier.padding(top = 3.dp), style = EzerType.Caption, color = c.ink2,
                    )
                }
                if (s.tags.isNotEmpty()) {
                    FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        s.tags.forEach { TagChip(it) }
                    }
                }
                if (shot != null) Shot(vm, shot, s.step)
            }
        }
    }
}

private fun packageLabel(context: android.content.Context, detail: String): String? {
    if (!detail.contains('.') || detail.contains(' ')) return null
    return runCatching {
        context.packageManager.getApplicationInfo(detail, 0).let { info ->
            context.packageManager.getApplicationLabel(info).toString()
        }
    }.getOrNull()
}

@Composable
private fun TagChip(t: Tag) {
    val c = EzerTheme.colors
    val (bg, fg) = when (t.tone) {
        TagTone.Ok -> c.okSoft to c.ok
        TagTone.Warn -> c.warnSoft to c.warn
        TagTone.Bad -> c.badSoft to c.bad
    }
    Text(
        t.text, Modifier.background(bg, EzerShapes.Pill).padding(horizontal = 8.dp, vertical = 2.dp),
        style = EzerType.Hint, fontWeight = FontWeight.SemiBold, color = fg,
    )
}

@Composable
private fun Shot(vm: RunTimelineViewModel, id: Int, step: Int) {
    val image by produceState<ImageBitmap?>(null, id) {
        value = withContext(Dispatchers.IO) { vm.screen(id)?.let { BitmapFactory.decodeFile(it.path) }?.asImageBitmap() }
    }
    // Reading the picture takes a moment. It makes its own room when it is there, instead of pushing the page down at once.
    Unfold(image != null) {
        image?.let { Screenshot(it, S.task.timelineStepScreen(step = step), Modifier.padding(top = 10.dp, bottom = 4.dp)) }
    }
}
