package com.shlok.ezer.memory.ui

import com.shlok.ezer.ui.components.fieldName
import android.content.Context
import com.shlok.ezer.ui.components.LoadingNote
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.engine.skills.ImportCandidate
import com.shlok.ezer.core.engine.skills.SkillOrigin
import com.shlok.ezer.memory.ui.MemoryViewModel
import com.shlok.ezer.memory.SkillImportFlow
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.KeyboardDismissArea
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerTextField
import com.shlok.ezer.ui.components.RowActions
import com.shlok.ezer.ui.components.SearchField
import com.shlok.ezer.ui.components.SubPage
import com.shlok.ezer.ui.components.keepsKeyboard
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.memory
import com.shlok.ezer.strings.design

data class SkillImportRequest(val text: String? = null, val fileName: String? = null, val bytes: ByteArray? = null)

@Composable
internal fun SkillImportScreen(
    vm: MemoryViewModel,
    onBack: () -> Unit,
    title: String = S.memory.skillsImport,
    request: SkillImportRequest? = null,
    autoSource: String? = null,
    autoKind: String? = null,
    header: (@Composable () -> Unit)? = null,
) {
    val flow = vm.importFlow ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var input by rememberSaveable { mutableStateOf(request?.text.orEmpty()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var loaded by remember(autoSource) { mutableStateOf<SkillImportFlow.Loaded?>(null) }
    var selected by remember(loaded) { mutableStateOf(loaded?.candidates.orEmpty().filter { it.blocked == null && loaded!!.candidates.size <= 10 }.map { it.name }.toSet()) }
    var previewing by remember(loaded) { mutableStateOf(loaded?.candidates?.singleOrNull()) }
    var query by remember(loaded) { mutableStateOf("") }

    fun run(load: () -> SkillImportFlow.Loaded) {
        loading = true; error = null
        scope.launch {
            try {
                val l = withContext(Dispatchers.IO) { load() }
                if (l.candidates.isEmpty()) error = S.memory.skillImportNone else loaded = l
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                error = S.memory.skillImportUnsupported
            } catch (e: IOException) {
                error = S.memory.skillImportFailed(reason = e.message ?: e.javaClass.simpleName)
            } finally {
                loading = false
            }
        }
    }

    fun add(list: List<ImportCandidate>) {
        val l = loaded ?: return
        scope.launch {
            val names = withContext(Dispatchers.IO) { flow.add(list, l.origin) }
            vm.importedSkills(names.size)
            onBack()
        }
    }

    LaunchedEffect(autoSource, request) {
        when {
            autoSource != null -> run { flow.load(autoSource, autoKind) }
            request?.bytes != null -> run { flow.loadBytes(request.fileName ?: "SKILL.md", request.bytes, SkillOrigin.KIND_SHARE) }
        }
    }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) run { SkillImportFlow.readUri(context, uri).let { (name, bytes) -> flow.loadBytes(name, bytes, SkillOrigin.KIND_FILE) } }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) run { SkillImportFlow.readTree(context, uri).let { (name, files) -> flow.loadFolder(name, files) } }
    }

    val l = loaded
    val p = previewing
    val back: () -> Unit = {
        when {
            p != null && (l?.candidates?.size ?: 0) > 1 -> previewing = null
            l != null && autoSource == null -> loaded = null
            else -> onBack()
        }
    }
    BackHandler(onBack = back)

    SubPage(p?.display ?: title, back) {
        header?.invoke()
        when {
            p != null && l != null -> Preview(flow, l.origin, p, onAdd = { add(listOf(p)) }, onRewrite = { rewrite(context, p); onBack() }, onCancel = back)
            l != null -> {
                GroupLabel(S.memory.skillImportFound(count = l.candidates.size))
                if (l.candidates.size > 8) SearchField(query, { query = it }, S.design.search)
                val q = query.trim()
                val matches = l.candidates.filter { q.isEmpty() || it.display.contains(q, true) || it.name.contains(q, true) || it.meta.description.contains(q, true) }
                GroupCard {
                    matches.take(300).forEachIndexed { i, c ->
                        val notes = listOfNotNull(
                            c.blocked?.let(::blockedLabel),
                            S.memory.skillImportNonstandard.takeIf { !c.standard },
                            c.warnings.takeIf { it.isNotEmpty() }?.joinToString(" · ", transform = ::warningLabel),
                        ).joinToString(" · ").ifEmpty { null }
                        ListRow(null, c.display, c.meta.description.take(160).ifEmpty { null }, first = i == 0, detail = notes,
                            detailColor = if (c.blocked != null || "sensitive" in c.warnings) EzerTheme.colors.warn else EzerTheme.colors.ink3,
                            onClick = { previewing = c }, modifier = Modifier.testTag("import-candidate")) {
                            Checkbox(c.name in selected, { on -> selected = if (on) selected + c.name else selected - c.name }, enabled = c.blocked == null)
                        }
                    }
                }
                RowActions(Modifier.padding(top = 12.dp)) {
                    EzerButton(S.memory.skillImportAddSelected(count = selected.size),
                        { add(l.candidates.filter { it.name in selected }) }, enabled = selected.isNotEmpty())
                }
            }
            else -> {
                if (autoSource == null) {
                    KeyboardDismissArea {
                        Column {
                            Text(S.memory.skillImportHint, Modifier.padding(horizontal = 4.dp, vertical = 8.dp), style = EzerType.Hint, color = EzerTheme.colors.ink3)
                            EzerTextField(input, { input = it; error = null },
                                Modifier.fillMaxWidth().heightIn(min = 160.dp).keepsKeyboard().fieldName(S.memory.skillImportHint).testTag("skill-import"))
                        }
                    }
                    RowActions(Modifier.padding(top = 12.dp)) {
                        EzerButton(S.memory.skillImportRead, { run { flow.load(input) } }, enabled = input.isNotBlank() && !loading, size = ButtonSize.Small)
                        EzerButton(S.memory.skillImportPickFile, { pickFile.launch(arrayOf("*/*")) }, kind = ButtonKind.Tonal, size = ButtonSize.Small, enabled = !loading)
                        EzerButton(S.memory.skillImportPickFolder, { pickFolder.launch(null) }, kind = ButtonKind.Tonal, size = ButtonSize.Small, enabled = !loading)
                    }
                }
                if (loading) LoadingNote()
                error?.let { e ->
                    Text(e, Modifier.padding(horizontal = 4.dp, vertical = 8.dp), style = EzerType.Hint, color = EzerTheme.colors.bad)
                    if (autoSource != null) RowActions { EzerButton(S.design.retry, { run { flow.load(autoSource, autoKind) } }) }
                }
            }
        }
    }
}

