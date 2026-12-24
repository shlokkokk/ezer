package com.shlok.ezer.task.ui

import com.shlok.ezer.feature.task.R
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.platform.R as PlatformR
import com.shlok.ezer.i18n.trPlural
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import androidx.core.content.FileProvider
import com.shlok.ezer.diag.CrashGuard
import com.shlok.ezer.diag.EzerLog
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageBackground
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.StepItem
import com.shlok.ezer.ui.components.StepState
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.components.TopBar
import com.shlok.ezer.ui.components.ValueTone
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.EzerRadius
import com.shlok.ezer.ui.theme.EzerShapes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.shlok.ezer.i18n.TaskUiCopy
import com.shlok.ezer.i18n.TokenFormat
import com.shlok.ezer.ui.MarkdownModel
import com.shlok.ezer.ui.MarkdownText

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
            Toast.makeText(context, if (saved) R.string.timeline_exported else R.string.timeline_export_failed, Toast.LENGTH_SHORT).show()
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
                    Toast.makeText(context, R.string.timeline_export_run_failed, Toast.LENGTH_LONG).show()
                } else {
                    val send = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = ClipData.newUri(context.contentResolver, "", uri)
                    val chooserTitle = resources.getString(R.string.timeline_export_run)
                    runCatching { context.startActivity(Intent.createChooser(send, chooserTitle)) }
                        .onFailure { Toast.makeText(context, R.string.timeline_export_run_failed, Toast.LENGTH_LONG).show() }
                }
            }
        }
    }

    PageBackground {
        Column(Modifier.fillMaxSize()) {
            TopBar(stringResource(R.string.timeline_title), left = EzerIcons.Back, leftLabel = stringResource(DesignR.string.back), onLeft = onBack)
            when (val u = ui) {
                TimelineUi.Loading -> Unit
                TimelineUi.Expired -> EmptyNote(TimelineUi.EXPIRED_TEXT, Modifier.padding(top = 80.dp))
                is TimelineUi.Ready -> LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottom + 16.dp),
                ) {
                    item("header") {
                        HeaderGroup(u.header, u.steps.size, onShareRecord = shareRecord) {
                            try {
                                saveLog.launch("ezer-usage-${vm.runId}.jsonl")
                            } catch (_: ActivityNotFoundException) {
                                Toast.makeText(context, R.string.timeline_export_failed, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    if (u.pages.report) item("pages") {
                        GroupCard {
                            ListRow(null, stringResource(R.string.report_title), onClick = onReport) { RowChevron() }
                            if (u.pages.replay) ListRow(null, stringResource(R.string.playback_title), onClick = onReplay) { RowChevron() }
                            if (u.pages.sources) ListRow(null, stringResource(R.string.timeline_sources), onClick = onSources) { RowChevron() }
                        }
                    }
                    item("trace") { RunTraceSection(vm.runId) }
                    if (u.steps.isNotEmpty()) {
                        item("label") { GroupLabel(trPlural(R.plurals.timeline_total_steps, u.steps.size)) }
                        item("steps") {
                            GroupCard {
                                Column(Modifier.padding(start = 16.dp)) {
                                    u.steps.forEachIndexed { i, s ->
                                        TimelineRow(s, first = i == 0, last = i == u.steps.lastIndex, vm)
                                    }
                                }
                            }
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
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 13.dp, bottom = 13.dp)) {
                val ids = h.confirmedIds
                Text(if (ids == null) stringResource(R.string.timeline_criteria) else
                    stringResource(PlatformR.string.chat_confirmed_goals, ids.size, h.criteria.size), style = EzerType.Label, color = c.ink3)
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
        ListRow(null, stringResource(R.string.timeline_more), onClick = { more = !more }) {
            RowValue(if (more) stringResource(DesignR.string.collapse) else stringResource(DesignR.string.expand))
            RowChevron()
        }
        if (more) {
            h.metrics?.let { RunMetricsSummary(it) }
            h.metrics?.cost?.let(TaskUiCopy::costEstimate)?.let { cost ->
                ListRow(null, stringResource(R.string.timeline_cost)) { RowValue(cost) }
            }
            h.stepLimit?.let { limit ->
                ListRow(null, stringResource(R.string.timeline_step_limit)) {
                    RowValue(stringResource(R.string.timeline_step_limit_value, h.stepsUsed, limit))
                }
            }
            h.persona?.let { persona ->
                ListRow(null, stringResource(DesignR.string.persona_title)) { RowValue(persona) }
            }
            if (h.verdict != stringResource(R.string.verify_none)) ListRow(null, stringResource(R.string.timeline_check)) { RowValue(h.verdict) }
            ListRow(null, stringResource(R.string.timeline_model_calls)) { RowValue(trPlural(DesignR.plurals.times, h.modelCalls)) }
            if (h.usedMemory.isNotEmpty()) {
                ListRow(null, stringResource(R.string.timeline_memory_used)) { RowValue(trPlural(R.plurals.items, h.usedMemory.size)) }
                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
                    h.usedMemory.forEach { memory ->
                        Text("· $memory", Modifier.padding(top = 3.dp), style = EzerType.Hint, color = c.ink2)
                    }
                }
            }
            ListRow(null, stringResource(R.string.timeline_export_run), note = stringResource(R.string.timeline_export_run_hint), onClick = onShareRecord) { RowChevron() }
            ListRow(null, stringResource(R.string.timeline_export), note = stringResource(R.string.timeline_export_hint), onClick = onExport) { RowChevron() }
            Text(
                stringResource(R.string.timeline_timing_note),
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
                style = EzerType.Hint, color = c.ink3,
            )
        }
    }
}

@Composable
private fun ResultSummaryCard(h: TimelineHeader, stepCount: Int) {
    val c = EzerTheme.colors
    val icon = when (h.outcomeTone) {
        TileTone.Ok -> EzerIcons.Check
        TileTone.Bad -> EzerIcons.Close
        else -> EzerIcons.Info
    }
    val title = if (h.running) stringResource(R.string.timeline_running) else h.outcome
    GroupCard {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val (bg, fg) = h.outcomeTone.colors(c)
            Box(Modifier.size(36.dp).background(bg, CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(20.dp), tint = fg)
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
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            SummaryStat(stringResource(R.string.timeline_duration), h.duration ?: "—")
            SummaryStat(stringResource(R.string.metrics_steps), stepCount.toString())
            SummaryStat(TokenFormat.UNIT, TokenFormat.tokens(h.tokensUsed))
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
    val failed = s.result?.startsWith(stringResource(R.string.result_error_prefix)) == true
    val hasMore = s.said.isNotEmpty() || s.activities.isNotEmpty() || s.tags.isNotEmpty() || shot != null
    val mcpLabels = s.activities.filter { it.kind == "mcp" }.map { it.label }.distinct()
    val context = LocalContext.current
    val target = s.targetName?.takeIf { it.isNotBlank() }
    val detail = s.detail?.takeIf { it.isNotBlank() }
    val appName = remember(detail) { detail?.let { packageLabel(context, it) } }
    val action = if (mcpLabels.isNotEmpty()) mcpLabels.joinToString(" · ")
        else RunTimelineViewModel.actionLabel(s.tool, target, detail, appName)
            .ifEmpty { s.activities.firstOrNull()?.let { listOfNotNull(it.label, it.target).joinToString(" · ") }.orEmpty() }
    val title = action.ifBlank { s.result.orEmpty() }
    val showResult = s.result != null && s.result != title
    StepItem(
        if (failed) StepState.Failed else StepState.Done, first, last,
        Modifier.then(if (hasMore) Modifier.clickable { open = !open } else Modifier),
        dotY = 20.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(end = 16.dp, top = 11.dp, bottom = 11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(DesignR.string.step_number, s.step), style = EzerType.Label, color = c.ink3)
                Text(
                    title, Modifier.weight(1f).padding(start = 8.dp),
                    style = EzerType.Body, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (showResult) s.result?.let { result ->
                    val (bg, fg) = when {
                        failed -> c.badSoft to c.bad
                        result == stringResource(PlatformR.string.result_effective) -> c.okSoft to c.ok
                        else -> c.neutralSoft to c.ink2
                    }
                    Text(
                        result, Modifier.padding(start = 8.dp).widthIn(max = 120.dp).background(bg, EzerShapes.Pill).padding(horizontal = 8.dp, vertical = 2.dp),
                        style = EzerType.Hint, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (hasMore) Icon(EzerIcons.Chevron, null, Modifier.size(16.dp).padding(start = 2.dp), tint = c.ink3)
            }
            Text(RunTimelineViewModel.timingLabel(s.timing), Modifier.padding(top = 2.dp), style = EzerType.Hint, color = c.ink3)
            if (open && hasMore) {
                if (s.said.isNotEmpty()) {
                    MarkdownText(s.said, EzerType.Caption.copy(color = c.ink2), Modifier.padding(top = 9.dp))
                }
                s.activities.forEach { a ->
                    val action = if (a.count > 1) trPlural(R.plurals.timeline_viewed_times, a.count) else a.label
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
    val shape = EzerShapes.Chip
    image?.let {
        Image(
            it, stringResource(R.string.timeline_step_screen, step),
            Modifier.padding(top = 8.dp).widthIn(max = 220.dp).clip(shape).background(EzerTheme.colors.fill, shape),
            contentScale = ContentScale.FillWidth,
        )
    }
}
