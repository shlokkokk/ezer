package com.shlok.ezer.calls.ui

import com.shlok.ezer.ui.components.ErrorNote
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.LoadingNote
import com.shlok.ezer.ui.components.rememberLeave
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.shlok.ezer.calls.CallScenes
import com.shlok.ezer.calls.templates.CallTemplate
import com.shlok.ezer.calls.templates.CallTemplateStore
import com.shlok.ezer.core.calls.PhoneCallScene
import com.shlok.ezer.ui.components.*
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.calls

internal fun templateNumberLabel(t: CallTemplate): String =
    if (t.number.isBlank()) "" else listOf(t.contact, "\u2066${t.number}\u2069").filter { it.isNotBlank() }.joinToString(" ")

@Composable
internal fun sceneLabel(scene: PhoneCallScene?): String =
    (scene?.let(CallScenes::label) ?: S.calls.callSceneNone)

@Composable
internal fun CallTemplatePickerRow(store: CallTemplateStore, draft: CallTaskDraft, enabled: Boolean, onManage: () -> Unit) {
    val templates by store.items.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    var replacing by remember { mutableStateOf<CallTemplate?>(null) }
    LaunchedEffect(store) { withContext(Dispatchers.IO) { store.load() } }
    fun pick(t: CallTemplate) {
        if (draft.wouldReplaceTask(t) || draft.templateNumberConflict(t)) replacing = t else draft.useTemplate(t)
    }
    val scene = draft.sceneKind
    ListRow(
        EzerIcons.ListChecks, S.calls.taskTemplate,
        detail = if (scene == null) (if (templates.isEmpty()) S.calls.taskTemplateNew else S.calls.taskTemplatePick) else null,
        onClick = { if (templates.isEmpty()) onManage() else picking = true }.takeIf { enabled },
        modifier = Modifier.testTag("call-task-template"),
    ) {
        if (scene != null) StatusPill(sceneLabel(scene), PillTone.Accent)
        RowChevron()
    }
    if (picking) {
        val noneLabel = S.calls.taskTemplateClearScene
        val manageLabel = S.calls.taskTemplateManage
        val sceneNames = PhoneCallScene.entries.associateWith { CallScenes.label(it) }
        ActionSheet(
            S.calls.taskTemplateSheet,
            buildList {
                templates.forEach { t ->
                    val parts = listOfNotNull(t.name, t.sceneKind?.let(sceneNames::getValue), templateNumberLabel(t).ifEmpty { null })
                    add(SheetAction(parts.joinToString(" · ")) { pick(t) })
                }
                if (scene != null) add(SheetAction(noneLabel, searchable = false) { draft.scene = "" })
                add(SheetAction(manageLabel, EzerIcons.Gear, searchable = false) { onManage() })
            },
            searchHint = S.calls.taskTemplateSearch,
            onDismiss = { picking = false },
        )
    }
    replacing?.let { t ->
        TemplateReplaceDialog(t, draft, onConfirm = { withNumber -> draft.useTemplate(t, withNumber); replacing = null },
            onDismiss = { replacing = null })
    }
}

@Composable
private fun TemplateReplaceDialog(t: CallTemplate, draft: CallTaskDraft, onConfirm: (Boolean) -> Unit, onDismiss: () -> Unit) {
    val askNumber = draft.templateNumberConflict(t)
    var withNumber by remember(t.id) { mutableStateOf(true) }
    EzerDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("call-template-replace-dialog"),
        title = { Text(S.calls.taskTemplateReplaceTitle(template = t.name)) },
        text = {
            Column {
                if (draft.wouldReplaceTask(t)) Text(S.calls.taskTemplateReplaceBody)
                if (askNumber) Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 8.dp)
                        .toggleable(withNumber, role = Role.Checkbox) { withNumber = it }
                        .testTag("call-template-replace-number"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(withNumber, onCheckedChange = null)
                    Text(S.calls.taskTemplateReplaceNumber(number = templateNumberLabel(t)), Modifier.padding(start = 8.dp))
                }
            }
        },
        confirmButton = {
            TextButton({ onConfirm(if (askNumber) withNumber else draft.number.isBlank()) }, Modifier.testTag("call-template-replace")) {
                Text(S.calls.taskTemplateUse)
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(S.design.cancel) } },
    )
}