@Composable
private fun Preview(flow: SkillImportFlow, origin: SkillOrigin, c: ImportCandidate, onAdd: () -> Unit, onRewrite: () -> Unit, onCancel: () -> Unit) {
    val installs = remember(c) { flow.installs(c) }
    GroupCard {
        if (c.meta.description.isNotBlank()) Text(c.meta.description, Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 16.dp), style = EzerType.Caption, color = EzerTheme.colors.ink2)
        ListRow(null, S.memory.skillImportSource, origin.copy(path = c.path).label(), first = c.meta.description.isBlank())
        c.meta.license?.let { ListRow(null, S.memory.skillImportLicense, it.take(200)) }
        c.meta.compatibility?.let { ListRow(null, S.memory.skillImportRequires, it.take(300)) }
        if (c.files.isNotEmpty()) ListRow(null, S.memory.skillImportFiles,
            (listOf("SKILL.md") + c.files.keys.sorted()).let { f -> f.take(20).joinToString("\n") + if (f.size > 20) "\n… (${f.size})" else "" })
        if (installs.isNotEmpty()) ListRow(null, S.memory.skillImportInstalls, installs.joinToString(", "))
        if (c.mcp.isNotEmpty()) ListRow(null, S.memory.skillImportMcp, c.mcp.joinToString(", "))
        if (c.fixes.isNotEmpty()) ListRow(null, S.memory.skillImportFixes, c.fixes.joinToString("\n", transform = ::fixLabel))
        if (c.warnings.isNotEmpty()) ListRow(null, S.memory.skillImportWarnings, c.warnings.joinToString("\n", transform = ::warningLabel),
            detailColor = EzerTheme.colors.warn)
        c.blocked?.let { ListRow(null, S.memory.skillImportBlocked, blockedLabel(it), titleColor = EzerTheme.colors.bad) }
    }
    RowActions(Modifier.padding(top = 12.dp)) {
        EzerButton(S.memory.skillImportAdd, onAdd, enabled = c.blocked == null, size = ButtonSize.Small)
        EzerButton(S.memory.skillImportRewrite, onRewrite, kind = ButtonKind.Tonal, size = ButtonSize.Small)
        EzerButton(S.design.cancel, onCancel, kind = ButtonKind.Tonal, size = ButtonSize.Small)
    }
    GroupCard(Modifier.padding(top = 12.dp)) {
        Column(Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 8.dp)) { SkillReadingView(c.meta.body.ifBlank { c.markdown }) }
    }
}

private fun rewrite(context: Context, c: ImportCandidate) {
    val text = S.memory.skillRewritePrompt(skill = c.markdown.take(90_000))
    val target = (context.applicationContext as com.shlok.ezer.contracts.AppLaunchPort.Owner)
        .appLaunchPort.openConversationIntent(null).component
    context.startActivity(Intent(Intent.ACTION_SEND).setComponent(target)
        .setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
}

internal fun fixLabel(code: String): String = when (code) {
    "line_endings" -> S.memory.skillFixLineEndings
    "skill_file_renamed" -> S.memory.skillFixSkillFileRenamed
    "name_from_path" -> S.memory.skillFixNameFromPath
    "name_normalized" -> S.memory.skillFixNameNormalized
    "no_header" -> S.memory.skillFixNoHeader
    "yaml_lenient" -> S.memory.skillFixYamlLenient
    "field_alias" -> S.memory.skillFixFieldAlias
    "description_from_body" -> S.memory.skillFixDescriptionFromBody
    "when_to_use_joined" -> S.memory.skillFixWhenToUseJoined
    "cursor_rule" -> S.memory.skillFixCursorRule
    "claude_command" -> S.memory.skillFixClaudeCommand
    "claude_agent" -> S.memory.skillFixClaudeAgent
    "readme_main" -> S.memory.skillFixReadmeMain
    "single_markdown" -> S.memory.skillFixSingleMarkdown
    "codex_metadata" -> S.memory.skillFixCodexMetadata
    "name_deduplicated" -> S.memory.skillFixNameDeduplicated
    else -> code
}

internal fun warningLabel(code: String): String = when (code) {
    "description_long" -> S.memory.skillWarnDescriptionLong
    "body_long" -> S.memory.skillWarnBodyLong
    "sensitive" -> S.memory.skillWarnSensitive
    "needs_mcp" -> S.memory.skillWarnNeedsMcp
    else -> code
}

private fun blockedLabel(code: String): String = when (code) {
    "empty" -> S.memory.skillBlockedEmpty
    "too_large" -> S.memory.skillBlockedTooLarge
    "too_many_files" -> S.memory.skillBlockedTooManyFiles
    else -> code
}
