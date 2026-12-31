package com.shlok.ezer.calls.ui

import com.shlok.ezer.ui.components.fieldName
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.calls.persona.PersonaDefaults
import com.shlok.ezer.ui.components.ErrorNote
import com.shlok.ezer.ui.components.rememberLeave
import com.shlok.ezer.strings.platform
import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.ui.components.named
import com.shlok.ezer.ui.components.Question
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.shlok.ezer.calls.persona.CallPersonaConfig
import com.shlok.ezer.calls.persona.CallPersonaStore
import com.shlok.ezer.calls.persona.OwnerItem
import com.shlok.ezer.calls.persona.PersonaCard
import com.shlok.ezer.ui.components.ActionSheet
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.EzerTextField
import com.shlok.ezer.ui.components.NoticeBanner
import com.shlok.ezer.ui.components.PageIntro
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.SheetAction
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.calls

@Composable
internal fun personaSummary(cfg: CallPersonaConfig): String =
    if (cfg.enabled) cfg.card.name else S.calls.callPersonaNone

@Composable
internal fun CallPersonaScreen(store: CallPersonaStore, onBack: () -> Unit) {
    val cfg by store.state.collectAsStateWithLifecycle()
    val loadFailed by store.loadFailed.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var editingCard by remember { mutableStateOf<PersonaCard?>(null) }
    var cardActions by remember { mutableStateOf<PersonaCard?>(null) }
    var editingOwner by remember { mutableStateOf<Pair<Int?, OwnerItem>?>(null) }
    var editingName by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val failedLabel = S.calls.callPersonaSaveFailed
    LaunchedEffect(store) { withContext(Dispatchers.IO) { store.load() } }
    BackHandler {
        when {
            saving -> Unit
            editingCard != null -> editingCard = null
            editingOwner != null -> editingOwner = null
            editingName -> editingName = false
            else -> onBack()
        }
    }

    
    fun run(done: () -> Unit = {}, action: () -> Unit) {
        saving = true
        error = null
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching(action).isSuccess }
            saving = false
            if (ok) done() else error = failedLabel
        }
    }
    val editable = !loadFailed && !saving

    PageScaffold(S.calls.callPersonaTitle, onBack, Modifier.testTag("call-persona").imePadding()) {
        PageIntro(S.calls.callPersonaIntro)
        if (loadFailed) ErrorNote(S.calls.callPersonaLoadFailed, onRetry = { scope.launch(Dispatchers.IO) { store.load() } })
        if (editingCard == null && editingOwner == null && !editingName) {
            error?.let { NoticeBanner(it, Modifier.padding(bottom = 12.dp)) }
        }

        GroupCard {
            ListRow(EzerIcons.Person, S.calls.callPersonaOwnerName, first = true,
                detail = cfg.ownerName.ifBlank { S.calls.callPersonaOwnerNameEmpty },
                onClick = if (editable) ({ error = null; editingName = true }) else null,
                modifier = Modifier.testTag("call-persona-owner-name")) { RowChevron() }
        }

        GroupLabel(S.calls.callPersonaCards)
        GroupCard(Modifier.testTag("call-persona-cards"), note = S.calls.callPersonaHonest) {
            RadioRow(S.calls.callPersonaNone, selected = !cfg.enabled, first = true, enabled = editable,
                subtitle = S.calls.callPersonaNoneSub,
                onClick = { if (cfg.enabled) run { store.update { it.copy(enabled = false) } } },
                modifier = Modifier.testTag("call-persona-none"))
            cfg.personas.forEach { card ->
                key(card.id) {
                    val who = card.who.forOwner(cfg.ownerName).replace('\n', ' ').substringBefore(". ").let { if (it.length > 60) it.takeWhole(60) + "…" else it }
                    RadioRow(card.name, selected = cfg.enabled && card.id == cfg.card.id, enabled = editable, subtitle = who,
                        onClick = { run { store.update { it.copy(enabled = true, activeId = card.id) } } },
                        modifier = Modifier.testTag("call-persona-card-${card.id}")) {
                        IconButton(onClick = { error = null; cardActions = card }, enabled = editable,
                            modifier = Modifier.testTag("call-persona-card-edit-${card.id}")) {
                            Icon(EzerIcons.Edit, S.calls.callPersonaCardEdit, tint = EzerTheme.colors.ink3)
                        }
                    }
                }
            }
        }
        EzerButton(S.calls.callPersonaCardAdd,
            { error = null; editingCard = PersonaCard("", "", "") },
            Modifier.fillMaxWidth().padding(bottom = 12.dp).testTag("call-persona-card-add"),
            enabled = editable && cfg.personas.size < CallPersonaStore.MAX_CARDS)

        GroupLabel(S.calls.callPersonaProfile)
        GroupCard(Modifier.testTag("call-persona-profile"), note = S.calls.callPersonaProfileNote) {
            cfg.owner.forEachIndexed { i, item ->
                ListRow(null, item.key, item.value.ifBlank { S.calls.callPersonaProfileEmpty }, first = i == 0,
                    titleMaxLines = 1, onClick = if (editable) ({ error = null; editingOwner = i to item }) else null,
                    modifier = Modifier.testTag("call-persona-profile-$i")) {
                    EzerSwitch(item.on, { on -> run { store.saveOwner(i, item.copy(on = on)) } }, enabled = editable)
                }
            }
        }
        EzerButton(S.calls.callPersonaProfileAdd,
            { error = null; editingOwner = null to OwnerItem("", "", true) },
            Modifier.fillMaxWidth().padding(bottom = 12.dp).testTag("call-persona-profile-add"),
            enabled = editable && cfg.owner.size < CallPersonaStore.MAX_OWNER_ITEMS)
    }

    cardActions?.let { card ->
        val actions = buildList {
            add(SheetAction(S.calls.callPersonaCardEdit, EzerIcons.Edit) { cardActions = null; editingCard = card })
            if (cfg.personas.size > 1) add(SheetAction(S.calls.callPersonaCardDelete, EzerIcons.Trash, destructive = true,
                question = Question(S.calls.callPersonaDeleteTitle(persona = card.name.named()), S.calls.callPersonaDeleteBody, S.platform.confirmDelete)) {
                cardActions = null
                run { store.deleteCard(card.id) }
            })
        }
        ActionSheet(card.name, actions, onDismiss = { cardActions = null })
    }
    editingCard?.let { card ->
        CardEditor(card, saving, error, onChange = { error = null }, onDismiss = { if (!saving) editingCard = null },
            onSave = { edited -> run({ editingCard = null }) { store.saveCard(edited) } })
    }
    editingOwner?.let { (index, item) ->
        OwnerEditor(item, isNew = index == null, saving, error, onChange = { error = null },
            onDismiss = { if (!saving) editingOwner = null },
            onSave = { edited -> run({ editingOwner = null }) { store.saveOwner(index, edited) } },
            onDelete = index?.let { i -> { run({ editingOwner = null }) { store.deleteOwner(i) } } })
    }
    if (editingName) {
        OwnerNameEditor(cfg.ownerName, saving, error, onChange = { error = null }, onDismiss = { if (!saving) editingName = false },
            onSave = { name -> run({ editingName = false }) { store.update { it.copy(ownerName = name) } } })
    }
}

