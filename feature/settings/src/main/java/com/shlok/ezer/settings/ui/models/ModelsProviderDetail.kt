package com.shlok.ezer.settings.ui.models

import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.ui.components.Question
import com.shlok.ezer.ui.components.keepsKeyboard
import com.shlok.ezer.ui.components.KeyboardDismissArea
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.core.model.ApiKeyText
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.model.OpenAiServiceTier
import com.shlok.ezer.core.net.LocalHosts
import com.shlok.ezer.settings.BaseUrlUpdate
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.canEditBaseUrl
import com.shlok.ezer.ui.components.BarIconButton
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.FieldClearButton
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.Page
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.components.ValueTone
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.voice.model.VoiceModelRef
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.settings

class ProviderDetailActions(
    val refresh: () -> Unit = {},
    val changeKey: (String) -> Unit = {},
    val addKey: (String) -> Unit = {},
    val removeKey: (String) -> Unit = {},
    
    val reactivateKeys: () -> Unit = {},
    val remove: () -> Unit = {},
    
    val use: (ModelRole, String, () -> Unit) -> Unit = { _, _, _ -> },
    
    val clearPick: () -> Unit = {},
    
    val setVision: (String, Boolean) -> Unit = { _, _ -> },
    val setServiceTier: (String, OpenAiServiceTier?) -> Boolean = { _, _ -> false },
    val showAll: () -> Unit = {},
    
    val retestModel: (String) -> Unit = {},
    
    val voiceUsage: (String) -> List<VoiceModelRef> = { emptyList() },
    
    val signIn: () -> Unit = {},
    val signOut: () -> Unit = {},
    val manageUsage: () -> Unit = {},
    
    val useAsMain: () -> Unit = {},
    
    val rename: (String?) -> Unit = {},
    
    val updateBaseUrl: (String) -> BaseUrlUpdate = { BaseUrlUpdate.Unchanged },
)

@Composable
internal fun KeyPoolSection(
    keys: List<String>, showKeys: Boolean,
    onToggleShow: () -> Unit, onRemove: ((String) -> Unit)?, onAdd: (() -> Unit)?,
    rejected: Set<String> = emptySet(), onReactivate: () -> Unit = {},
    onReplaceOnly: (() -> Unit)? = null,
) {
    val c = EzerTheme.colors
    val ask = rememberAsk()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        GroupLabel(KeyPoolCopy.sectionTitle(keys.size), Modifier.weight(1f))
        if (keys.isNotEmpty()) {
            Text(
                if (showKeys) S.settings.modelKeysHide else S.settings.modelKeysShow,
                color = c.ink,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clickable(onClick = onToggleShow)
                    .padding(end = 4.dp, top = 8.dp, bottom = 4.dp)
                    .testTag("toggle-show-keys"),
            )
        }
        if (rejected.isNotEmpty()) {
            Text(
                S.settings.modelKeyReactivate,
                color = c.ink,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clickable(onClick = onReactivate)
                    .padding(end = 4.dp, top = 8.dp, bottom = 4.dp)
                    .testTag("reactivate-keys"),
            )
        }
    }
    GroupCard(note = KeyPoolCopy.footerNote(keys.size)) {
        if (keys.isEmpty()) {
            ListRow(
                null, S.settings.modelKeyNotConfigured,
                subtitle = S.settings.modelKeyNotConfiguredHint, first = true,
            ) { RowValue(S.settings.modelKeyRequired, ValueTone.Bad) }
        } else {
            keys.forEachIndexed { i, k ->
                val displayKey = if (showKeys) k else when {
                    k.length > 14 -> "${k.take(8)}…${k.takeLast(4)}"
                    k.length > 8  -> "${k.take(4)}…${k.takeLast(4)}"
                    else          -> "••••••••"
                }
                ListRow(null, S.settings.modelKeyNumber(number = i + 1), subtitle = displayKey, first = i == 0) {
                    if (k in rejected) RowValue(S.settings.modelKeyRejected, ValueTone.Bad)
                    else RowValue(S.settings.modelKeyActive, ValueTone.Ok)
                    if (keys.size == 1 && onReplaceOnly != null) {
                        Text(
                            S.settings.modelKeyReplace,
                            color = c.ink,
                            style = EzerType.Caption,
                            modifier = Modifier
                                .clickable(onClick = onReplaceOnly)
                                .padding(start = 12.dp, top = 12.dp, bottom = 12.dp)
                                .testTag("replace-key"),
                        )
                    }
                    if (keys.size > 1 && onRemove != null) {
                        Text(
                            S.settings.modelKeyRemove,
                            color = c.bad,
                            style = EzerType.Caption,
                            modifier = Modifier
                                .clickable {
                                    ask(Question(S.settings.modelKeyRemoveTitle(number = i + 1), S.settings.modelKeyRemoveBody, S.settings.modelKeyRemove)) { onRemove(k) }
                                }
                                .padding(start = 12.dp, top = 2.dp, bottom = 2.dp)
                                .testTag("remove-key-$i"),
                        )
                    }
                }
            }
        }
        if (onAdd != null) ListRow(
            icon = EzerIcons.Plus,
            title = S.settings.modelKeyAdd,
            subtitle = (if (keys.isEmpty()) S.settings.modelKeyAddFirstHint else S.settings.modelKeyAddAnotherHint),
            first = keys.isEmpty(),
            onClick = onAdd,
        ) { RowChevron() }
    }
}

