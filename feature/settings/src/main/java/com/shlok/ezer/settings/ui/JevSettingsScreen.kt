package com.shlok.ezer.settings.ui

import com.shlok.ezer.ui.components.pageStart
import com.shlok.ezer.ui.components.rememberReveal
import com.shlok.ezer.ui.components.rememberLeave
import com.shlok.ezer.ui.components.SheetAction
import com.shlok.ezer.ui.components.ActionSheet
import com.shlok.ezer.ui.components.BackupList
import com.shlok.ezer.ui.components.BackupItem
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.model.decision.DecisionConfig
import com.shlok.ezer.core.model.decision.DecisionModel
import com.shlok.ezer.core.model.decision.DecisionProtocol
import com.shlok.ezer.settings.DecisionSettings
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.DetailNote
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.InputRow
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.SelectChip
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import com.shlok.ezer.settings.ui.models.KeyPoolSection
import com.shlok.ezer.settings.ui.models.choose
import com.shlok.ezer.settings.ui.models.edit
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.settings

enum class JevPreset(val endpoint: String?, val model: String?, val protocol: DecisionProtocol?) {
    Google(DecisionConfig.GOOGLE_ENDPOINT, DecisionConfig.GOOGLE_MODEL, DecisionProtocol.Google),
    TypeSafe(DecisionConfig.TYPE_SAFE_ENDPOINT, DecisionConfig.TYPE_SAFE_MODEL, DecisionProtocol.SystemOne),
    OpenRouter(DecisionConfig.OPEN_ROUTER_ENDPOINT, DecisionConfig.OPEN_ROUTER_MODEL, DecisionProtocol.SystemOne),
    Custom(null, null, null);

    companion object {
        fun of(config: DecisionConfig) = entries.firstOrNull { it.endpoint == config.endpoint && it.model == config.model } ?: Custom
    }
}

/** This probe only sends this fixed synthetic message; no conversation, screen or saved memory is consulted. */
internal suspend fun testDecisionConnection(model: DecisionModel): Boolean {
    val result = model.choose(JsonPrimitive("Hello!"), "Classify this synthetic test message.",
        linkedMapOf("greeting" to "A greeting", "other" to "Anything else"), null)
    return result.choice == "greeting"
}

enum class JevNotice(val text: () -> String, val good: Boolean) {
    Saved(S.settings::jevSaved, true), SaveFailed(S.settings::jevSaveFailed, false),
    TestPassed(S.settings::jevTestSuccess, true), TestFailed(S.settings::jevTestFailed, false),
}

