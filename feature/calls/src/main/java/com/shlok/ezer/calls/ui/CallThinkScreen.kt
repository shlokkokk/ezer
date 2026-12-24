package com.shlok.ezer.calls.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.frontdesk.resolveDeskModel
import com.shlok.ezer.frontdesk.resolveDeskModelList
import com.shlok.ezer.settings.ModelOption
import com.shlok.ezer.settings.ModelOptions
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.ensureConfigId
import com.shlok.ezer.settings.fallbackChain
import com.shlok.ezer.settings.providerLabel
import com.shlok.ezer.ui.components.Page
import com.shlok.ezer.ui.components.ActionSheet
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.PillTone
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.SearchField
import com.shlok.ezer.ui.components.SheetAction
import com.shlok.ezer.ui.components.StatusPill
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.voice.model.ThinkModel
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import com.shlok.ezer.voice.model.VoiceSelections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.voiceEngine
import com.shlok.ezer.strings.calls

private enum class PickerMode { OwnPrimary, OwnBackup }

private sealed interface TestStatus {
    data object Idle : TestStatus
    data object Running : TestStatus
    data class Ok(val model: String, val ms: Long) : TestStatus
    data class Failed(val message: String) : TestStatus
}

/**
 * Call mode → Think configuration screen.
 * Supports Own model (+ its own ordered failover chain), Use Main model, or Use Light model,
 * with a toggle to also include the source's configured failover chain, plus a live model test.
 */
