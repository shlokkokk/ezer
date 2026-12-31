package com.shlok.ezer.export

import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.core.engine.agent.talk.AttachmentLines
import com.shlok.ezer.core.engine.screen.user.UserScreenMessage
import com.shlok.ezer.core.export.ExportBlockId
import com.shlok.ezer.core.export.ExportContent
import com.shlok.ezer.core.export.ExportIds
import com.shlok.ezer.core.engine.export.ExportNames
import com.shlok.ezer.core.engine.export.ExportRedactor
import com.shlok.ezer.core.export.ExportPhase
import com.shlok.ezer.core.export.ExportProgress
import com.shlok.ezer.core.export.ExportSelection
import com.shlok.ezer.core.export.RedactionLevel
import com.shlok.ezer.platform.findActivity
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.tools
import com.shlok.ezer.ui.components.ActivitySizedDialog
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.CapabilityTag
import com.shlok.ezer.ui.components.DrawnCheck
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.NoticeBanner
import com.shlok.ezer.ui.components.SegmentedControl
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerRadius
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val EXPORT_FORMATS = listOf("markdown", "json", "html", "pdf")
private val MonoPreviewStyle = EzerType.Hint.copy(fontFamily = FontFamily.Monospace)

private data class ExportCandidate(val id: ExportBlockId, val title: String, val preview: String)

private data class ExportSnapshot(
    val source: ConversationExportSource,
    val candidates: List<ExportCandidate>,
    val fileAssets: Boolean,
    val screenAssets: Boolean,
)

private data class ExportRequest(
    val source: ConversationExportSource,
    val selection: ExportSelection,
    val content: ExportContent,
    val format: String,
    val bundle: Boolean,
)

