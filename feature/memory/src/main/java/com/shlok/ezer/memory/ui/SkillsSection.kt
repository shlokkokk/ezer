package com.shlok.ezer.memory.ui

import com.shlok.ezer.ui.components.fieldName
import com.shlok.ezer.ui.components.rememberLeave
import com.shlok.ezer.ui.components.named
import com.shlok.ezer.ui.components.Question
import android.content.Intent
import androidx.compose.ui.platform.LocalContext
import com.shlok.ezer.ui.components.keepsKeyboard
import com.shlok.ezer.ui.components.KeyboardDismissArea
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.engine.knowledge.FrontMatter
import com.shlok.ezer.core.engine.skills.SkillImport
import com.shlok.ezer.core.engine.skills.SkillMeta
import com.shlok.ezer.chat.AttachFilesProvider
import com.shlok.ezer.memory.SkillImportFlow
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import com.shlok.ezer.ui.components.ActionSheet
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.SheetAction
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.memory.ui.MemoryViewModel
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.memory.ui.SkillRow
import com.shlok.ezer.memory.ui.SkillsUi
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.memory
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.platform

@Composable
internal fun SkillsSection(
    vm: MemoryViewModel, ui: SkillsUi, onImport: () -> Unit = {},
    
    onTeach: (() -> Unit)? = null,
) {
    var viewing by remember { mutableStateOf<String?>(null) }
    var acting by remember { mutableStateOf<SkillRow?>(null) }
    var editingSkill by remember { mutableStateOf<SkillRow?>(null) }
    var updating by remember { mutableStateOf<SkillRow?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun toggle(id: String) { viewing = if (viewing == id) null else id }

    if (ui.changes.isNotEmpty()) {
        GroupLabel(S.memory.skillChanges)
        ui.changes.forEach { change -> SkillChangeCard(change, onUse = { vm.acceptChange(change.id) }, onKeep = { vm.declineChange(change.id) }) }
    }
    GroupLabel(S.memory.skillsMine)
    GroupCard {
        if (ui.installed.isEmpty()) EmptyNote(S.memory.skillsEmpty, icon = EzerIcons.Book)
        ui.installed.forEachIndexed { i, s ->
            val state = when { s.suspended -> S.memory.skillsSuspended; s.trial -> S.memory.skillsTrial; else -> null }
            val detail = listOfNotNull(S.memory.skillsUserCreated.takeIf { s.userCreated },
                s.origin?.let { S.memory.skillImportFrom(source = it) } ?: S.memory.skillsImported.takeIf { s.imported },
                S.memory.skillImportEdited.takeIf { s.edited }, state, s.recent.takeIf { it.isNotEmpty() }?.let { S.memory.skillsRecent(skills = it.joinToString(" · ")) }).joinToString(" · ")
            Column(Modifier.testTag("skill-row")) {
                ListRow(null, s.display, s.description.ifBlank { null }, first = i == 0, detail = detail, onClick = { acting = s }) {
                    EzerSwitch(!s.suspended, { on -> if (on) vm.restoreSkill(s.name) else vm.suspendSkill(s.name) })
                }
                SkillBody(s, expanded = viewing == s.id)
            }
        }
        onTeach?.let {
            ListRow(EzerIcons.Hand, S.design.teachTitle, S.memory.skillsTeachSub,
                onClick = it, modifier = Modifier.testTag("skills-teach")) { RowChevron() }
        }
        ListRow(EzerIcons.Plus, S.memory.skillsImport, titleColor = EzerTheme.colors.ink, tone = TileTone.Accent, onClick = onImport,
            modifier = Modifier.testTag("skills-import")) { RowChevron() }
    }

    acting?.let { s ->
        ActionSheet(
            s.display,
            listOfNotNull(
                SheetAction(if (viewing == s.id) S.memory.skillsHideFull else S.memory.skillsViewFull) { toggle(s.id) },
                SheetAction(S.memory.skillsEditFull) { editingSkill = s },
                SheetAction(S.design.share) {
                    if (!s.standard) {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, s.display).putExtra(Intent.EXTRA_TEXT, SkillImport.shareable(s.markdown))
                        context.startActivity(Intent.createChooser(send, null))
                    } else {
                        val flow = vm.importFlow
                        val skill = vm.skill(s.name)
                        if (flow != null && skill != null) scope.launch {
                            val file = withContext(Dispatchers.IO) {
                                File(context.cacheDir, "skill-share").apply { deleteRecursively(); mkdirs() }
                                    .let { File(it, "${s.name}.zip") }.apply { writeBytes(flow.exportZip(skill)) }
                            }
                            val uri = FileProvider.getUriForFile(context, AttachFilesProvider.authority(context.packageName), file)
                            val send = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            context.startActivity(Intent.createChooser(send, null))
                        }
                    }
                },
                if (s.canUpdate) SheetAction(S.memory.skillCheckUpdate) { updating = s } else null,
                if (s.canRestore) SheetAction(S.memory.skillsRestorePrev,
                    question = Question(S.memory.skillsRestoreTitle, S.memory.skillsRestoreBody(skill = s.display.named()), S.memory.skillsRestore, danger = false)) { vm.restorePreviousSkill(s.name) } else null,
                SheetAction(S.platform.confirmDelete, destructive = true,
                    question = Question(S.memory.skillsDeleteTitle(skill = s.display.named()), S.memory.skillsDeleteBody, S.platform.confirmDelete)) { vm.deleteSkill(s.name) },
            ),
            onDismiss = { acting = null },
        )
    }

    updating?.let { s -> UpdateDialog(vm, s) { updating = null } }

    editingSkill?.let { sk ->
        var text by remember(sk.name) { mutableStateOf(sk.markdown) }
        var problem by remember(sk.name) { mutableStateOf<String?>(null) }
        val leave = rememberLeave(text != sk.markdown) { editingSkill = null }
        EzerDialog(
            onDismissRequest = leave,
            title = { Text(S.memory.skillsEditFull) },
            text = {
                KeyboardDismissArea {
                    Column {
                        EzerTextField(text, { text = it; problem = null }, Modifier.fillMaxWidth().heightIn(min = 240.dp).keepsKeyboard().fieldName(S.memory.skillsEditFull).testTag("skill-edit-full"))
                        problem?.let { Text(it, Modifier.padding(top = 6.dp), style = EzerType.Hint, color = EzerTheme.colors.bad) }
                    }
                }
            },
            confirmButton = {
                TextButton({ problem = vm.editSkill(sk.name, text); if (problem == null) editingSkill = null }, enabled = text.isNotBlank()) {
                    Text(S.design.save)
                }
            },
            dismissButton = { TextButton(leave) { Text(S.design.cancel) } },
        )
    }
}