@Composable
fun CallThinkScreen(
    store: ProviderStore,
    onBack: () -> Unit,
    onOpenModels: () -> Unit,
) {
    val context = LocalContext.current
    val catalog = remember { VoiceModelEnvironment.get(context).catalog }
    val snapshot by catalog.state.collectAsStateWithLifecycle()
    val providers by store.providers.collectAsStateWithLifecycle()
    val configs by store.configs.collectAsStateWithLifecycle()
    val roles by store.roles.collectAsStateWithLifecycle()
    val s = snapshot.selections
    val c = EzerTheme.colors
    val scope = rememberCoroutineScope()

    var pickerMode by remember { mutableStateOf<PickerMode?>(null) }
    var editingBackupIndex by remember { mutableStateOf<Int?>(null) }
    var testStatus by remember { mutableStateOf<TestStatus>(TestStatus.Idle) }

    val mainCfg = remember(configs, roles) { roles.resolve(ModelRole.Main)?.let { id -> configs.firstOrNull { it.id == id } } }
    val lightCfg = remember(configs, roles) { roles.resolve(ModelRole.Light)?.let { id -> configs.firstOrNull { it.id == id } } }
    val ownCfg = remember(configs, s.thinkOwnConfigId) { s.thinkOwnConfigId?.let { id -> configs.firstOrNull { it.id == id } } }
    val ownBackups = remember(configs, s.thinkOwnConfigId, s.thinkOwnFallbacks) {
        s.thinkOwnFallbacks.mapNotNull { id ->
            if (id == s.thinkOwnConfigId) null else configs.firstOrNull { it.id == id }
        }
    }

    val activeBackupCount = remember(s, configs, roles) {
        when (s.think) {
            ThinkModel.Own -> ownBackups.size
            ThinkModel.Main -> store.fallbackChain(ModelRole.Main).size
            ThinkModel.Light -> {
                if (lightCfg != null) store.fallbackChain(ModelRole.Light).size
                else store.fallbackChain(ModelRole.Main).size
            }
        }
    }
    val resolvedModelsCount = remember(s, configs, roles) {
        resolveDeskModelList(store, s).size
    }

    Page(S.calls.callModeThink, onBack) {
        Text(
            S.calls.callThinkLead,
            Modifier.padding(top = 4.dp, bottom = 8.dp),
            style = EzerType.Body,
            color = c.ink2,
        )

        GroupLabel(S.calls.callThinkSourceLabel)
        GroupCard {
            RadioRow(
                S.calls.callThinkSourceOwn,
                selected = s.think == ThinkModel.Own,
                onClick = { catalog.setCallStyle(think = ThinkModel.Own); testStatus = TestStatus.Idle },
                subtitle = ownCfg?.let { formatConfigLabel(store, it) } ?: S.calls.callThinkOwnNone,
                first = true,
                modifier = Modifier.testTag("call-think-source-own"),
            )
            RadioRow(
                S.calls.callThinkSourceMain,
                selected = s.think == ThinkModel.Main,
                onClick = { catalog.setCallStyle(think = ThinkModel.Main); testStatus = TestStatus.Idle },
                subtitle = mainCfg?.let { formatConfigLabel(store, it) } ?: S.calls.callThinkMainMissing,
                modifier = Modifier.testTag("call-think-source-main"),
            )
            RadioRow(
                S.calls.callThinkSourceLight,
                selected = s.think == ThinkModel.Light,
                onClick = { catalog.setCallStyle(think = ThinkModel.Light); testStatus = TestStatus.Idle },
                subtitle = lightCfg?.let { formatConfigLabel(store, it) } ?: S.calls.callThinkLightMissing,
                modifier = Modifier.testTag("call-think-source-light"),
            )
        }

        AnimatedVisibility(
            visible = s.think == ThinkModel.Own,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column {
                GroupLabel(S.calls.callThinkOwnPrimary)
                GroupCard {
                    ListRow(
                        EzerIcons.Spark,
                        ownCfg?.model ?: S.calls.callThinkPickModel,
                        subtitle = ownCfg?.let { store.provider(it.providerId)?.let { p -> providerLabel(p) } },
                        first = true,
                        onClick = { pickerMode = PickerMode.OwnPrimary },
                        modifier = Modifier.testTag("call-think-own-primary"),
                    ) {
                        if (ownCfg == null) StatusPill(S.voiceEngine.hubSetup, PillTone.Warn)
                        RowChevron()
                    }
                }

                GroupLabel(S.calls.callThinkBackupsTitle)
                GroupCard(note = S.calls.callThinkBackupsNote(most = VoiceSelections.MAX_THINK_FALLBACKS)) {
                    ownBackups.forEachIndexed { index, cfg ->
                        ListRow(
                            null,
                            cfg.model,
                            subtitle = store.provider(cfg.providerId)?.let { providerLabel(it) },
                            first = index == 0,
                            onClick = { editingBackupIndex = index },
                            modifier = Modifier.testTag("call-think-backup-$index"),
                        ) { RowChevron() }
                    }
                    if (ownCfg != null && ownBackups.size < VoiceSelections.MAX_THINK_FALLBACKS) {
                        ListRow(
                            EzerIcons.Plus,
                            S.calls.callThinkAddBackup,
                            first = ownBackups.isEmpty(),
                            titleColor = c.ink,
                            tone = TileTone.Accent,
                            onClick = { pickerMode = PickerMode.OwnBackup },
                            modifier = Modifier.testTag("call-think-add-backup"),
                        )
                    }
                }
            }
        }

        GroupLabel(S.calls.callThinkFailoverSection)
        GroupCard(note = S.calls.callThinkUseFallbackNote) {
            val backupSummary = if (activeBackupCount > 0) {
                S.calls.callThinkUseFallbackCount(count = activeBackupCount)
            } else {
                S.calls.callThinkUseFallbackEmpty
            }
            ListRow(
                EzerIcons.Shield,
                S.calls.callThinkUseFallback,
                subtitle = backupSummary,
                first = true,
                modifier = Modifier.testTag("call-think-use-fallback"),
            ) {
                EzerSwitch(s.thinkUseFallbackChain, {
                    catalog.setThinkUseFallbackChain(it)
                    testStatus = TestStatus.Idle
                })
            }
            if (s.think != ThinkModel.Own) {
                ListRow(
                    EzerIcons.Spark,
                    S.calls.callThinkManageModels,
                    onClick = onOpenModels,
                    modifier = Modifier.testTag("call-think-manage-models"),
                ) { RowChevron() }
            }
        }

        GroupLabel(S.calls.callThinkTestSection)
        GroupCard {
            val isRunning = testStatus is TestStatus.Running
            ListRow(
                EzerIcons.Check,
                S.calls.callThinkTest,
                subtitle = when (val st = testStatus) {
                    TestStatus.Idle -> null
                    TestStatus.Running -> S.calls.callThinkTesting
                    is TestStatus.Ok -> S.calls.callThinkTestOk(model = st.model, milliseconds = st.ms)
                    is TestStatus.Failed -> st.message
                },
                first = true,
                tone = when (testStatus) {
                    is TestStatus.Ok -> TileTone.Ok
                    is TestStatus.Failed -> TileTone.Bad
                    else -> TileTone.Neutral
                },
            ) {
                val resources = androidx.compose.ui.platform.LocalResources.current
                EzerButton(
                    if (isRunning) S.calls.callThinkTesting else S.calls.callThinkTest,
                    onClick = {
                        if (isRunning) return@EzerButton
                        testStatus = TestStatus.Running
                        scope.launch {
                            val start = System.currentTimeMillis()
                            val model = resolveDeskModel(store, s)
                            if (model == null) {
                                testStatus = TestStatus.Failed(S.calls.callThinkNotConfigured)
                                return@launch
                            }
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    model.complete(
                                        system = "Reply with OK.",
                                        messages = listOf(Message(Role.User, listOf(Part.Text("OK")), Author.Ezer)),
                                        tools = emptyList(),
                                    )
                                }
                            }
                            val elapsed = System.currentTimeMillis() - start
                            testStatus = result.fold(
                                onSuccess = {
                                    TestStatus.Ok(model.name.ifBlank { ownCfg?.model ?: "OK" }, elapsed)
                                },
                                onFailure = { err ->
                                    TestStatus.Failed(err.message ?: S.design.opFailed)
                                },
                            )
                        }
                    },
                    enabled = !isRunning && resolvedModelsCount > 0,
                    kind = ButtonKind.Primary,
                    size = ButtonSize.Small,
                    modifier = Modifier.testTag("call-think-test-btn"),
                )
            }
        }
    }

    editingBackupIndex?.let { index ->
        val cfg = ownBackups.getOrNull(index)
        if (cfg != null) {
            val actions = buildList {
                if (index > 0) {
                    add(SheetAction(S.calls.callThinkMoveUp) {
                        val fromRaw = s.thinkOwnFallbacks.indexOf(cfg.id)
                        val toRaw = s.thinkOwnFallbacks.indexOf(ownBackups[index - 1].id)
                        if (fromRaw >= 0 && toRaw >= 0) catalog.moveThinkFallback(fromRaw, toRaw)
                    })
                }
                if (index < ownBackups.lastIndex) {
                    add(SheetAction(S.calls.callThinkMoveDown) {
                        val fromRaw = s.thinkOwnFallbacks.indexOf(cfg.id)
                        val toRaw = s.thinkOwnFallbacks.indexOf(ownBackups[index + 1].id)
                        if (fromRaw >= 0 && toRaw >= 0) catalog.moveThinkFallback(fromRaw, toRaw)
                    })
                }
                add(SheetAction(S.platform.confirmDelete, destructive = true) {
                    // Find actual index in s.thinkOwnFallbacks in case stale IDs were filtered
                    val rawIndex = s.thinkOwnFallbacks.indexOf(cfg.id)
                    if (rawIndex >= 0) catalog.removeThinkFallback(rawIndex)
                })
            }
            ActionSheet(
                formatConfigLabel(store, cfg),
                actions,
                onDismiss = { editingBackupIndex = null },
            )
        }
    }

    pickerMode?.let { mode ->
        val excludedKeys = remember(mode, ownCfg, ownBackups) {
            if (mode == PickerMode.OwnPrimary) emptySet()
            else buildSet {
                ownCfg?.let { add(it.providerId to it.model) }
                ownBackups.forEach { add(it.providerId to it.model) }
            }
        }
        ThinkModelPickerDialog(
            providers = providers,
            configs = configs,
            excludedKeys = excludedKeys,
            onDismiss = { pickerMode = null },
            onOpenModels = {
                pickerMode = null
                onOpenModels()
            },
            onPick = { provider, option ->
                val cfgId = store.ensureConfigId(provider.id, option.id, option.capabilities)
                if (cfgId != null) {
                    if (mode == PickerMode.OwnPrimary) {
                        catalog.setThinkOwnModel(cfgId)
                    } else {
                        catalog.addThinkFallback(cfgId)
                    }
                    testStatus = TestStatus.Idle
                }
                pickerMode = null
            },
        )
    }
}