@Composable
fun JevSettingsScreen(settings: DecisionSettings, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var config by remember(settings) { mutableStateOf(settings.state.value) }
    // Secrets deliberately stay out of rememberSaveable and the saved-state bundle.
    var keyInput by remember(settings) { mutableStateOf(JevKeyInput.atStart(settings)) }
    val key = keyInput.text
    var preset by remember(settings) { mutableStateOf(JevPreset.of(config)) }
    var savedKeys by remember(settings) { mutableStateOf(settings.explicitKeys()) }
    val rejectedKeys by settings.rejectedKeys.collectAsStateWithLifecycle(emptySet())
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<JevNotice?>(null) }
    val stored by settings.state.collectAsStateWithLifecycle()
    var storedKey by remember(settings) { mutableStateOf(keyInput.explicit) }
    val leave = rememberLeave(!busy && (config != stored || keyInput.explicit != storedKey), onLeave = onBack)
    BackHandler(onBack = leave)

    fun edit(next: DecisionConfig) {
        if (!busy) {
            val endpointChanged = next.endpoint != config.endpoint
            val modelChanged = next.model != config.model
            if (endpointChanged) keyInput = keyInput.endpointChanged()
            if (endpointChanged || modelChanged) preset = JevPreset.of(next)
            config = if (endpointChanged || modelChanged) {
                next.copy(protocol = DecisionConfig.inferredProtocol(next.endpoint, next.model))
            } else {
                next
            }
            notice = null
        }
    }
    val aiPlatformUnsupported = DecisionConfig.isAiPlatformEndpoint(config.endpoint)
    val canSave = settings.canSave(config, keyInput.explicit) && !aiPlatformUnsupported
    val canTest = settings.canTest(config, keyInput.explicit) && !aiPlatformUnsupported
    JevSettingsContent(config, key, preset, busy, notice,
        canSave = canSave,
        canTest = canTest,
        aiPlatformUnsupported = aiPlatformUnsupported,
        onConfig = ::edit,
        onKey = { if (!busy) { keyInput = keyInput.typed(it); notice = null } },
        onPreset = { p ->
            if (!busy) {
                keyInput = if (p == JevPreset.Google) {
                    JevKeyInput.onGooglePreset(keyInput, settings.storedGeminiApiKey(),
                        endpointChanged = p.endpoint != null && p.endpoint != config.endpoint)
                } else {
                    JevKeyInput.onOtherPreset(keyInput, endpointChanged = p.endpoint != null && p.endpoint != config.endpoint)
                }
                preset = p
                val nextEndpoint = p.endpoint ?: config.endpoint
                val nextModel = p.model ?: config.model
                config = config.copy(
                    endpoint = nextEndpoint,
                    model = nextModel,
                    protocol = p.protocol ?: DecisionConfig.inferredProtocol(nextEndpoint, nextModel),
                )
                notice = null
            }
        },
        onSave = {
            if (!busy) {
                busy = true
                notice = null
                val next = config
                val apiKey = keyInput.explicit
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { settings.save(next, apiKey) }
                        config = settings.state.value
                        savedKeys = settings.explicitKeys()
                        keyInput = JevKeyInput.afterSave(
                            savedExplicit = apiKey,
                            savedIsGoogle = JevPreset.of(config) == JevPreset.Google,
                            storedGemini = settings.storedGeminiApiKey(),
                        )
                        storedKey = keyInput.explicit
                        notice = JevNotice.Saved
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { notice = JevNotice.SaveFailed }
                    finally { busy = false }
                }
            }
        },
        onTest = {
            if (!busy) {
                busy = true
                notice = null
                val next = config
                val apiKey = keyInput.explicit
                scope.launch {
                    try {
                        val ok = withContext(Dispatchers.IO) {
                            testDecisionConnection(settings.testModel(next, apiKey))
                        }
                        notice = if (ok) JevNotice.TestPassed else JevNotice.TestFailed
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { notice = JevNotice.TestFailed }
                    finally { busy = false }
                }
            }
        }, onBack = leave,
        keys = savedKeys,
        rejectedKeys = rejectedKeys intersect savedKeys.toSet(),
        onReactivate = settings::reactivateKeys,
        backups = { DecisionBackups(settings) },
    )
}

/** The decision services that take over, out of those a saved account can pay for. */
@Composable
private fun DecisionBackups(settings: DecisionSettings) {
    val scope = rememberCoroutineScope()
    val main by settings.state.collectAsStateWithLifecycle()
    val backups by settings.backups.collectAsStateWithLifecycle()
    if (!main.enabled) return
    var picking by remember { mutableStateOf<Int?>(null) }
    fun change(edit: (MutableList<Pair<DecisionConfig, String>>) -> Unit) {
        scope.launch(Dispatchers.IO) {
            runCatching { settings.saveBackups(settings.backupsWithKeys().toMutableList().also(edit)) }
        }
    }
    BackupList(
        backups.map { c -> BackupItem("${c.endpoint} ${c.model}", c.model, JevPreset.of(c).takeIf { it != JevPreset.Custom }?.name ?: c.endpoint) },
        DecisionSettings.MAX_BACKUPS, "decision-backup",
        onPick = { picking = it },
        onRemove = { slot -> change { if (slot in it.indices) it.removeAt(slot) } },
        onMove = { from, to -> change { if (from in it.indices && to in it.indices) it.add(to, it.removeAt(from)) } },
    )
    val slot = picking ?: return
    val offered = remember(main, slot) { decisionOffers(settings, main) }
    ActionSheet(
        S.settings.jevBackupPick,
        offered.map { (preset, config) ->
            SheetAction("${preset.name} · ${config.model}") {
                picking = null
                change { all ->
                    val at = all.removeAll { (c, _) -> c.endpoint == config.endpoint && c.model == config.model }.let { minOf(slot, all.size) }
                    if (at < all.size && slot < backups.size) all[at] = config to "" else all.add(config to "")
                }
            }
        }.ifEmpty { listOf(SheetAction(S.settings.jevBackupNone, searchable = false) { picking = null }) },
        onDismiss = { picking = null },
    )
}

