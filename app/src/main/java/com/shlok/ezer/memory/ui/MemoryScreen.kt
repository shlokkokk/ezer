package com.shlok.ezer.memory.ui

import androidx.compose.ui.platform.LocalContext
import com.shlok.ezer.R
import com.shlok.ezer.i18n.tr
import androidx.compose.ui.res.stringResource
import com.shlok.ezer.ui.components.keepsKeyboard
import com.shlok.ezer.ui.components.KeyboardDismissArea
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerNoticeDialog
import com.shlok.ezer.ui.components.EzerTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.learn.knowledge.GuideCatalog
import com.shlok.ezer.core.learn.memory.MemoryKind
import com.shlok.ezer.core.learn.memory.MemoryStore
import com.shlok.ezer.memory.MemoryRuntime
import com.shlok.ezer.ui.components.ActionSheet
import com.shlok.ezer.ui.components.BarIconButton
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.SearchField
import com.shlok.ezer.ui.components.SegmentedControl
import com.shlok.ezer.ui.components.SheetAction
import com.shlok.ezer.ui.components.SubPage
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.shlok.ezer.memory.ui.SkillImportRequest
import com.shlok.ezer.memory.ui.SkillImportScreen
import com.shlok.ezer.memory.ui.SkillsSection

private val MEMORY_KINDS get() = listOf(MemoryKind.fact to tr(R.string.memory_about_you), MemoryKind.preference to tr(R.string.memory_preferences),
    MemoryKind.procedure to tr(R.string.memory_procedures))

@Composable
internal fun rememberMemoryViewModel(runtime: MemoryRuntime): State<MemoryViewModel?> {
    val scope = rememberCoroutineScope()
    val appContext = LocalContext.current.applicationContext
    return produceState<MemoryViewModel?>(null, runtime) {
        value = withContext(Dispatchers.IO) {
            val bundled = GuideCatalog.loadBundled()
            MemoryViewModel(
                runtime.store(), runtime.skills(), scope, runtime.file().brokenNotice,
                onForgotten = { id -> runtime.scope.launch(Dispatchers.IO) { runtime.stripMemory(setOf(id)) } },
                runnableScripts = bundled.runnableScripts(),
                builtinSkillNames = bundled.items.map { it.name }.toSet(),
                onSkillRetired = { com.shlok.ezer.teach.TeachRuntime.orNull(appContext)?.forget(it) },
            )
        }
    }
}

enum class MemoryPart { Memory, Skills }

@Composable
fun MemoryDataScreen(
    vm: MemoryViewModel,
    onBack: () -> Unit,
    part: MemoryPart = MemoryPart.Memory,
    importRequest: SkillImportRequest? = null,
    onTeach: (() -> Unit)? = null,
) {
    when (part) {
        MemoryPart.Memory -> MemoryScreen(vm, onBack)
        MemoryPart.Skills -> SkillsScreen(vm, onBack, importRequest = importRequest, onTeach = onTeach)
    }
}

@Composable
fun MemoryScreen(vm: MemoryViewModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val ui by vm.ui.collectAsState()
    var searching by rememberSaveable { mutableStateOf(false) }
    SubPage(
        stringResource(R.string.memory_memory), onBack,
        right = { BarIconButton(EzerIcons.Search, stringResource(R.string.search), { searching = !searching; if (!searching) vm.search("") }) },
    ) {
        ui.brokenNotice?.let {
            GroupCard { Text(stringResource(R.string.memory_unreadable), Modifier.padding(16.dp), style = EzerType.Caption, color = EzerTheme.colors.warn) }
        }
        if (searching || ui.query.isNotEmpty()) {
            SearchField(ui.query, vm::search, stringResource(R.string.search), Modifier.testTag("memory-search"))
        }
        MemoryEntries(vm, ui, MEMORY_KINDS)
    }
    MemoryMessage(vm, ui.message)
}

@Composable
fun SkillsScreen(
    vm: MemoryViewModel,
    onBack: () -> Unit,
    
    importRequest: SkillImportRequest? = null,
    onTeach: (() -> Unit)? = null,
) {
    var importing by rememberSaveable(importRequest) { mutableStateOf(importRequest != null) }
    BackHandler { if (importing) importing = false else onBack() }
    if (importing) {
        SkillImportScreen(vm, onBack = { importing = false }, request = importRequest)
        return
    }
    val ui by vm.ui.collectAsState()
    SubPage(stringResource(R.string.memory_skills), onBack) {
        SkillsSection(vm, ui.skills, onImport = { importing = true }, onTeach = onTeach)
    }
    MemoryMessage(vm, ui.message)
}