@Composable
private fun CardEditor(
    card: PersonaCard, saving: Boolean, saveError: String?, onChange: () -> Unit, onDismiss: () -> Unit, onSave: (PersonaCard) -> Unit,
) {
    val c = EzerTheme.colors
    var name by remember(card) { mutableStateOf(card.name) }
    var who by remember(card) { mutableStateOf(card.who) }
    var examples by remember(card) { mutableStateOf(card.examples) }
    var hear by remember(card) { mutableStateOf(card.hear) }
    var wait by remember(card) { mutableStateOf(card.wait) }
    var whoami by remember(card) { mutableStateOf(card.whoami) }
    var thinking by remember(card) { mutableStateOf(card.thinking) }
    var okay by remember(card) { mutableStateOf(card.okay) }
    val leave = rememberLeave(
        !saving && card != card.copy(name = name, who = who, examples = examples, hear = hear, wait = wait, whoami = whoami, thinking = thinking, okay = okay),
        onLeave = onDismiss)
    EzerDialog(onDismissRequest = leave, Modifier.imePadding().testTag("call-persona-card-editor"),
        properties = DialogProperties(decorFitsSystemWindows = false, dismissOnClickOutside = false),
        title = { Text(if (card.id.isBlank()) S.calls.callPersonaCardAdd else S.calls.callPersonaCardEdit) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(S.calls.callPersonaCardNote, style = EzerType.Hint, color = c.ink3)
                @Composable fun field(value: String, set: (String) -> Unit, label: String, max: Int, tag: String, lines: Int = 1) =
                    EzerTextField(value, { set(it.take(max)); onChange() }, Modifier.testTag("call-persona-card-$tag"),
                        enabled = !saving, label = { Text(label) },
                        singleLine = lines == 1, minLines = lines, maxLines = if (lines == 1) 1 else lines + 4)
                field(name, { name = it }, S.calls.callPersonaCardName, CallPersonaStore.MAX_NAME_CHARS, "name")
                field(who, { who = it }, S.calls.callPersonaCardWho, CallPersonaStore.MAX_WHO_CHARS, "who", lines = 3)
                field(examples, { examples = it }, S.calls.callPersonaCardExamples, CallPersonaStore.MAX_EXAMPLES_CHARS, "examples", lines = 4)
                Text(S.calls.callPersonaCardLines, style = EzerType.Label, color = c.ink2)
                field(hear, { hear = it }, S.calls.callPersonaCardHear, CallPersonaStore.MAX_LINE_CHARS, "hear")
                field(wait, { wait = it }, S.calls.callPersonaCardWait, CallPersonaStore.MAX_LINE_CHARS, "wait")
                field(whoami, { whoami = it }, S.calls.callPersonaCardWhoami, CallPersonaStore.MAX_LINE_CHARS, "whoami")
                field(thinking, { thinking = it }, S.calls.callPersonaCardThinking, CallPersonaStore.MAX_LINE_CHARS, "thinking")
                field(okay, { okay = it }, S.calls.callPersonaCardOkay, CallPersonaStore.MAX_LINE_CHARS, "okay")
                saveError?.let { Text(it, style = EzerType.Hint, color = c.bad) }
            }
        },
        confirmButton = {
            TextButton({ onSave(card.copy(name = name, who = who, examples = examples, hear = hear, wait = wait,
                whoami = whoami, thinking = thinking, okay = okay)) },
                Modifier.testTag("call-persona-card-save"), enabled = !saving && name.isNotBlank() && who.isNotBlank()) {
                Text(S.design.save)
            }
        },
        dismissButton = { TextButton(leave, enabled = !saving) { Text(S.design.cancel) } },
    )
}

