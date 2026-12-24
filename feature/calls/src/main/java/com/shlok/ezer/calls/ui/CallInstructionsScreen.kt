package com.shlok.ezer.calls.ui

import com.shlok.ezer.ui.components.ErrorNote
import com.shlok.ezer.ui.components.LoadingNote
import com.shlok.ezer.ui.components.rememberLeave
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.shlok.ezer.calls.instructions.CallInstruction
import com.shlok.ezer.calls.instructions.CallInstructionStore
import com.shlok.ezer.ui.components.*
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.calls

internal enum class ExpiryPreset(val tag: String) { Forever("forever"), Tonight("today"), TwoHours("two-hours") }

internal fun ExpiryPreset.expiresAt(nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Long? = when (this) {
    ExpiryPreset.Forever -> null
    ExpiryPreset.Tonight -> Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    ExpiryPreset.TwoHours -> nowMs + 2 * 60 * 60 * 1_000L
}

internal fun expiryPresetOf(expiresAtMs: Long?, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): ExpiryPreset? =
    listOf(ExpiryPreset.Forever, ExpiryPreset.Tonight).firstOrNull { it.expiresAt(nowMs, zone) == expiresAtMs }

@Composable
internal fun CallInstructionsScreen(store: CallInstructionStore, onBack: () -> Unit) {
    val rules by store.items.collectAsStateWithLifecycle()
    val ready by store.ready.collectAsStateWithLifecycle()
    val storageError by store.error.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val c = EzerTheme.colors
    var draft by remember { mutableStateOf<CallInstruction?>(null) }
    var deleting by remember { mutableStateOf<CallInstruction?>(null) }
    var saving by remember { mutableStateOf(false) }
    var editorError by remember { mutableStateOf<String?>(null) }
    var feedback by remember { mutableStateOf<String?>(null) }
    val savedLabel = S.calls.callInstructionsSaved
    val failedLabel = S.calls.callInstructionsFailed
    val presets = listOf(
        "delivery" to CallInstruction("", S.calls.callInstructionsDelivery,
            S.calls.callInstructionsDeliveryWhen, S.calls.callInstructionsDeliveryReply),
        "business" to CallInstruction("", S.calls.callInstructionsBusiness,
            S.calls.callInstructionsBusinessWhen, S.calls.callInstructionsBusinessReply),
    )

    fun open(row: CallInstruction) { editorError = null; draft = row }
    fun mutate(action: () -> Unit) {
        scope.launch {
            feedback = withContext(Dispatchers.IO) { runCatching { action(); savedLabel }.getOrElse { failedLabel } }
        }
    }
    LaunchedEffect(store) { withContext(Dispatchers.IO) { store.load() } }
    BackHandler {
        when {
            deleting != null -> deleting = null
            draft != null -> if (!saving) draft = null
            else -> onBack()
        }
    }

    PageScaffold(S.calls.callInstructionsTitle, onBack,
        Modifier.testTag("call-instructions").imePadding()) {
        PageIntro(S.calls.callInstructionsIntro)
        storageError?.let { ErrorNote(it.display(), onRetry = { scope.launch(Dispatchers.IO) { store.load() } }) }
        EzerButton(S.calls.callInstructionsAdd, { open(CallInstruction("", "", "", "")) },
            Modifier.fillMaxWidth().padding(bottom = 12.dp).testTag("call-instruction-add"))
        if (storageError == null) feedback?.let {
            if (it == failedLabel) NoticeBanner(it, Modifier.padding(bottom = 12.dp))
            else FooterNote(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = c.ok)
        }
        if (!ready && storageError == null) LoadingNote()
        if (ready && rules.isEmpty()) {
            GroupLabel(S.calls.callInstructionsPresets)
            GroupCard(Modifier.testTag("call-instruction-presets"), note = S.calls.callInstructionsEmpty) {
                presets.forEachIndexed { i, (key, preset) ->
                    ListRow(null, preset.title, preset.situation, first = i == 0, onClick = { open(preset) },
                        modifier = Modifier.testTag("call-instruction-preset-$key")) { RowChevron() }
                }
            }
        }
        rules.forEach { rule ->
            key(rule.id) {
                RuleCard(rule, { value -> mutate { store.setEnabled(rule.id, value) } }, { open(rule) }, { deleting = rule })
            }
        }
    }

    draft?.let { row ->
        InstructionEditor(row, saving, editorError, onChange = { editorError = null },
            onDismiss = { if (!saving) draft = null },
            onSave = { edited ->
                saving = true
                editorError = null
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { runCatching { store.save(edited) }.isSuccess }
                    saving = false
                    if (ok) { draft = null; feedback = savedLabel } else editorError = failedLabel
                }
            })
    }
    deleting?.let { target ->
        EzerDialog(onDismissRequest = { deleting = null }, Modifier.testTag("call-instruction-delete-dialog"),
            title = { Text(S.calls.callInstructionsDeleteTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (target.title.isNotBlank()) Text(target.title, style = EzerType.BodyStrong, color = c.ink)
                    Text(S.calls.callInstructionsDeleteConfirm)
                }
            },
            confirmButton = {
                TextButton({ deleting = null; mutate { store.remove(target.id) } }, Modifier.testTag("call-instruction-delete-confirm")) {
                    Text(S.calls.callInstructionsDelete, color = c.bad)
                }
            },
            dismissButton = {
                TextButton({ deleting = null }, Modifier.testTag("call-instruction-delete-cancel")) {
                    Text(S.calls.callInstructionsCancel)
                }
            })
    }
}

