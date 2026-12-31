package com.shlok.ezer.memory.ui

import com.shlok.ezer.ui.components.rememberLeave
import com.shlok.ezer.ui.components.named
import com.shlok.ezer.ui.components.Question
import com.shlok.ezer.ui.components.SubPages
import androidx.compose.ui.platform.LocalContext
import com.shlok.ezer.ui.components.keepsKeyboard
import com.shlok.ezer.ui.components.KeyboardDismissArea
import androidx.activity.compose.BackHandler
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.memory.MemoryKind
import com.shlok.ezer.core.engine.memory.MemoryStore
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
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.memory
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.platform

private val MEMORY_KINDS get() = listOf(MemoryKind.fact to S.memory.aboutYou, MemoryKind.preference to S.memory.preferences,
    MemoryKind.procedure to S.memory.procedures)

@Composable
fun rememberMemoryViewModel(runtime: MemoryRuntime): State<MemoryViewModel?> {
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
    val ui by vm.ui.collectAsStateWithLifecycle()
    var searching by rememberSaveable { mutableStateOf(false) }
    SubPage(
        S.design.memoryMemory, onBack,
        right = { BarIconButton(EzerIcons.Search, S.design.search, { searching = !searching; if (!searching) vm.search("") }) },
    ) {
        ui.brokenNotice?.let {
            GroupCard { Text(S.memory.unreadable, Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 16.dp), style = EzerType.Caption, color = EzerTheme.colors.warn) }
        }
        if (searching || ui.query.isNotEmpty()) {
            SearchField(ui.query, vm::search, S.design.search, Modifier.testTag("memory-search"))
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
    BackHandler(onBack = onBack)
    val ui by vm.ui.collectAsStateWithLifecycle()
    SubPages("import".takeIf { importing }, onClose = { importing = false }, page = {
        SkillImportScreen(vm, onBack = { importing = false }, request = importRequest)
    }) {
        SubPage(S.design.memorySkills, onBack) {
            SkillsSection(vm, ui.skills, onImport = { importing = true }, onTeach = onTeach)
        }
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
        EmptyNote(if (ui.query.isBlank()) S.memory.empty else S.memory.notFound, icon = EzerIcons.Book)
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
            ListRow(EzerIcons.Plus, S.memory.add, first = true, titleColor = EzerTheme.colors.ink, tone = TileTone.Accent, onClick = { adding = true })
        }
    }

    acting?.let { r ->
        ActionSheet(
            r.content,
            listOf(
                SheetAction(S.memory.editIt) { editing = r },
                SheetAction(if (r.pinned) S.design.unpin else S.design.pin) { vm.setPinned(r.id, !r.pinned) },
                SheetAction(S.platform.confirmDelete, destructive = true,
                    question = Question(S.memory.deleteTitle, S.memory.deleteBody(memory = r.content.named(120)), S.platform.confirmDelete)) { vm.delete(r.id) },
            ),
            onDismiss = { acting = null },
        )
    }
    editing?.let { r ->
        EditDialog(S.memory.editIt, r.content, onDismiss = { editing = null }) { content, kind -> vm.save(r.id, kind, content, r.keywords) }
    }
    if (adding) {
        EditDialog(S.memory.add, "", onDismiss = { adding = false }, kinds = kinds) { content, kind -> vm.save(null, kind, content, emptyList()) }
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
        (if (r.pinned) S.memory.pinnedPrefix else "") + r.source,
        r.replaces?.let { S.memory.was(words = it) },
    ).joinToString("\n")
    androidx.compose.foundation.layout.Box(Modifier.testTag("memory-row")) {
        ListRow(null, r.content, subtitle, first = first, onClick = onClick)
    }
}

@Composable
private fun EditDialog(
    title: String, content: String, onDismiss: () -> Unit,
    
    kinds: List<Pair<MemoryKind, String>> = emptyList(), onSave: (String, MemoryKind) -> String?,
) {
    var kind by remember { mutableIntStateOf(0) }
    var text by remember { mutableStateOf(content) }
    var problem by remember { mutableStateOf<String?>(null) }
    val leave = rememberLeave(text != content, onLeave = onDismiss)
    val length = MemoryStore.storedLength(text)
    val overLength = length > MemoryStore.MAX_CONTENT
    EzerDialog(
        onDismissRequest = leave,
        title = { Text(title) },
        text = {
            KeyboardDismissArea { Column {
                if (kinds.size > 1) SegmentedControl(kinds.map { it.second }, kind, { kind = it }, Modifier.padding(bottom = 8.dp), tags = kinds.map { "memory-kind-${it.first.name}" })
                EzerTextField(
                    text, { text = it; problem = null }, Modifier.fillMaxWidth().keepsKeyboard().testTag("memory-content"),
                    label = { Text(S.memory.content) },
                    isError = overLength,
                    supportingText = {
                        Text(S.memory.length(length = length, most = MemoryStore.MAX_CONTENT), Modifier.testTag("memory-length"))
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
            }, Modifier.testTag("memory-save")) { Text(S.design.save) }
        },
        dismissButton = { TextButton(leave) { Text(S.design.cancel) } },
    )
}