@Composable
internal fun MemoryEntries(
    vm: MemoryViewModel, ui: MemoryUi, kinds: List<Pair<MemoryKind, String>>, allowAdd: Boolean = true, showEmpty: Boolean = true,
) {
    var editing by remember { mutableStateOf<Row?>(null) }
    var acting by remember { mutableStateOf<Row?>(null) }
    var adding by remember { mutableStateOf(false) }

    val shown = ui.rows.filter { r -> kinds.any { it.first == r.kind } }
    if (showEmpty && shown.isEmpty()) {
        GroupLabel("")
        EmptyNote(if (ui.query.isBlank()) stringResource(R.string.memory_empty) else stringResource(R.string.not_found))
    }
    kinds.forEach { (kind, label) ->
        val rows = shown.filter { it.kind == kind }
        if (rows.isNotEmpty()) {
            GroupLabel(label)
            GroupCard {
                rows.forEachIndexed { i, r ->
                    MemoryRow(r, first = i == 0, onClick = { acting = r })
                }
            }
        }
    }
    if (allowAdd) {
        GroupCard(Modifier.padding(top = 8.dp)) {
            ListRow(EzerIcons.Plus, stringResource(R.string.memory_add), first = true, titleColor = EzerTheme.colors.ink, tone = TileTone.Accent, onClick = { adding = true })
        }
    }

    acting?.let { r ->
        ActionSheet(
            r.content,
            listOf(
                SheetAction(stringResource(R.string.edit_it)) { editing = r },
                SheetAction(if (r.pinned) stringResource(R.string.unpin) else stringResource(R.string.pin)) { vm.setPinned(r.id, !r.pinned) },
                SheetAction(stringResource(R.string.confirm_delete), destructive = true) { vm.delete(r.id) },
            ),
            onDismiss = { acting = null },
        )
    }
    editing?.let { r ->
        EditDialog(stringResource(R.string.edit_it), r.content, onDismiss = { editing = null }) { content, kind -> vm.save(r.id, kind, content, r.keywords) }
    }
    if (adding) {
        EditDialog(stringResource(R.string.memory_add), "", onDismiss = { adding = false }, kinds = kinds) { content, kind -> vm.save(null, kind, content, emptyList()) }
    }
}

@Composable
internal fun MemoryMessage(vm: MemoryViewModel, message: String?) {
    message?.let { m ->
        EzerNoticeDialog(m, onDismiss = vm::dismissMessage)
    }
}

@Composable
private fun MemoryRow(r: Row, first: Boolean, onClick: (() -> Unit)?) {
    val subtitle = listOfNotNull(
        (if (r.pinned) stringResource(R.string.memory_pinned_prefix) else "") + r.source,
        r.replaces?.let { stringResource(R.string.memory_was, it) },
    ).joinToString("\n")
    androidx.compose.foundation.layout.Box(Modifier.testTag("memory-row")) {
        ListRow(null, r.content, subtitle, first = first, onClick = onClick)
    }
}

@Composable
internal fun Link(text: String, onClick: () -> Unit) {
    Text(text, Modifier.clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 2.dp), style = EzerType.Hint, fontWeight = FontWeight.Medium, color = EzerTheme.colors.ink)
}

@Composable
private fun EditDialog(
    title: String, content: String, onDismiss: () -> Unit,
    
    kinds: List<Pair<MemoryKind, String>> = emptyList(), onSave: (String, MemoryKind) -> String?,
) {
    var kind by remember { mutableIntStateOf(0) }
    var text by remember { mutableStateOf(content) }
    var problem by remember { mutableStateOf<String?>(null) }
    val length = MemoryStore.storedLength(text)
    val overLength = length > MemoryStore.MAX_CONTENT
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            KeyboardDismissArea { Column {
                if (kinds.size > 1) SegmentedControl(kinds.map { it.second }, kind, { kind = it }, Modifier.padding(bottom = 8.dp), tags = kinds.map { "memory-kind-${it.first.name}" })
                EzerTextField(
                    text, { text = it; problem = null }, Modifier.fillMaxWidth().keepsKeyboard().testTag("memory-content"),
                    label = { Text(stringResource(R.string.memory_content)) },
                    isError = overLength,
                    supportingText = {
                        Text(stringResource(R.string.memory_length, length, MemoryStore.MAX_CONTENT), Modifier.testTag("memory-length"))
                    },
                )
                problem?.let { Text(it, Modifier.padding(top = 6.dp).testTag("memory-problem"), style = EzerType.Hint, color = EzerTheme.colors.bad) }
            } }
        },
        confirmButton = {
            TextButton({
                val reason = onSave(text, kinds.getOrNull(kind)?.first ?: MemoryKind.fact)
                problem = reason
                if (reason == null) onDismiss()
            }, Modifier.testTag("memory-save")) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