@Composable
private fun RuleCard(rule: CallInstruction, onToggle: (Boolean) -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    val c = EzerTheme.colors
    val expired = rule.expiresAtMs?.let { it <= System.currentTimeMillis() } == true
    val ink = if (rule.enabled && !expired) c.ink else c.ink2
    val action = EzerType.Body.copy(fontWeight = FontWeight.Medium)
    EzerCard(Modifier.padding(bottom = 12.dp).testTag("call-instruction-card-${rule.id}")) {
        Column(Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(rule.title, style = EzerType.BodyStrong, color = ink)
                    Text(rule.situation, style = EzerType.Caption, color = c.ink3)
                }
                EzerSwitch(rule.enabled, onToggle,
                    Modifier.testTag("call-instruction-toggle-${rule.id}").semantics { contentDescription = rule.title })
            }
            rule.expiresAtMs?.let { ExpiryLine(it) }
            SelectionContainer {
                Text(rule.response, Modifier.fillMaxWidth().background(c.fill, EzerShapes.Chip)
                    .padding(horizontal = 12.dp, vertical = 10.dp), style = EzerType.Body, color = ink)
            }
        }
        Hairline(start = 0.dp)
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onEdit, Modifier.testTag("call-instruction-edit-${rule.id}")) {
                Text(S.calls.callInstructionsEdit, style = action, color = c.ink)
            }
            TextButton(onDelete, Modifier.testTag("call-instruction-delete-${rule.id}")) {
                Text(S.calls.callInstructionsDelete, style = action, color = c.bad)
            }
        }
    }
}

@Composable
private fun ExpiryLine(expiresAtMs: Long, modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    val locale = LocalConfiguration.current.locales[0]
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (expiresAtMs <= System.currentTimeMillis()) StatusPill(S.calls.callInstructionsExpired, PillTone.Warn)
        else Icon(EzerIcons.Clock, null, Modifier.size(14.dp), tint = c.ink3)
        Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale).format(Date(expiresAtMs)),
            style = EzerType.Hint, color = c.ink3)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstructionEditor(
    row: CallInstruction, saving: Boolean, saveError: String?,
    onChange: () -> Unit, onDismiss: () -> Unit, onSave: (CallInstruction) -> Unit,
) {
    val c = EzerTheme.colors
    var title by remember(row) { mutableStateOf(row.title) }
    var situation by remember(row) { mutableStateOf(row.situation) }
    var response by remember(row) { mutableStateOf(row.response) }
    var expiry by remember(row) { mutableStateOf(row.expiresAtMs) }
    var preset by remember(row) { mutableStateOf(expiryPresetOf(row.expiresAtMs, System.currentTimeMillis())) }
    val tooLong = response.length > 800
    val leave = rememberLeave(!saving && (title != row.title || situation != row.situation || response != row.response || expiry != row.expiresAtMs), onLeave = onDismiss)
    EzerDialog(onDismissRequest = leave, Modifier.imePadding().testTag("call-instruction-editor"),
        properties = DialogProperties(decorFitsSystemWindows = false, dismissOnClickOutside = false),
        title = { Text(if (row.id.isBlank()) S.calls.callInstructionsAdd else S.calls.callInstructionsEdit) },
        text = {
            val titleFocus = remember { FocusRequester() }
            val window = LocalWindowInfo.current
            val keyboard = LocalSoftwareKeyboardController.current
            LaunchedEffect(row, window) {
                // A text field can take focus before the dialog owns the IME window.
                snapshotFlow { window.isWindowFocused }.first { it }
                titleFocus.requestFocus()
                withFrameNanos { }
                keyboard?.show()
            }
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                EzerTextField(title, { title = it.take(64); onChange() }, Modifier.focusRequester(titleFocus).testTag("call-instruction-title-input"),
                    enabled = !saving, label = { Text(S.calls.callInstructionsHeading) }, singleLine = true)
                EzerTextField(situation, { situation = it.take(200); onChange() }, Modifier.testTag("call-instruction-situation-input"),
                    enabled = !saving, label = { Text(S.calls.callInstructionsSituation) }, maxLines = 3)
                EzerTextField(response, { response = it; onChange() }, Modifier.testTag("call-instruction-response-input"),
                    enabled = !saving, label = { Text(S.calls.callInstructionsResponse) },
                    supportingText = { Text("${response.length} / 800") }, isError = tooLong, minLines = 3, maxLines = 7)
                if (tooLong) Text(S.calls.callInstructionsReviewLimit, style = EzerType.Hint, color = c.bad)
                Text(S.calls.callInstructionsExpiry, style = EzerType.Label, color = c.ink2)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExpiryPreset.entries.forEach { p ->
                        val label = when (p) {
                            ExpiryPreset.Forever -> S.calls.callInstructionsForever
                            ExpiryPreset.Tonight -> S.calls.callInstructionsToday
                            ExpiryPreset.TwoHours -> S.calls.callInstructionsTwoHours
                        }
                        SelectChip(label, preset == p,
                            { preset = p; expiry = p.expiresAt(System.currentTimeMillis()); onChange() },
                            Modifier.testTag("call-instruction-expiry-${p.tag}"), small = true, enabled = !saving)
                    }
                }
                expiry?.let { ExpiryLine(it, Modifier.testTag("call-instruction-expiry-preview")) }
                saveError?.let { Text(it, Modifier.testTag("call-instruction-save-error"), style = EzerType.Hint, color = c.bad) }
            }
        },
        confirmButton = {
            TextButton({ onSave(row.copy(title = title, situation = situation, response = response, expiresAtMs = expiry)) },
                Modifier.testTag("call-instruction-save"),
                enabled = !saving && title.isNotBlank() && situation.isNotBlank() && response.isNotBlank() && !tooLong) {
                Text(S.calls.callInstructionsSave)
            }
        },
        dismissButton = {
            TextButton(leave, Modifier.testTag("call-instruction-cancel"), enabled = !saving) {
                Text(S.calls.callInstructionsCancel)
            }
        })
}