@Composable
fun ExportConversationDialog(
    conversationId: String,
    title: String,
    onDismiss: () -> Unit,
    plainText: (String) -> String,
) {
    fun preview(text: String): String = plainText(text).replace('\n', ' ').trim().take(120)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val handler = remember { Handler(Looper.getMainLooper()) }
    val runtime = remember(context) { ExportRuntime(context) }
    var exportPreview by remember(conversationId) { mutableStateOf<ExportSnapshot?>(null) }
    var pending by remember(conversationId) { mutableStateOf<ExportRequest?>(null) }
    var selected by remember { mutableStateOf<Set<ExportBlockId>>(emptySet()) }
    var format by remember { mutableStateOf("markdown") }
    var toolSteps by remember { mutableStateOf(false) }
    var attachments by remember { mutableStateOf(true) }
    var screens by remember { mutableStateOf(true) }
    var timestamps by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(false) }
    var pii by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<ExportProgress?>(null) }
    var outcome by remember { mutableStateOf<ExportOutcome?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var previewing by remember { mutableStateOf(false) }
    var previewJob by remember { mutableStateOf<Job?>(null) }
    var previewResult by remember { mutableStateOf<ExportPreview?>(null) }

    val resources = androidx.compose.ui.platform.LocalResources.current
    LaunchedEffect(conversationId) {
        val records = withContext(Dispatchers.IO) { ConversationStore.shared(context).records(conversationId) }
        var files = false
        var screens = false
        records.forEach { (turn, shared) ->
            if (shared.isNotEmpty() || AttachmentLines.parse(turn.userText).files.isNotEmpty()) files = true
            if (UserScreenMessage.has(turn.userText)) screens = true
            turn.steers.forEach { steer ->
                if (AttachmentLines.parse(steer).files.isNotEmpty()) files = true
                if (UserScreenMessage.has(steer)) screens = true
            }
        }
        val list = buildList {
            records.forEachIndexed { index, (turn, _) ->
                add(ExportCandidate(ExportIds.user(index), S.tools.exportLabelUser, preview(turn.userText)))
                turn.steers.forEachIndexed { i, steer ->
                    add(ExportCandidate(ExportIds.steer(index, i), S.tools.exportLabelSteer, preview(steer)))
                }
                add(ExportCandidate(ExportIds.answer(index), S.tools.exportLabelEzer, preview(turn.outcome)))
            }
        }
        exportPreview = ExportSnapshot(ConversationExportSource(context, conversationId, records), list, files, screens)
        selected = list.map { it.id }.toSet()
    }

    val all = exportPreview?.candidates.orEmpty()
    val pdf = format == "pdf"
    val bundle = !pdf && exportPreview?.let { (attachments && it.fileAssets) || (screens && it.screenAssets) } == true

    fun request(): ExportRequest? {
        val source = exportPreview?.source ?: return null
        return ExportRequest(
            source = source,
            selection = ExportSelection(conversationId, selected, allSelected = selected.size == all.size),
            content = ExportContent(
                includeToolSteps = toolSteps,
                includeAttachments = attachments,
                includeScreens = screens,
                includeTimestamps = timestamps,
                includeModel = model,
                redaction = if (pii) RedactionLevel.SecretsAndPii else RedactionLevel.Secrets,
            ),
            format = if (pdf) "html" else format,
            bundle = bundle,
        )
    }

    fun start(uri: Uri?) {
        val request = pending
        pending = null
        if (uri == null || request == null) return
        running = true
        failure = null
        outcome = null
        progress = null
        job = scope.launch {
            try {
                val result = runtime.export(
                    source = request.source,
                    title = title,
                    selection = request.selection,
                    content = request.content,
                    formatId = request.format,
                    destination = uri,
                    bundle = request.bundle,
                ) { p -> handler.post { progress = p } }
                outcome = result
            } catch (e: CancellationException) {
            } catch (e: Exception) {
                failure = e.message ?: e.javaClass.simpleName
            } finally {
                running = false
                job = null
            }
        }
    }

    fun startPreview() {
        if (running || previewing || pending != null) return
        val request = request() ?: return
        (previewResult as? ExportPreview.Html)?.release()
        previewResult = null
        previewing = true
        failure = null
        progress = null
        previewJob = scope.launch {
            try {
                previewResult = runtime.preview(
                    source = request.source,
                    title = title,
                    selection = request.selection,
                    content = request.content,
                    formatId = request.format,
                ) { p -> handler.post { progress = p } }
            } catch (e: CancellationException) {
            } catch (e: Exception) {
                failure = e.message ?: e.javaClass.simpleName
            } finally {
                previewing = false
                previewJob = null
            }
        }
    }

    fun dismiss() {
        if (running) return
        previewJob?.cancel()
        (previewResult as? ExportPreview.Html)?.release()
        previewResult = null
        onDismiss()
    }

    val md = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown"), ::start)
    val json = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json"), ::start)
    val html = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html"), ::start)
    val zip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip"), ::start)
    val suggested = suggestedName(title, bundle, format, S.tools.exportFilenameFallback, pii)
    val c = EzerTheme.colors
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val maxBodyHeight = minOf(screenHeight * 0.56f, screenHeight - 320.dp).coerceIn(160.dp, 500.dp)
    val canExport = selected.isNotEmpty() && all.isNotEmpty() && pending == null
    val finished = outcome != null || failure != null

    fun printPdf() {
        val request = request() ?: return
        val activity = context.findActivity() ?: return
        val jobName = suggested.substringBeforeLast('.')
        running = true
        failure = null
        progress = null
        job = scope.launch {
            try {
                val staged = runtime.preview(
                    source = request.source,
                    title = title,
                    selection = request.selection,
                    content = request.content,
                    formatId = request.format,
                ) { p -> handler.post { progress = p } }
                if (staged is ExportPreview.Html) {
                    ExportPdf.print(activity, staged, jobName)
                    running = false
                    job = null
                    onDismiss()
                    return@launch
                }
            } catch (e: CancellationException) {
            } catch (e: Exception) {
                failure = e.message ?: e.javaClass.simpleName
            }
            running = false
            job = null
        }
    }

    fun launchExport() {
        if (pdf) return printPdf()
        pending = request()
        when {
            pending == null -> Unit
            bundle -> zip.launch(suggested)
            format == "json" -> json.launch(suggested)
            format == "html" -> html.launch(suggested)
            else -> md.launch(suggested)
        }
    }

    EzerDialog(
        onDismissRequest = ::dismiss,
        modifier = Modifier.safeDrawingPadding(),
        title = { Text(S.tools.exportTitle) },
        text = {
            when {
                running -> {
                    Row(
                        Modifier.fillMaxWidth().background(c.fill, EzerShapes.Card).padding(horizontal = 14.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = c.accent, trackColor = c.hair)
                        Text(progressText(progress), style = EzerType.Body, color = c.ink)
                    }
                }
                outcome != null -> {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            Modifier.fillMaxWidth().background(c.okSoft, EzerShapes.Card).padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            DrawnCheck(c.ok, Modifier.size(18.dp))
                            Text(S.tools.exportDone, style = EzerType.BodyStrong, color = c.ok)
                        }
                        outcome?.takeIf { it.warnings.isNotEmpty() }?.let {
                            NoticeBanner(S.tools.exportWarnings(count = it.warnings.size), tone = TileTone.Warn)
                        }
                    }
                }
                failure != null -> {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                        NoticeBanner(S.tools.exportFailed(reason = failure.orEmpty()))
                    }
                }
                else -> {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = maxBodyHeight).testTag("export-config-list")) {
                        item(key = "format") {
                            Text(S.tools.exportFormat, style = EzerType.Label, color = c.ink3)
                            Spacer(Modifier.height(6.dp))
                            SegmentedControl(
                                options = EXPORT_FORMATS.map { exportFormatLabel(it) },
                                selected = EXPORT_FORMATS.indexOf(format).coerceAtLeast(0),
                                onSelect = { format = EXPORT_FORMATS[it] },
                                tags = listOf("export-format-markdown", "export-format-json", "export-format-html", "export-format-pdf"),
                            )
                            if (pdf) {
                                Spacer(Modifier.height(6.dp))
                                Text(S.tools.exportPdfNote, Modifier.testTag("export-pdf-note"), style = EzerType.Hint, color = c.ink3)
                            }
                        }
                        item(key = "options") {
                            Spacer(Modifier.height(14.dp))
                            Column(Modifier.fillMaxWidth().clip(EzerShapes.Card).background(c.fill)) {
                                ListRow(null, S.tools.exportIncludeToolSteps, first = true) { EzerSwitch(toolSteps, { toolSteps = it }) }
                                ListRow(null, S.tools.exportIncludeAttachments, first = false) { EzerSwitch(attachments, { attachments = it }) }
                                ListRow(null, S.tools.exportIncludeScreens, first = false) { EzerSwitch(screens, { screens = it }) }
                                ListRow(null, S.tools.exportIncludeTimestamps, first = false) { EzerSwitch(timestamps, { timestamps = it }) }
                                ListRow(null, S.tools.exportIncludeModel, first = false) { EzerSwitch(model, { model = it }) }
                                ListRow(null, S.tools.exportRedactPii, first = false) { EzerSwitch(pii, { pii = it }) }
                            }
                            if (bundle) {
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    Modifier.fillMaxWidth().background(c.accentSoft, EzerShapes.Chip).padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(EzerIcons.Info, null, Modifier.size(16.dp), tint = c.accent)
                                    Text(S.tools.exportBundleNote, style = EzerType.Hint, color = c.ink2)
                                }
                            }
                        }
                        item(key = "messages-header") {
                            Spacer(Modifier.height(14.dp))
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(S.tools.exportMessages, style = EzerType.Label, color = c.ink3)
                                    if (all.isNotEmpty()) {
                                        Text(S.tools.exportSelectedCount(selected = selected.size, total = all.size), style = EzerType.Hint, color = c.ink3)
                                    }
                                }
                                if (all.isNotEmpty()) {
                                    Box(
                                        Modifier.clip(EzerShapes.Chip)
                                            .clickable(role = Role.Button) {
                                                selected = if (selected.size == all.size) emptySet() else all.map { it.id }.toSet()
                                            }
                                            .heightIn(min = 36.dp)
                                            .padding(horizontal = 10.dp, vertical = 6.dp)
                                            .testTag("export-select-all"),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            S.tools.exportSelectAll,
                                            style = EzerType.Caption.copy(fontWeight = FontWeight.SemiBold),
                                            color = c.accent,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                        when {
                            exportPreview == null -> item(key = "loading") {
                                Row(
                                    Modifier.fillMaxWidth().background(c.fill, EzerShapes.Card).padding(horizontal = 12.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = c.accent, trackColor = c.hair)
                                    Text(S.tools.exportPreparing, style = EzerType.Caption, color = c.ink2)
                                }
                            }
                            all.isEmpty() -> item(key = "empty") {
                                Box(
                                    Modifier.fillMaxWidth().background(c.fill, EzerShapes.Card).padding(horizontal = 14.dp, vertical = 16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(S.tools.exportNoMessages, style = EzerType.Body, color = c.ink3)
                                }
                            }
                            else -> itemsIndexed(all, key = { _, item -> item.id.value }) { index, item ->
                                ExportMessageRow(
                                    item = item,
                                    selected = item.id in selected,
                                    first = index == 0,
                                    last = index == all.lastIndex,
                                    onToggle = { selected = toggle(selected, item.id) },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (finished) {
                TextButton(onClick = ::dismiss) { Text(S.tools.exportClose) }
            } else if (running) {
                TextButton(onClick = { job?.cancel() }) {
                    Text(S.tools.exportCancel)
                }
            }
        },
        actions = when {
            finished || running -> null
            previewing -> {
                {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            Modifier.fillMaxWidth().background(c.fill, EzerShapes.Card).padding(horizontal = 14.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = c.accent, trackColor = c.hair)
                            Text(progressText(progress), style = EzerType.Body, color = c.ink)
                        }
                        EzerButton(
                            text = S.tools.exportCancel,
                            onClick = { previewJob?.cancel() },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag("export-preview-cancel"),
                            kind = ButtonKind.Tonal,
                            size = ButtonSize.Medium,
                            maxLines = 2,
                        )
                    }
                }
            }
            else -> {
                {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            EzerButton(
                                text = S.tools.exportPreview,
                                onClick = ::startPreview,
                                modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 44.dp).testTag("export-preview"),
                                kind = ButtonKind.Tonal,
                                size = ButtonSize.Medium,
                                enabled = canExport,
                                maxLines = 2,
                            )
                            EzerButton(
                                text = S.tools.exportButton,
                                onClick = ::launchExport,
                                modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 44.dp).testTag("export-confirm"),
                                kind = ButtonKind.Primary,
                                size = ButtonSize.Medium,
                                enabled = canExport,
                                maxLines = 2,
                            )
                        }
                        Box(
                            Modifier.fillMaxWidth()
                                .clip(EzerShapes.Chip)
                                .clickable(role = Role.Button, onClick = ::dismiss)
                                .heightIn(min = 40.dp)
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                                .testTag("export-cancel"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                S.tools.exportCancel,
                                style = EzerType.Body,
                                color = c.ink2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        properties = DialogProperties(
            decorFitsSystemWindows = false,
            dismissOnBackPress = !running,
            dismissOnClickOutside = !running,
        ),
    )

    previewResult?.let { result ->
        ExportPreviewDialog(result, format) { previewResult = null }
    }
    DisposableEffect(previewResult) {
        val current = previewResult
        onDispose {
            (current as? ExportPreview.Html)?.release()
        }
    }
}

@Composable
internal fun exportFormatLabel(id: String): String = (when (id) {
        "json" -> S.tools.exportFormatJson
        "html" -> S.tools.exportFormatHtml
        "pdf" -> S.tools.exportFormatPdf
        else -> S.tools.exportFormatMarkdown
    })

@Composable
internal fun ExportPreviewDialog(
    preview: ExportPreview,
    formatId: String = when (preview) {
        is ExportPreview.Html -> "html"
        is ExportPreview.Text -> preview.formatId
    },
    onDismiss: () -> Unit,
) {
    val c = EzerTheme.colors
    val formatLabel = exportFormatLabel(formatId)
    ActivitySizedDialog(onDismiss = onDismiss, dismissOnClickOutside = false) { safeArea ->
        Column(Modifier.fillMaxSize().background(c.bg).then(safeArea)) {
            Row(
                Modifier.fillMaxWidth()
                    .heightIn(min = EzerSize.TopBar)
                    .padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        S.tools.exportPreview,
                        modifier = Modifier.weight(1f, fill = false),
                        style = EzerType.Title,
                        color = c.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    CapabilityTag(formatLabel)
                }
                EzerButton(
                    text = S.tools.exportClose,
                    onClick = onDismiss,
                    modifier = Modifier.minimumInteractiveComponentSize().testTag("export-preview-close"),
                    kind = ButtonKind.Tonal,
                    size = ButtonSize.Small,
                    maxLines = 2,
                )
            }
            Hairline(start = 0.dp)
            val hasWarnings = preview.warnings.isNotEmpty()
            val isTruncated = preview is ExportPreview.Text && preview.truncated
            if (hasWarnings) {
                Row(
                    Modifier.fillMaxWidth()
                        .padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, top = 8.dp, bottom = if (isTruncated) 0.dp else 4.dp)
                        .background(c.warnSoft, EzerShapes.Chip)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(EzerIcons.Exclaim, null, Modifier.size(16.dp), tint = c.warn)
                    Text(
                        S.tools.exportWarnings(count = preview.warnings.size),
                        style = EzerType.Caption,
                        color = c.warn,
                    )
                }
            }
            if (isTruncated) {
                Row(
                    Modifier.fillMaxWidth()
                        .padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, top = 8.dp, bottom = 4.dp)
                        .background(c.fill, EzerShapes.Chip)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(EzerIcons.Info, null, Modifier.size(16.dp), tint = c.ink2)
                    Text(
                        S.tools.exportPreviewTruncated,
                        style = EzerType.Caption,
                        color = c.ink2,
                    )
                }
            }
            when (preview) {
                is ExportPreview.Text -> SelectionContainer(Modifier.weight(1f).fillMaxWidth()) {
                    val chunks = remember(preview.text) {
                        preview.text.lineSequence().chunked(200).map { it.joinToString("\n") }.toList()
                    }
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = EzerTheme.rowInset, vertical = 12.dp),
                    ) {
                        items(chunks) { chunk ->
                            Text(chunk, style = MonoPreviewStyle, color = c.ink)
                        }
                    }
                }
                is ExportPreview.Html -> HtmlPreview(preview, Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ExportMessageRow(
    item: ExportCandidate,
    selected: Boolean,
    first: Boolean,
    last: Boolean,
    onToggle: () -> Unit,
) {
    val c = EzerTheme.colors
    val shape = when {
        first && last -> EzerShapes.Card
        first -> RoundedCornerShape(topStart = EzerRadius.Card, topEnd = EzerRadius.Card)
        last -> RoundedCornerShape(bottomStart = EzerRadius.Card, bottomEnd = EzerRadius.Card)
        else -> RectangleShape
    }
    Column(Modifier.fillMaxWidth().clip(shape).background(c.fill)) {
        if (!first) Hairline(start = 42.dp)
        Row(
            Modifier.fillMaxWidth()
                .toggleable(value = selected, role = Role.Checkbox, onValueChange = { onToggle() })
                .heightIn(min = 48.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ExportCheckMark(selected)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    item.title,
                    style = EzerType.Label,
                    color = if (selected) c.ink else c.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.preview.isNotBlank()) {
                    Text(
                        item.preview,
                        style = EzerType.Caption,
                        color = if (selected) c.ink2 else c.ink3,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ExportCheckMark(selected: Boolean) {
    val c = EzerTheme.colors
    Box(
        Modifier.size(20.dp)
            .clip(CircleShape)
            .then(
                if (selected) Modifier.background(c.accent)
                else Modifier.border(1.5.dp, c.ink3, CircleShape),
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(EzerIcons.Check, null, Modifier.size(13.dp), tint = c.onAccent)
    }
}

private fun toggle(selected: Set<ExportBlockId>, id: ExportBlockId): Set<ExportBlockId> =
    if (id in selected) selected - id else selected + id

@Composable
private fun progressText(progress: ExportProgress?): String = when (progress?.phase) {
    ExportPhase.Preparing -> S.tools.exportPreparing
    ExportPhase.Rendering -> S.tools.exportRendering
    ExportPhase.Packaging -> S.tools.exportPackaging
    ExportPhase.Delivering -> S.tools.exportDelivering
    null -> S.tools.exportPreparing
}


private fun suggestedName(title: String, bundle: Boolean, format: String, fallback: String, pii: Boolean): String {
    val level = if (pii) RedactionLevel.SecretsAndPii else RedactionLevel.Secrets
    // Once more after cleaning: a key with an invisible sign inside is only a key once that sign is gone.
    val clean = ExportNames.safeFileName(ExportRedactor.apply(title.ifBlank { fallback }, level), fallback)
    val base = ExportNames.safeFileName(ExportRedactor.apply(clean, level), fallback)
    val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
    val ext = if (bundle) "zip" else when (format) {
        "json" -> "json"
        "html" -> "html"
        "pdf" -> "pdf"
        else -> "md"
    }
    return ExportNames.fit("$base-$stamp.$ext")
}