/** The known services, without the one in use, whose key is already saved with an account. */
internal fun decisionOffers(settings: DecisionSettings, main: DecisionConfig): List<Pair<JevPreset, DecisionConfig>> =
    JevPreset.entries.mapNotNull { p ->
        val config = DecisionConfig(enabled = true, endpoint = p.endpoint ?: return@mapNotNull null, model = p.model ?: return@mapNotNull null, protocol = p.protocol ?: return@mapNotNull null)
        (p to config).takeIf { (config.endpoint != main.endpoint || config.model != main.model) && settings.canSave(config, "") }
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun JevSettingsContent(
    config: DecisionConfig, apiKey: String, preset: JevPreset, busy: Boolean, notice: JevNotice?,
    canSave: Boolean = DecisionSettings.valid(config, apiKey) && !DecisionConfig.isAiPlatformEndpoint(config.endpoint),
    canTest: Boolean = DecisionSettings.valid(config.copy(enabled = true), apiKey) && !DecisionConfig.isAiPlatformEndpoint(config.endpoint),
    aiPlatformUnsupported: Boolean = DecisionConfig.isAiPlatformEndpoint(config.endpoint),
    onConfig: (DecisionConfig) -> Unit, onKey: (String) -> Unit, onPreset: (JevPreset) -> Unit,
    onSave: () -> Unit, onTest: () -> Unit, onBack: () -> Unit,
    
    keys: List<String> = emptyList(),
    rejectedKeys: Set<String> = emptySet(),
    onReactivate: () -> Unit = {},
    backups: @Composable () -> Unit = {},
) {
    val reveal = rememberReveal(saved = true)
    val showKey = reveal.shown
    PageScaffold(S.settings.jevTitle, onBack, Modifier.imePadding()) {
        GroupCard(note = S.settings.jevPrivacy) {
            ListRow(EzerIcons.Route, S.settings.jevEnabled, first = true) {
                EzerSwitch(config.enabled, { onConfig(config.copy(enabled = it)) }, Modifier.testTag("jev-enabled"), enabled = !busy)
            }
        }
        GroupLabel(S.settings.jevProvider)
        FlowRow(Modifier.fillMaxWidth().padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            JevPreset.entries.forEach { p ->
                val label = when (p) {
                    JevPreset.Google -> "Google"
                    JevPreset.TypeSafe -> "TypeSafe"
                    JevPreset.OpenRouter -> "OpenRouter"
                    JevPreset.Custom -> S.settings.presetCustom
                }
                SelectChip(label, preset == p, { if (!busy) onPreset(p) }, Modifier.testTag("jev-preset-${p.name}"))
            }
        }
        val endpointNote = if (config.protocol == DecisionProtocol.Google) S.settings.jevGoogleEndpointNote else S.settings.jevEndpointNote
        GroupCard(note = endpointNote) {
            InputRow(S.settings.jevEndpoint, config.endpoint, { if (!busy) onConfig(config.copy(endpoint = it)) },
                DecisionConfig.GOOGLE_ENDPOINT, first = true, keyboard = KeyboardType.Uri, modifier = Modifier.testTag("jev-endpoint"))
            InputRow(S.settings.jevModel, config.model, { if (!busy) onConfig(config.copy(model = it)) },
                DecisionConfig.GOOGLE_MODEL, modifier = Modifier.testTag("jev-model"))
            InputRow("API Key", apiKey, { if (!busy) onKey(it) }, S.settings.modelKeyHint,
                keyboard = KeyboardType.Password, secret = !showKey, modifier = Modifier.testTag("jev-key")) {
                TextButton({ reveal.toggle() }) { Text(if (showKey) S.design.hide else S.design.show) }
            }
        }
        DetailNote("", S.settings.jevDetails, Modifier.padding(start = pageStart(), end = pageStart(), bottom = 12.dp))
        if (!canSave) {
            FooterNote(
                if (aiPlatformUnsupported) S.settings.jevAiplatformUnsupported else S.settings.jevInvalid,
                Modifier.testTag("jev-invalid"),
                color = EzerTheme.colors.warn,
            )
        }
        if (keys.isNotEmpty()) {
            KeyPoolSection(keys, showKey, onToggleShow = { reveal.toggle() }, onRemove = null, onAdd = null,
                rejected = rejectedKeys, onReactivate = onReactivate)
        }
        FooterNote(S.settings.jevApplyNote)
        EzerButton(S.design.save, onSave, Modifier.fillMaxWidth().testTag("jev-save"), enabled = canSave && !busy)
        Spacer(Modifier.height(10.dp))
        EzerButton(S.settings.jevTest, onTest,
            Modifier.fillMaxWidth().testTag("jev-test"), kind = ButtonKind.Secondary, enabled = canTest && !busy)
        Spacer(Modifier.height(10.dp))
        FooterNote(S.settings.jevTestNote)
        notice?.let { FooterNote(it.text(), Modifier.testTag("jev-result"),
            color = if (it.good) EzerTheme.colors.ok else EzerTheme.colors.warn) }
        backups()
    }
}