@Composable
fun ProviderDetailContent(ui: ModelSetupUi, p: Provider, actions: ProviderDetailActions, onBack: () -> Unit) {
    val c = EzerTheme.colors
    var changingKey by remember { mutableStateOf(false) }
    var addingKey by remember { mutableStateOf(false) }
    var showKeys by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmRetest by remember(p.id) { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf(false) }
    var editingUrl by remember(p.id) { mutableStateOf(false) }
    var using by remember { mutableStateOf<String?>(null) }
    val state = ui.listing[p.id]
    val list = ui.sortedOptions(p)
    Page(ModelsCopy.providerName(p), onBack) {
        // ── Connection status ──────────────────────────────────────────────
        if (p.kind == ProviderConfig.Kind.ChatGpt) {
            GroupLabel(ModelsCopy.CONNECTION)
            ChatGptConnection(ui, state, actions)
        } else if (p.kind == ProviderConfig.Kind.Xai || p.signIn == ProviderStore.OPENROUTER_SIGN_IN) {
            GroupLabel(ModelsCopy.CONNECTION)
            AccountConnection(ui, p, state, actions)
        } else {
            // Status pill + endpoint at a glance
            GroupLabel(ModelsCopy.CONNECTION)
            GroupCard {
                ListRow(null, ModelsCopy.STATUS, first = true) {
                    when (state) {
                        ListState.Running -> RowValue(ModelsCopy.LISTING)
                        is ListState.Failed -> RowValue(ModelsCopy.LIST_FAILED, ValueTone.Bad)
                        else -> RowValue(ModelsCopy.CONNECTED, ValueTone.Ok)
                    }
                }
                ListRow(
                    null, ModelsCopy.BASE_URL, onClick = if (p.canEditBaseUrl) ({ editingUrl = true }) else null,
                    modifier = Modifier.testTag("provider-base-url"),
                ) {
                    RowValue(ModelsCopy.shortUrl(p.baseUrl))
                    if (p.canEditBaseUrl) RowChevron()
                }
                ListRow(
                    null, S.settings.providerNicknameLabel, onClick = { renaming = true },
                    modifier = Modifier.testTag("provider-nickname"),
                ) {
                    RowValue(p.nickname ?: ModelsCopy.UNSET)
                    RowChevron()
                }
            }
            if (editingUrl) {
                ProviderBaseUrlDialog(
                    current = p.baseUrl,
                    onDismiss = { editingUrl = false },
                    onSave = actions.updateBaseUrl,
                )
            }
            if (renaming) {
                ProviderRenameDialog(
                    current = p.nickname,
                    onDismiss = { renaming = false },
                    onConfirm = { nickname -> actions.rename(nickname); renaming = false },
                )
            }
            (state as? ListState.Failed)?.let { FooterNote(ModelSetupCopy.failed(it.message), color = c.bad) }

            KeyPoolSection(
                ui.providerKeyMap[p.id].orEmpty(), showKeys,
                onToggleShow = { showKeys = !showKeys },
                onRemove = actions.removeKey,
                onAdd = { addingKey = true },
                rejected = ui.rejectedProviderKeys[p.id].orEmpty(),
                onReactivate = actions.reactivateKeys,
                onReplaceOnly = { changingKey = true },
            )
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            GroupLabel(ModelsCopy.MODELS, Modifier.weight(1f))
            BarIconButton(EzerIcons.Refresh, ModelsCopy.REFRESH, actions.refresh, enabled = state != ListState.Running)
        }
        GroupCard(note = if (list.isNotEmpty()) ModelsCopy.MODELS_NOTE else null) {
            list.take(MODEL_PREVIEW).forEachIndexed { i, o ->
                ModelListRow(o, ui.rolesOf(p.id, o.id), first = i == 0) { using = o.id }
            }
            if (list.size > MODEL_PREVIEW) {
                ListRow(null, ModelsCopy.viewAll(list.size), titleColor = c.ink, onClick = actions.showAll) { RowChevron() }
            }
            ManualModel(p, state = null, first = list.isEmpty()) { using = it }
        }
        val untested = ui.untested(p)
        val unverified = ui.unverified(p)
        if (untested) {
            FooterNote(ModelsCopy.UNTESTED_NOTE, Modifier.testTag("provider-untested"), color = c.warn)
        } else if (unverified.isNotEmpty()) {
            FooterNote(ModelsCopy.unverifiedNote(unverified), Modifier.testTag("provider-unverified"), color = c.warn)
        }
        ui.usedChatModels(p).forEach { model ->
            val retest = ui.retest[p.id to model]
            EzerButton(
                if (retest == ListState.Running) ModelSetupCopy.TESTING else S.settings.modelsRetestModel(model = model),
                { confirmRetest = model },
                Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("provider-retest-${model}"),
                kind = ButtonKind.Secondary, size = ButtonSize.Medium, enabled = retest != ListState.Running,
            )
            (retest as? ListState.Failed)?.let { FooterNote(it.message, Modifier.testTag("provider-retest-failed"), color = c.bad) }
        }
        when {
            p.models?.isEmpty() == true && !untested -> FooterNote(ModelsCopy.NO_LIST_NOTE)
            p.models == null && list.isEmpty() && state != ListState.Running -> FooterNote(ModelsCopy.NOT_LISTED)
        }

        GroupCard(Modifier.padding(top = 8.dp)) {
            ListRow(EzerIcons.Trash, ModelsCopy.DELETE, titleColor = c.bad, tone = TileTone.Bad, first = true, onClick = { confirmDelete = true })
        }
    }

    confirmRetest?.let { model ->
        EzerDialog(
            onDismissRequest = { confirmRetest = null },
            title = { Text(S.settings.modelsRetestConfirmTitle) },
            text = { Text(S.settings.modelsRetestConfirmBody(model = model, provider = ModelsCopy.providerName(p))) },
            confirmButton = {
                TextButton(
                    { confirmRetest = null; actions.retestModel(model) },
                    modifier = Modifier.testTag("provider-confirm-retest"),
                ) { Text(ModelsCopy.RETEST) }
            },
            dismissButton = { TextButton({ confirmRetest = null }) { Text(ModelSetupCopy.CANCEL) } },
        )
    }

    using?.let { model -> UseAsSheet(ui, p, model, actions, onDismiss = { using = null }) }
    if (changingKey) {
        var key by remember { mutableStateOf("") }
        var notice by remember { mutableStateOf(ApiKeyText.Notice.None) }
        val blocked = notice == ApiKeyText.Notice.IllegalCharacters
        val parsedKeys = remember(key) { com.shlok.ezer.core.model.KeyPoolManager.shared.parseKeys(key) }
        EzerDialog(
            onDismissRequest = { changingKey = false },
            title = { Text(ModelsCopy.CHANGE_KEY) },
            text = {
                KeyboardDismissArea {
                    Column(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().keepsKeyboard().background(c.fill, EzerShapes.Button)
                                .padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.weight(1f)) {
                                if (key.isEmpty()) Text(ModelSetupCopy.KEY_POOL_HINT, style = EzerType.Body, color = c.ink3)
                                BasicTextField(
                                    key,
                                    { raw ->
                                        val accepted = ApiKeyText.accept(raw)
                                        key = accepted.text
                                        notice = accepted.notice
                                    },
                                    Modifier.fillMaxWidth().testTag("new-key"), singleLine = false, maxLines = 4,
                                    textStyle = EzerType.Body.copy(color = c.ink), cursorBrush = SolidColor(c.accent),
                                    visualTransformation = PasswordVisualTransformation(),
                                )
                            }
                            if (key.isNotEmpty()) {
                                FieldClearButton(
                                    S.settings.modelKeyClear,
                                    {
                                        val cleared = ApiKeyText.accept("")
                                        key = cleared.text
                                        notice = cleared.notice
                                    },
                                    Modifier.testTag("new-key-clear"),
                                )
                            }
                        }
                        if (parsedKeys.size > 1) {
                            Text(
                                KeyPoolCopy.detectedChange(parsedKeys.size),
                                style = EzerType.Caption,
                                color = c.ok,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        } else {
                            ApiKeyNoticeNote(notice, tag = "new-key-notice")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val parsed = com.shlok.ezer.core.model.KeyPoolManager.shared.parseKeys(key.trim())
                        if (blocked || parsed.isEmpty() || !parsed.all { ApiKeyText.isHeaderLegal(it) }) return@TextButton
                        changingKey = false
                        actions.changeKey(key)
                    },
                    enabled = key.isNotBlank() && !blocked,
                ) { Text(ModelsCopy.SAVE) }
            },
            dismissButton = { TextButton({ changingKey = false }) { Text(ModelSetupCopy.CANCEL) } },
        )
    }
    if (addingKey) {
        var newKeyText by remember { mutableStateOf("") }
        var showAddKey by remember { mutableStateOf(false) }
        var notice by remember { mutableStateOf(ApiKeyText.Notice.None) }
        val blocked = notice == ApiKeyText.Notice.IllegalCharacters
        val parsedAdding = remember(newKeyText) { com.shlok.ezer.core.model.KeyPoolManager.shared.parseKeys(newKeyText) }
        EzerDialog(
            onDismissRequest = { addingKey = false },
            title = {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(S.settings.modelKeyAdd, Modifier.weight(1f))
                    if (newKeyText.isNotEmpty()) {
                        Text(
                            if (showAddKey) S.design.hide else S.design.show,
                            color = c.ink,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clickable { showAddKey = !showAddKey }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                }
            },
            text = {
                KeyboardDismissArea {
                    Column(Modifier.fillMaxWidth()) {
                        Text(
                            S.settings.modelKeyAddNote,
                            style = EzerType.Caption, color = c.ink2,
                            modifier = Modifier.padding(bottom = 10.dp),
                        )
                        Box(
                            Modifier.fillMaxWidth().keepsKeyboard()
                                .background(c.fill, EzerShapes.Button)
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            if (newKeyText.isEmpty()) {
                                Text(
                                    S.settings.modelKeyHint,
                                    style = EzerType.Body, color = c.ink3,
                                )
                            }
                            BasicTextField(
                                newKeyText,
                                { raw ->
                                    val accepted = ApiKeyText.accept(raw)
                                    newKeyText = accepted.text
                                    notice = accepted.notice
                                },
                                Modifier.fillMaxWidth().testTag("add-key-input"),
                                singleLine = false,
                                maxLines = 5,
                                textStyle = EzerType.Body.copy(
                                    color = c.ink,
                                    fontFamily = if (showAddKey) FontFamily.Monospace else null,
                                ),
                                cursorBrush = SolidColor(c.accent),
                                visualTransformation = if (showAddKey) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                            )
                        }
                        // Live feedback
                        when {
                            parsedAdding.size > 1 -> Text(
                                KeyPoolCopy.detectedAdd(parsedAdding.size),
                                style = EzerType.Caption, color = c.ok,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                            newKeyText.isNotBlank() && !blocked -> Text(
                                S.settings.modelKeyOneReady,
                                style = EzerType.Caption, color = c.ok,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                            else -> ApiKeyNoticeNote(notice, tag = "add-key-notice")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val parsed = com.shlok.ezer.core.model.KeyPoolManager.shared.parseKeys(newKeyText.trim())
                        if (blocked || parsed.isEmpty() || !parsed.all { ApiKeyText.isHeaderLegal(it) }) return@TextButton
                        addingKey = false
                        actions.addKey(newKeyText.trim())
                    },
                    enabled = newKeyText.isNotBlank() && !blocked,
                ) { Text(KeyPoolCopy.addConfirm(parsedAdding.size, ModelsCopy.SAVE)) }
            },
            dismissButton = { TextButton({ addingKey = false }) { Text(ModelSetupCopy.CANCEL) } },
        )
    }
    if (confirmDelete) {
        EzerDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(ModelsCopy.deleteTitle(ModelsCopy.providerName(p))) },
            text = { Text(ModelsCopy.deleteBody(ui.rolesOf(p), actions.voiceUsage(p.id))) },
            confirmButton = {
                TextButton({
                    confirmDelete = false
                    actions.remove()
                }, Modifier.testTag("confirm-delete")) { Text(ModelsCopy.DELETE_CONFIRM, color = c.bad) }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text(ModelSetupCopy.CANCEL) } },
        )
    }
}

@Composable
internal fun ProviderRenameDialog(current: String?, onDismiss: () -> Unit, onConfirm: (String?) -> Unit) {
    var text by remember { mutableStateOf(current.orEmpty()) }
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(S.settings.providerRenameTitle) },
        text = {
            EzerTextField(
                value = text,
                onValueChange = { text = nicknameInput(it) },
                modifier = Modifier.fillMaxWidth().testTag("provider-rename-input"),
                singleLine = true,
                label = { Text(S.settings.providerNicknameLabel) },
                placeholder = { Text(S.settings.providerNicknameHint) },
            )
        },
        confirmButton = {
            TextButton({ onConfirm(Provider.cleanNickname(text)) }, modifier = Modifier.testTag("provider-rename-save")) {
                Text(ModelsCopy.SAVE)
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(ModelSetupCopy.CANCEL) } },
    )
}