@Composable
private fun OwnerEditor(
    item: OwnerItem, isNew: Boolean, saving: Boolean, saveError: String?, onChange: () -> Unit,
    onDismiss: () -> Unit, onSave: (OwnerItem) -> Unit, onDelete: (() -> Unit)?,
) {
    val c = EzerTheme.colors
    var key by remember(item) { mutableStateOf(item.key) }
    var value by remember(item) { mutableStateOf(item.value) }
    val ask = rememberAsk()
    val leave = rememberLeave(!saving && (key != item.key || value != item.value), onLeave = onDismiss)
    EzerDialog(onDismissRequest = leave, Modifier.imePadding().testTag("call-persona-profile-editor"),
        properties = DialogProperties(decorFitsSystemWindows = false, dismissOnClickOutside = false),
        title = { Text(if (isNew) S.calls.callPersonaProfileAdd else S.calls.callPersonaProfileEdit) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                EzerTextField(key, { key = it.take(CallPersonaStore.MAX_KEY_CHARS); onChange() }, Modifier.testTag("call-persona-profile-key"),
                    enabled = !saving, label = { Text(S.calls.callPersonaProfileKey) }, singleLine = true)
                EzerTextField(value, { value = it.take(CallPersonaStore.MAX_VALUE_CHARS); onChange() },
                    Modifier.testTag("call-persona-profile-value"), enabled = !saving,
                    label = { Text(S.calls.callPersonaProfileValue) }, minLines = 1, maxLines = 4)
                saveError?.let { Text(it, style = EzerType.Hint, color = c.bad) }
                if (onDelete != null) TextButton({
                    ask(Question(S.calls.callPersonaProfileDeleteTitle(detail = item.key.named()), S.calls.callPersonaProfileDeleteBody, S.platform.confirmDelete), onDelete)
                }, Modifier.testTag("call-persona-profile-delete"), enabled = !saving) {
                    Text(S.calls.callPersonaProfileDelete, color = c.bad)
                }
            }
        },
        confirmButton = {
            TextButton({ onSave(item.copy(key = key, value = value)) }, Modifier.testTag("call-persona-profile-save"),
                enabled = !saving && key.isNotBlank()) { Text(S.design.save) }
        },
        dismissButton = { TextButton(leave, enabled = !saving) { Text(S.design.cancel) } },
    )
}

@Composable
private fun OwnerNameEditor(
    current: String, saving: Boolean, saveError: String?, onChange: () -> Unit, onDismiss: () -> Unit, onSave: (String) -> Unit,
) {
    val c = EzerTheme.colors
    var name by remember(current) { mutableStateOf(current) }
    val leave = rememberLeave(!saving && name != current, onLeave = onDismiss)
    EzerDialog(onDismissRequest = leave, Modifier.imePadding().testTag("call-persona-owner-name-editor"),
        title = { Text(S.calls.callPersonaOwnerName) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(S.calls.callPersonaOwnerNameNote, style = EzerType.Hint, color = c.ink3)
                EzerTextField(name, { name = it.take(CallPersonaStore.MAX_NAME_CHARS); onChange() },
                    Modifier.fieldName(S.calls.callPersonaOwnerName).testTag("call-persona-owner-name-field"), enabled = !saving, singleLine = true)
                saveError?.let { Text(it, style = EzerType.Hint, color = c.bad) }
            }
        },
        confirmButton = {
            TextButton({ onSave(name) }, Modifier.testTag("call-persona-owner-name-save"), enabled = !saving) {
                Text(S.design.save)
            }
        },
        dismissButton = { TextButton(leave, enabled = !saving) { Text(S.design.cancel) } },
    )
}

/** A persona's text the way a person reads it: with the name, or "you" while there is none yet. */
private fun String.forOwner(name: String): String =
    if (name.isNotBlank()) replace(PersonaDefaults.OWNER, name.trim())
    else replace("${PersonaDefaults.OWNER}'s", S.calls.callPersonaYour).replace(PersonaDefaults.OWNER, S.calls.callPersonaYou)
