package com.shlok.ezer.calls.ui

import com.shlok.ezer.ui.components.fieldName
import com.shlok.ezer.ui.components.EzerSlider
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import com.shlok.ezer.ui.components.EzerTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.input.KeyboardType
import com.shlok.ezer.ui.components.EzerDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.settings.VoiceSettings
import com.shlok.ezer.voice.ui.listenUnusableForCalls
import com.shlok.ezer.voice.ui.usableForCalls
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.PageIntro
import com.shlok.ezer.ui.components.PillTone
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.SegmentedControl
import com.shlok.ezer.ui.components.StatusPill
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.voice.model.CallEngine
import com.shlok.ezer.voice.model.SttSelection
import com.shlok.ezer.voice.model.ThinkModel
import com.shlok.ezer.voice.model.VoiceCatalogSnapshot
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import com.shlok.ezer.voice.model.VoiceSelections
import com.shlok.ezer.voice.model.VoiceVoices
import com.shlok.ezer.voice.model.VoiceCapability
import com.shlok.ezer.voice.ui.VoiceOption
import com.shlok.ezer.voice.ui.voiceOptions
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.fallbackChain
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.settings.providerLabel
import java.util.Locale
import kotlin.math.roundToInt
import com.shlok.ezer.ui.components.Page
import com.shlok.ezer.voice.ui.nameOf
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.voiceEngine
import com.shlok.ezer.strings.calls

/** The listen choices a call picker offers: cloud speech-to-text, plus offline packs that can keep up with a call. */
internal fun callListenOptions(snapshot: VoiceCatalogSnapshot, providers: List<Provider>): List<VoiceOption> =
    voiceOptions(VoiceCapability.STT, snapshot, providers).filter { it.ref.usableForCalls() }

internal fun thinkFallbackHint(think: ThinkModel): String? = when (think) {
    ThinkModel.Light -> S.calls.callModeThinkLightNote
    ThinkModel.Main, ThinkModel.Own -> null
}

@Composable
internal fun callThinkSummary(
    store: ProviderStore,
    configs: List<com.shlok.ezer.settings.ProviderConfig>,
    roles: com.shlok.ezer.settings.RoleChoices,
    s: VoiceSelections,
): Pair<String, String?> {
    val label = when (s.think) {
        ThinkModel.Own -> {
            val cfg = s.thinkOwnConfigId?.let { id -> configs.firstOrNull { it.id == id } }
            if (cfg != null) {
                val pName = store.provider(cfg.providerId)?.let { providerLabel(it) }
                if (!pName.isNullOrBlank()) "$pName · ${cfg.model}" else cfg.model
            } else {
                S.voiceEngine.hubNone
            }
        }
        ThinkModel.Main -> S.calls.callModeThinkMain
        ThinkModel.Light -> S.calls.callModeThinkLight
    }
    val backupCount = when (s.think) {
        ThinkModel.Own -> s.thinkOwnFallbacks.count { id -> id != s.thinkOwnConfigId && configs.any { it.id == id } }
        ThinkModel.Main -> store.fallbackChain(ModelRole.Main).size
        ThinkModel.Light -> {
            val lightCount = store.fallbackChain(ModelRole.Light).size
            if (roles.resolve(ModelRole.Light) != null) lightCount
            else store.fallbackChain(ModelRole.Main).size
        }
    }
    val subtitle = if (s.thinkUseFallbackChain && backupCount > 0) {
        "$label · ${S.calls.callThinkBackupsBadge(count = backupCount)}"
    } else {
        label
    }
    val detail = thinkFallbackHint(s.think)
    return subtitle to detail
}

internal fun silenceSeconds(ms: Int): String = String.format(Locale.getDefault(), "%.1f", ms / 1000f)