@Composable
internal fun ProviderBaseUrlDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> BaseUrlUpdate) {
    val c = EzerTheme.colors
    var text by remember { mutableStateOf(current) }
    var saveError by remember { mutableStateOf<BaseUrlUpdate?>(null) }
    val problem = baseUrlProblem(text)
    val errorText = when {
        problem != null && text.isNotBlank() -> problem
        saveError == BaseUrlUpdate.Duplicate -> S.settings.providerUrlDuplicate
        saveError == BaseUrlUpdate.SaveFailed || saveError == BaseUrlUpdate.Unsupported -> S.settings.providerUrlSaveFailed
        saveError == BaseUrlUpdate.Invalid -> S.settings.providerUrlInvalid
        else -> null
    }
    val warnUnencrypted = problem == null && LocalHosts.unencryptedRemote(text)
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(S.settings.providerEditUrlTitle) },
        text = {
            KeyboardDismissArea {
                Column(Modifier.fillMaxWidth()) {
                    EzerTextField(
                        value = text,
                        onValueChange = {
                            text = it
                            saveError = null
                        },
                        modifier = Modifier.fillMaxWidth().keepsKeyboard().testTag("provider-url-input"),
                        singleLine = true,
                        isError = errorText != null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                        label = { Text(ModelsCopy.BASE_URL) },
                        placeholder = { Text(S.settings.providerUrlEditHint) },
                        trailingIcon = {
                            if (text.isNotEmpty()) {
                                FieldClearButton(S.design.clear, { text = ""; saveError = null })
                            }
                        },
                        supportingText = errorText?.let { msg -> { Text(msg) } }
                            ?: if (warnUnencrypted) {
                                { Text(S.settings.modelUrlUnencrypted, color = c.warn) }
                            } else {
                                null
                            },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val result = onSave(text)
                    if (result == BaseUrlUpdate.Updated || result == BaseUrlUpdate.Unchanged) {
                        onDismiss()
                    } else {
                        saveError = result
                    }
                },
                enabled = problem == null,
                modifier = Modifier.testTag("provider-url-save"),
            ) {
                Text(ModelsCopy.SAVE)
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(ModelSetupCopy.CANCEL) } },
    )
}