private fun formatConfigLabel(store: ProviderStore, cfg: ProviderConfig): String {
    val providerName = store.provider(cfg.providerId)?.let { providerLabel(it) }
    return if (!providerName.isNullOrBlank()) "$providerName · ${cfg.model}" else cfg.model
}

@Composable
private fun ThinkModelPickerDialog(
    providers: List<Provider>,
    configs: List<ProviderConfig>,
    excludedKeys: Set<Pair<String, String>>,
    onDismiss: () -> Unit,
    onOpenModels: () -> Unit,
    onPick: (Provider, ModelOption) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val normalized = query.trim().lowercase()
    val grouped = remember(providers, configs, excludedKeys, normalized) {
        providers.mapNotNull { provider ->
            val opts = ModelOptions.ofProvider(provider, configs)
                .filter { opt -> (provider.id to opt.id) !in excludedKeys }
                .filter { opt ->
                    normalized.isEmpty() ||
                        opt.id.lowercase().contains(normalized) ||
                        opt.displayName.lowercase().contains(normalized) ||
                        providerLabel(provider).lowercase().contains(normalized)
                }
            if (opts.isEmpty()) null else provider to opts
        }
    }

    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(S.calls.callThinkPickModel) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                SearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = S.calls.callThinkSearchModels,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )
                if (grouped.isEmpty()) {
                    Text(
                        if (providers.isEmpty()) S.calls.callThinkNoProviders
                            else S.calls.callThinkNoMatchingModels,
                        style = EzerType.Body,
                        color = EzerTheme.colors.ink3,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                } else {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        grouped.forEach { (provider, opts) ->
                            GroupLabel(providerLabel(provider))
                            GroupCard {
                                opts.forEachIndexed { idx, opt ->
                                    ListRow(
                                        null,
                                        opt.id,
                                        subtitle = opt.displayName.takeIf { it.isNotBlank() && it != opt.id },
                                        first = idx == 0,
                                        onClick = { onPick(provider, opt) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onOpenModels) {
                Text(S.calls.callThinkManageModels)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(S.design.cancel)
            }
        },
    )
}