@Composable
fun CallModeScreen(
    onBack: () -> Unit,
    onOpenStt: () -> Unit,
    onOpenThink: () -> Unit = {},
    onOpenTts: () -> Unit,
    onOpenRealtime: () -> Unit,
) {
    val context = LocalContext.current
    val voiceModels = remember { VoiceModelEnvironment.get(context) }
    val catalog = voiceModels.catalog
    val snapshot by catalog.state.collectAsStateWithLifecycle()
    val voice by remember { VoiceSettings.get(context) }.state.collectAsStateWithLifecycle()
    val store = remember { ProviderStore.get(context) }
    val configs by store.configs.collectAsStateWithLifecycle()
    val roles by store.roles.collectAsStateWithLifecycle()
    val s = snapshot.selections
    val engine = s.resolvedEngine
    val c = EzerTheme.colors
    Page(S.voiceEngine.hubCallMode, onBack) {
        PageIntro(S.calls.callModeLead)
        GroupCard {
            RadioRow(
                S.calls.callModeStandard, engine == CallEngine.Standard,
                onClick = { catalog.setCallStyle(engine = CallEngine.Standard) },
                note = S.calls.callModeStandardSub, first = true,
                modifier = Modifier.testTag("call-mode-standard"),
            ) { StatusPill(S.calls.callModeRecommended, PillTone.Ok) }
            RadioRow(
                S.calls.callModeRealtime, engine == CallEngine.Realtime,
                onClick = { catalog.setCallStyle(engine = CallEngine.Realtime) },
                note = S.calls.callModeRealtimeSub,
                modifier = Modifier.testTag("call-mode-realtime"),
            )
        }
        if (engine == CallEngine.Standard) {
            val listenBad = s.listenUnusableForCalls()
            GroupLabel(S.calls.callModeSteps)
            GroupCard {
                ListRow(
                    EzerIcons.Mic, S.calls.callModeListen,
                    (s.stt as? SttSelection.Model)?.let { snapshot.nameOf(it.ref) } ?: S.voiceEngine.sourceDevice,
                    first = true, onClick = onOpenStt,
                    detail = if (listenBad) S.calls.callModeListenDevice else null, detailColor = c.warn,
                    modifier = Modifier.testTag("call-mode-listen"),
                ) { RowChevron() }
                val thinkSummary = callThinkSummary(store, configs, roles, s)
                val thinkReady = remember(s, configs, roles) {
                    com.shlok.ezer.frontdesk.resolveDeskModelList(store, s).isNotEmpty()
                }
                ListRow(
                    EzerIcons.Cube,
                    S.calls.callModeThink,
                    subtitle = thinkSummary.first,
                    detail = thinkSummary.second,
                    onClick = onOpenThink,
                    modifier = Modifier.testTag("call-mode-think"),
                ) {
                    if (!thinkReady) StatusPill(S.voiceEngine.hubSetup, PillTone.Warn)
                    RowChevron()
                }
                val speakName = snapshot.nameOf(s.tts) ?: S.voiceEngine.hubNone
                ListRow(
                    EzerIcons.Sound, S.calls.callModeSpeak,
                    if (s.tts != null && voice.voice.isNotBlank()) "$speakName · ${VoiceVoices.label(voice.voice)}" else speakName,
                    onClick = onOpenTts, modifier = Modifier.testTag("call-mode-speak"),
                ) {
                    if (s.tts == null) StatusPill(S.voiceEngine.hubSetup, PillTone.Warn)
                    RowChevron()
                }
            }
            GroupLabel(S.calls.callModeRhythm)
            GroupCard {
                var dragging by remember(s.silenceMs) { mutableFloatStateOf(s.silenceMs.toFloat()) }
                ListRow(null, S.calls.callModeSilence,
                    S.calls.callModeSilenceSub(seconds = silenceSeconds(dragging.roundToInt())), first = true)
                Column(Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset)) {
                    EzerSlider(
                        value = dragging,
                        onValueChange = { dragging = (it / 250f).roundToInt() * 250f },
                        onDone = { catalog.setCallStyle(silenceMs = dragging.roundToInt()) },
                        range = VoiceSelections.MIN_SILENCE_MS.toFloat()..VoiceSelections.MAX_SILENCE_MS.toFloat(),
                        modifier = Modifier.testTag("call-silence"),
                    )
                }
                ListRow(null, S.calls.callModeBarge, note = S.calls.callModeBargeSub) {
                    EzerSwitch(s.bargeIn, { catalog.setCallStyle(bargeIn = it) }, Modifier.testTag("call-barge-in"))
                }
            }
        } else {
            GroupLabel(S.calls.callModeRealtimeModel)
            GroupCard(note = S.calls.callModeRealtimeNote) {
                val name = snapshot.nameOf(s.realtime)
                ListRow(EzerIcons.Handset, S.calls.callModeRealtimeModel, name ?: S.voiceEngine.hubNone,
                    first = true, onClick = onOpenRealtime, modifier = Modifier.testTag("call-mode-realtime-model")) {
                    if (name == null) StatusPill(S.voiceEngine.hubSetup, PillTone.Warn)
                    RowChevron()
                }
            }
        }
        IdleHangup(s.idleMinutes) { catalog.setCallStyle(idleMinutes = it) }
    }
}