@Composable
internal fun CallTemplatesScreen(store: CallTemplateStore, onBack: () -> Unit) {
    val templates by store.items.collectAsStateWithLifecycle()
    val ready by store.ready.collectAsStateWithLifecycle()
    val loadFailed by store.loadFailed.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf<CallTemplate?>(null) }
    var saving by remember { mutableStateOf(false) }
    var editorError by remember { mutableStateOf<String?>(null) }
    val failedLabel = S.calls.callTemplatesSaveFailed
    LaunchedEffect(store) { withContext(Dispatchers.IO) { store.load() } }
    BackHandler { if (draft != null) { if (!saving) draft = null } else onBack() }

    fun run(action: () -> Unit) {
        saving = true
        editorError = null
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching(action).isSuccess }
            saving = false
            if (ok) draft = null else editorError = failedLabel
        }
    }

    PageScaffold(S.calls.callTemplatesTitle, onBack, Modifier.testTag("call-templates").imePadding()) {
        PageIntro(S.calls.callTemplatesIntro)
        if (loadFailed) ErrorNote(S.calls.callTemplatesLoadFailed, onRetry = { scope.launch(Dispatchers.IO) { store.load() } })
        EzerButton(S.calls.callTemplatesAdd, { editorError = null; draft = CallTemplate("", "", "") },
            Modifier.fillMaxWidth().padding(bottom = 12.dp).testTag("call-template-add"),
            enabled = !loadFailed && templates.size < CallTemplateStore.MAX_TEMPLATES)
        when {
            loadFailed || templates.isNotEmpty() -> Unit
            !ready -> LoadingNote()
            else -> EmptyNote(S.calls.callTemplatesEmpty, icon = EzerIcons.Doc)
        }
        if (templates.isNotEmpty()) GroupCard(Modifier.testTag("call-template-list")) {
            templates.forEachIndexed { i, t ->
                key(t.id) {
                    ListRow(null, t.name, t.task.replace('\n', ' '), first = i == 0, titleMaxLines = 1,
                        detail = t.sceneKind?.let { sceneLabel(it) },
                        onClick = { editorError = null; draft = t }, modifier = Modifier.testTag("call-template-${t.id}")) { RowChevron() }
                }
            }
        }
    }

    draft?.let { row ->
        TemplateEditor(row, saving, editorError, onChange = { editorError = null }, onDismiss = { if (!saving) draft = null },
            onSave = { edited -> run { store.save(edited) } },
            onDelete = if (row.id.isBlank()) null else ({ run { store.remove(row.id) } }))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TemplateEditor(
    row: CallTemplate, saving: Boolean, saveError: String?, onChange: () -> Unit,
    onDismiss: () -> Unit, onSave: (CallTemplate) -> Unit, onDelete: (() -> Unit)?,
) {
    val c = EzerTheme.colors
    var name by remember(row) { mutableStateOf(row.name) }
    var task by remember(row) { mutableStateOf(row.task) }
    var scene by remember(row) { mutableStateOf(row.sceneKind) }
    var number by remember(row) { mutableStateOf(row.number) }
    var contact by remember(row) { mutableStateOf(row.contact) }
    var contactNumber by remember(row) { mutableStateOf(row.number) }
    var numberProblem by remember(row) { mutableStateOf<String?>(null) }
    var confirmDelete by remember(row) { mutableStateOf(false) }
    val noPicker = S.calls.pickContactNone
    val pickContact = rememberPhoneContactPicker { picked ->
        when {
            picked == null -> numberProblem = noPicker
            picked.number == null -> numberProblem = S.calls.pickContactUnusable(contact = picked.raw)
            else -> { number = picked.number; contact = picked.name; contactNumber = picked.number; numberProblem = null; onChange() }
        }
    }
    val numberBad = number.isNotBlank() && com.shlok.ezer.calls.CallPolicy.outgoingNumber(number) == null
    val taskTooLong = task.trim().length > CallTemplateStore.MAX_TASK_CHARS
    val leave = rememberLeave(!saving && (name != row.name || task != row.task || scene != row.sceneKind || number != row.number), onLeave = onDismiss)
    EzerDialog(onDismissRequest = leave, Modifier.imePadding().testTag("call-template-editor"),
        properties = DialogProperties(decorFitsSystemWindows = false, dismissOnClickOutside = false),
        title = { Text(if (row.id.isBlank()) S.calls.callTemplatesAdd else S.calls.callTemplatesEdit) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                EzerTextField(name, { name = it.take(CallTemplateStore.MAX_NAME_CHARS); onChange() }, Modifier.testTag("call-template-name"),
                    enabled = !saving, label = { Text(S.calls.callTemplatesName) }, singleLine = true)
                EzerTextField(task, { task = it; onChange() }, Modifier.testTag("call-template-task"),
                    enabled = !saving, label = { Text(S.calls.callTemplatesTask) },
                    supportingText = { Text("${task.trim().length} / ${CallTemplateStore.MAX_TASK_CHARS}") },
                    isError = taskTooLong, minLines = 3, maxLines = 7)
                Text(S.calls.callTemplatesScene, style = EzerType.Label, color = c.ink2)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    (listOf<PhoneCallScene?>(null) + PhoneCallScene.entries).forEach { s ->
                        SelectChip(sceneLabel(s), scene == s, { scene = s; onChange() },
                            Modifier.testTag("call-template-scene-${s?.id ?: "none"}"), small = true, enabled = !saving)
                    }
                }
                if (scene != null) Text(S.calls.callTemplatesSceneNote, style = EzerType.Hint, color = c.ink3)
                EzerTextField(number, { number = it.take(40); numberProblem = null; onChange() }, Modifier.testTag("call-template-number"),
                    enabled = !saving, label = { Text(S.calls.callTemplatesNumber) }, singleLine = true,
                    isError = numberBad || numberProblem != null,
                    supportingText = {
                        val shownContact = contact.takeIf { it.isNotBlank() && number == contactNumber }
                        when {
                            numberProblem != null -> Text(numberProblem!!)
                            numberBad -> Text(S.calls.taskNumberHint)
                            shownContact != null -> Text(shownContact)
                        }
                    },
                    trailingIcon = {
                        IconButton(pickContact, enabled = !saving, modifier = Modifier.testTag("call-template-pick-contact")) {
                            Icon(EzerIcons.Person, S.calls.pickContact, tint = c.ink3)
                        }
                    })
                saveError?.let { Text(it, style = EzerType.Hint, color = c.bad) }
                if (onDelete != null) TextButton({ confirmDelete = true }, Modifier.testTag("call-template-delete"), enabled = !saving) {
                    Text(S.calls.callTemplatesDelete, color = c.bad)
                }
            }
        },
        confirmButton = {
            TextButton({
                onSave(row.copy(name = name, task = task, scene = scene?.id.orEmpty(), number = number,
                    contact = contact.takeIf { number == contactNumber }.orEmpty()))
            }, Modifier.testTag("call-template-save"),
                enabled = !saving && name.isNotBlank() && task.isNotBlank() && !taskTooLong && !numberBad) {
                Text(S.design.save)
            }
        },
        dismissButton = { TextButton(leave, enabled = !saving) { Text(S.design.cancel) } })

    if (confirmDelete && onDelete != null) {
        EzerDialog(onDismissRequest = { confirmDelete = false },
            title = { Text(S.calls.callTemplatesDeleteConfirm(template = row.name)) },
            text = { Text(S.calls.callTemplatesDeleteBody) },
            confirmButton = {
                TextButton({ confirmDelete = false; onDelete() }, Modifier.testTag("call-template-delete-confirm")) {
                    Text(S.calls.callTemplatesDelete, color = c.bad)
                }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text(S.design.cancel) } })
    }
}
