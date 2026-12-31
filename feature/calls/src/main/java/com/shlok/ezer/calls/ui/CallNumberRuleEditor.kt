package com.shlok.ezer.calls.ui

import com.shlok.ezer.ui.components.nameWhenEmpty
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerSlider
import com.shlok.ezer.ui.components.FullPage
import com.shlok.ezer.ui.components.rememberLeave
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.shlok.ezer.calls.CallConfig
import com.shlok.ezer.calls.IncomingScope
import com.shlok.ezer.calls.IncomingCallType
import com.shlok.ezer.cap.phone.a11y.ScreenAccessibility
import androidx.compose.ui.platform.LocalContext
import android.content.Intent
import android.provider.Settings
import com.shlok.ezer.calls.CallPolicy
import com.shlok.ezer.ui.components.*
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.calls

@Composable
internal fun CallNumberRuleEditor(config: CallConfig, personal: Boolean, onDismiss: () -> Unit,
    onSave: suspend (IncomingScope, Set<String>, Set<IncomingCallType>, Int) -> Boolean) {
    var text by rememberSaveable {
        val initial = if (personal) config.bypassIncomingNumbers else config.allowedIncomingNumbers
        mutableStateOf(initial.sorted().joinToString("\n"))
    }
    val draft = remember(text) { CallNumberDraft(text) }
    var mode by rememberSaveable { mutableStateOf(config.incomingScope) }
    var types by rememberSaveable { mutableStateOf(config.allowedCallTypes) }
    val min = CallConfig.MIN_AUTO_ANSWER_DELAY_SECONDS
    val max = CallConfig.MAX_AUTO_ANSWER_DELAY_SECONDS
    var seconds by rememberSaveable { mutableIntStateOf(config.autoAnswerDelaySeconds.coerceIn(min, max)) }
    var manual by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val title = (if (personal) S.calls.bypassTitle else S.calls.ruleScope)
    val showNumbers = personal || mode == IncomingScope.LIST
    val showTypes = !personal && mode == IncomingScope.TYPES
    val strangers = !personal && mode == IncomingScope.STRANGERS
    val before = if (personal) config.bypassIncomingNumbers else config.allowedIncomingNumbers
    val leave = rememberLeave(
        draft.selectedNumbers != before || !draft.valid || (!personal && (mode != config.incomingScope || types != config.allowedCallTypes ||
            seconds != config.autoAnswerDelaySeconds.coerceIn(min, max))),
        onLeave = onDismiss,
    )
    val close = { if (!busy) leave() }

    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) { FullPage {
        val contacts = if (showNumbers && !manual) rememberCallContacts() else null
        val permission = if (strangers) rememberCallContacts(loadRows = false) else null
        val visible = remember(contacts?.rows, query) {
            val term = query.trim()
            val digits = term.filter(Char::isDigit)
            contacts?.rows.orEmpty().filter {
                it.name.contains(term, ignoreCase = true) || it.number.contains(term) ||
                    (digits.isNotEmpty() && term.all { c -> c.isDigit() || c in "+ ().-" } && it.key.contains(digits))
            }
        }
        PageBackground {
            Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
                TopBar(title, EzerIcons.Back, close, S.calls.cancel, right = {
                    TextButton(enabled = !busy && draft.valid && (!showTypes || types.isNotEmpty()) && permission?.actionLabel == null, onClick = {
                        busy = true
                        scope.launch {
                            try {
                                if (onSave(mode, draft.selectedNumbers, types, seconds)) onDismiss() else saveFailed = true
                            } finally { busy = false }
                        }
                    }) { Text(S.calls.save) }
                })
                if (saveFailed) FooterNote(S.calls.actionFailed, color = MaterialTheme.colorScheme.error)
                LazyColumn(contentPadding = PaddingValues(horizontal = EzerTheme.rowInset, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (personal) item { PageIntro(S.calls.bypassNote) }
                    else item {
                        GroupCard {
                            RadioRow(S.calls.onlyList, mode == IncomingScope.LIST, { mode = IncomingScope.LIST }, first = true, enabled = !busy)
                            RadioRow(S.calls.allIncoming, mode == IncomingScope.ALL, { mode = IncomingScope.ALL },
                                note = S.calls.allNote, enabled = !busy && draft.valid)
                            RadioRow(S.calls.onlyStrangers, strangers,
                                { mode = IncomingScope.STRANGERS }, enabled = !busy && draft.valid,
                                note = if (strangers) S.calls.strangersNote else null)
                            if (strangers) permission?.actionLabel?.let { label ->
                                EzerButton(label, permission.action, Modifier.padding(start = EzerTheme.rowInset + CHOICE_TEXT, bottom = 8.dp),
                                    kind = ButtonKind.Tonal, size = ButtonSize.Small, enabled = !busy)
                            }
                            RadioRow(S.calls.onlyTypes, showTypes,
                                { mode = IncomingScope.TYPES }, enabled = !busy && draft.valid,
                                note = if (showTypes) S.calls.typeNote else null)
                        }
                    }
                    if (showTypes) item {
                        val service by ScreenAccessibility.instance.collectAsStateWithLifecycle()
                        val context = LocalContext.current
                        if (service == null) EzerButton(S.calls.typeAccessibility, {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }, Modifier.padding(start = CHOICE_TEXT, bottom = 8.dp), kind = ButtonKind.Tonal, size = ButtonSize.Small)
                        GroupCard {
                            for (type in IncomingCallType.entries) {
                                val checked = type in types
                                Row(Modifier.fillMaxWidth().toggleable(checked, !busy, Role.Checkbox) {
                                    types = if (it) types + type else types - type
                                }.heightIn(min = 48.dp).padding(horizontal = EzerTheme.rowInset), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(type.title(), Modifier.weight(1f), style = EzerType.Body)
                                    Checkbox(checked, onCheckedChange = null, enabled = !busy)
                                }
                            }
                        }
                    }
                    if (!personal) item {
                        val delayLabel = S.calls.ruleDelaySummary(seconds = seconds)
                        GroupCard {
                            Column(Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 8.dp)) {
                                Text(delayLabel, style = EzerType.Body)
                                EzerSlider(value = seconds.toFloat(), onValueChange = { seconds = it.roundToInt() },
                                    range = min.toFloat()..max.toFloat(), steps = max - min - 1, enabled = !busy,
                                    modifier = Modifier.fillMaxWidth().testTag("call-answer-delay")
                                        .semantics { contentDescription = delayLabel })
                            }
                        }
                    }
                    if (showNumbers) {
                        item {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(if (personal) S.calls.number else S.calls.allowlist,
                                    Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                Text(S.design.drawerSelectedCount(count = draft.keys.size) + " / " + CallPolicy.MAX_ALLOWED_NUMBERS,
                                    style = MaterialTheme.typography.bodySmall, color = EzerTheme.colors.ink3)
                            }
                        }
                        item {
                            SegmentedControl(listOf(S.calls.contactsTab, S.calls.manualTab),
                                if (manual) 1 else 0, { if (!busy) manual = it == 1 },
                                tags = listOf("call-contacts-tab", "call-manual-tab"))
                        }
                        if (!draft.valid) item {
                            FooterNote(S.calls.allowlistInvalid(most = CallPolicy.MAX_ALLOWED_NUMBERS),
                                color = MaterialTheme.colorScheme.error)
                        }
                        if (manual) item {
                            EzerTextField(text, { text = it; saveFailed = false },
                                Modifier.fillMaxWidth().testTag(if (personal) "call-bypass-numbers" else "call-allowlist").nameWhenEmpty(text, S.calls.number),
                                label = if (personal) null else {{ Text(S.calls.number) }},
                                supportingText = { Text(S.calls.allowlistHint) },
                                textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
                                isError = !draft.valid, minLines = 3, maxLines = 8, enabled = !busy)
                        }
                        if (contacts != null) {
                            if (contacts.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                            contacts.message?.let { message -> item {
                                GroupCard {
                                    Column(Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                        Text(message, style = EzerType.Caption, color = EzerTheme.colors.ink2)
                                        contacts.actionLabel?.let { label ->
                                            EzerButton(label, contacts.action, kind = ButtonKind.Tonal, size = ButtonSize.Small, enabled = !busy)
                                        }
                                    }
                                }
                            } }
                            if (contacts.rows.isNotEmpty()) item {
                                SearchField(query, { query = it }, S.calls.contactsSearch)
                            }
                            if (contacts.rows.isNotEmpty() && visible.isEmpty()) item {
                                EmptyNote(S.design.browserFindNoMatches)
                            }
                            items(visible, key = { "${it.id}/${it.key}" }) { contact ->
                                val checked = contact.key in draft.keys
                                val enabled = !busy && (checked || draft.keys.size < CallPolicy.MAX_ALLOWED_NUMBERS)
                                GroupCard {
                                    Row(Modifier.fillMaxWidth().toggleable(checked, enabled, Role.Checkbox) {
                                        text = draft.toggle(contact.number)
                                        saveFailed = false
                                    }.heightIn(min = 52.dp).padding(horizontal = EzerTheme.rowInset, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        Column(Modifier.weight(1f)) {
                                            if (contact.name.isNotBlank() && contact.name != contact.number)
                                                Text(contact.name, style = MaterialTheme.typography.bodyMedium)
                                            Text("\u2066${contact.number}\u2069", style = MaterialTheme.typography.bodyMedium,
                                                color = EzerTheme.colors.ink2)
                                        }
                                        Checkbox(checked, onCheckedChange = null, enabled = enabled)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    } }
}

/** Where the text of a choice starts behind its circle. */
private val CHOICE_TEXT = 34.dp