internal sealed interface IdleChoice {
    data class Preset(val minutes: Int) : IdleChoice
    data class Custom(val minutes: Int) : IdleChoice
    data object Never : IdleChoice
}

internal fun idleChoiceOf(minutes: Int): IdleChoice = when {
    minutes <= VoiceSelections.NEVER_IDLE -> IdleChoice.Never
    minutes in VoiceSelections.IDLE_PRESETS -> IdleChoice.Preset(minutes)
    else -> IdleChoice.Custom(minutes)
}

internal fun customIdleMinutes(text: String): Int? =
    text.trim().toIntOrNull()?.takeIf { it in VoiceSelections.MIN_IDLE_MINUTES..VoiceSelections.MAX_IDLE_MINUTES }

@Composable
private fun IdleHangup(minutes: Int, onChange: (Int) -> Unit) {
    val choice = idleChoiceOf(minutes)
    var editing by rememberSaveable { mutableStateOf(false) }
    GroupLabel(S.calls.callModeIdle)
    GroupCard(note = S.calls.callModeIdleNote) {
        VoiceSelections.IDLE_PRESETS.forEachIndexed { i, preset ->
            RadioRow(
                S.calls.callModeIdleMinutes(minutes = preset), choice == IdleChoice.Preset(preset),
                onClick = { onChange(preset) }, first = i == 0, modifier = Modifier.testTag("call-idle-$preset"),
            )
        }
        RadioRow(
            S.calls.callModeIdleCustom, choice is IdleChoice.Custom,
            onClick = { editing = true },
            subtitle = (choice as? IdleChoice.Custom)?.let { S.calls.callModeIdleCustomSub(minutes = it.minutes) },
            modifier = Modifier.testTag("call-idle-custom"),
        ) { RowChevron() }
        RadioRow(
            S.calls.callModeIdleNever, choice == IdleChoice.Never,
            onClick = { onChange(VoiceSelections.NEVER_IDLE) }, modifier = Modifier.testTag("call-idle-never"),
        )
    }
    if (editing) {
        CustomIdleDialog(
            initial = (choice as? IdleChoice.Custom)?.minutes ?: (choice as? IdleChoice.Preset)?.minutes ?: VoiceSelections.DEFAULT_IDLE_MINUTES,
            onDismiss = { editing = false },
            onSave = { onChange(it); editing = false },
        )
    }
}

@Composable
private fun CustomIdleDialog(initial: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial.toString()) }
    val value = customIdleMinutes(text)
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(S.calls.callModeIdleDialogTitle) },
        text = {
            EzerTextField(
                text, { text = it.filter(Char::isDigit).take(3) },
                modifier = Modifier.fillMaxWidth().fieldName(S.calls.callModeIdleDialogTitle).testTag("call-idle-custom-input"),
                singleLine = true,
                supportingText = { Text(S.calls.callModeIdleDialogHint) },
                isError = text.isNotEmpty() && value == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        },
        confirmButton = {
            TextButton(onClick = { value?.let(onSave) }, enabled = value != null, modifier = Modifier.testTag("call-idle-custom-save")) {
                Text(S.design.save)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(S.design.cancel) } },
    )
}