@Composable
private fun SkillBody(r: SkillRow, expanded: Boolean) = ChangesAndText(r.changedLines, expanded) {
    val body = remember(r.markdown) { if (r.standard) SkillMeta.of(r.markdown).body.ifBlank { r.markdown } else skillPreviewBody(r.markdown) }
    val notes = listOfNotNull(
        r.origin?.let { S.memory.skillImportFrom(source = it) },
        r.files.takeIf { it.isNotEmpty() }?.let { S.memory.skillImportFiles + ": " + it.take(20).joinToString(", ") + if (it.size > 20) " …" else "" },
        r.fixes.takeIf { it.isNotEmpty() }?.let { S.memory.skillImportFixes + ": " + it.joinToString(", ", transform = ::fixLabel) },
    )
    notes.forEach { Text(it, Modifier.padding(top = 4.dp), style = EzerType.Hint, color = EzerTheme.colors.ink3) }
    SkillReadingView(body)
}

@Composable
private fun UpdateDialog(vm: MemoryViewModel, row: SkillRow, onDone: () -> Unit) {
    val flow = vm.importFlow ?: return onDone()
    val scope = rememberCoroutineScope()
    var state by remember(row.name) { mutableStateOf<Any?>(null) }
    androidx.compose.runtime.LaunchedEffect(row.name) {
        state = try {
            withContext(Dispatchers.IO) { vm.skill(row.name)?.let { flow.checkUpdate(it) } ?: false }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalArgumentException) {
            S.memory.skillImportUnsupported
        } catch (e: IOException) {
            S.memory.skillImportFailed(reason = e.message ?: e.javaClass.simpleName)
        }
    }
    val update = state as? SkillImportFlow.Update
    EzerDialog(
        onDismissRequest = onDone,
        title = { Text(S.memory.skillCheckUpdate) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                when (val st = state) {
                    null -> Text(S.design.loading, style = EzerType.Body)
                    false -> Text(S.memory.skillUpdateNone, style = EzerType.Body)
                    is String -> Text(st, style = EzerType.Body, color = EzerTheme.colors.bad)
                    is SkillImportFlow.Update -> {
                        Text(S.memory.skillUpdateAvailable, style = EzerType.Hint, color = EzerTheme.colors.ink3)
                        st.changed.take(200).forEach { Text(it, style = EzerType.Hint, color = if (it.startsWith("+")) EzerTheme.colors.ok else EzerTheme.colors.bad) }
                        if (st.files.isNotEmpty()) Text(S.memory.skillUpdateFiles(files = st.files.take(30).joinToString(", ")),
                            Modifier.padding(top = 6.dp), style = EzerType.Hint, color = EzerTheme.colors.ink2)
                        if (row.edited) Text(S.memory.skillUpdateOverwrites, Modifier.padding(top = 6.dp), style = EzerType.Hint, color = EzerTheme.colors.warn)
                    }
                }
            }
        },
        confirmButton = {
            if (update != null) TextButton({
                scope.launch {
                    withContext(Dispatchers.IO) { vm.skill(row.name)?.let { flow.applyUpdate(it, update) } }
                    vm.importedSkills(0)
                    vm.say(S.memory.skillUpdateDone)
                    onDone()
                }
            }) { Text(S.memory.skillUpdateApply) }
            else TextButton(onDone) { Text(S.design.okYes) }
        },
        dismissButton = { if (update != null) TextButton(onDone) { Text(S.design.cancel) } },
    )
}

/** Strip only a recognized skill header; horizontal rules in ordinary Markdown are content. */
internal fun skillPreviewBody(markdown: String): String {
    val (metadata, body) = FrontMatter.parse(markdown)
    return if (metadata["name"] is String && body.isNotBlank()) body else markdown
}

@Composable
private fun ChangesAndText(changed: List<String>, expanded: Boolean, content: @Composable () -> Unit) {
    val c = EzerTheme.colors
    if (changed.isEmpty() && !expanded) return
    Column(Modifier.fillMaxWidth().padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, bottom = 12.dp)) {
        if (changed.isNotEmpty()) {
            Text(S.memory.skillsChangedLines, style = EzerType.Hint, color = c.ink3)
            changed.forEach { Text(it, style = EzerType.Hint, color = if (it.startsWith("+")) c.ok else c.bad) }
        }
        if (expanded) content()
    }
}
