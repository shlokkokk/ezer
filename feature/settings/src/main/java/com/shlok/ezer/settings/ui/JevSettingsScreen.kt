package com.shlok.ezer.settings.ui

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
    BackHandler(onBack = onBack)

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
        }, onBack = onBack,
        keys = savedKeys,
        rejectedKeys = rejectedKeys intersect savedKeys.toSet(),
        onReactivate = settings::reactivateKeys,
    )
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
) {
    var showKey by remember { mutableStateOf(false) }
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
                TextButton({ showKey = !showKey }) { Text(if (showKey) S.design.hide else S.design.show) }
            }
        }
        DetailNote("", S.settings.jevDetails, Modifier.padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, bottom = 12.dp))
        if (!canSave) {
            FooterNote(
                if (aiPlatformUnsupported) S.settings.jevAiplatformUnsupported else S.settings.jevInvalid,
                Modifier.testTag("jev-invalid"),
                color = EzerTheme.colors.warn,
            )
        }
        if (keys.isNotEmpty()) {
            KeyPoolSection(keys, showKey, onToggleShow = { showKey = !showKey }, onRemove = null, onAdd = null,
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
    }
}
