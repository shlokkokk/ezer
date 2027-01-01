package com.shlok.ezer.calls.ui
import com.shlok.ezer.voice.*

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.shlok.ezer.calls.CallAudioConflicts
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.shlok.ezer.calls.CallActionResult
import com.shlok.ezer.calls.CallText
import com.shlok.ezer.calls.callText
import com.shlok.ezer.calls.CallAudioMode
import com.shlok.ezer.calls.CallConfig
import com.shlok.ezer.calls.CallRuntime
import com.shlok.ezer.calls.selectCallVoice
import com.shlok.ezer.voice.ui.callModeLine
import com.shlok.ezer.voice.ui.usableForCalls
import com.shlok.ezer.calls.selectPhoneVoice
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageIntro
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.SegmentedControl
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.voice.model.CallEngine
import com.shlok.ezer.voice.model.SttSelection
import com.shlok.ezer.voice.model.TtsSelectionController
import com.shlok.ezer.voice.model.VoiceCapability
import com.shlok.ezer.voice.model.VoiceCatalogSnapshot
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import com.shlok.ezer.voice.model.VoiceVoices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.shlok.ezer.voice.ui.VoiceCatalogViewModel
import com.shlok.ezer.voice.ui.VoiceMoreServices
import com.shlok.ezer.voice.ui.VoiceOptionList
import com.shlok.ezer.voice.ui.VoicePickerSheet
import com.shlok.ezer.voice.ui.ensureInCatalog
import com.shlok.ezer.voice.ui.modelOf
import com.shlok.ezer.voice.ui.nameOf
import com.shlok.ezer.voice.ui.rememberVoiceCatalogViewModel
import com.shlok.ezer.voice.ui.tryChoice
import com.shlok.ezer.voice.ui.voiceOptions
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.voiceEngine
import com.shlok.ezer.strings.calls

@Composable
internal fun CallVoiceScreen(runtime: CallRuntime, onBack: () -> Unit, onOpenServices: () -> Unit) {
    val context = LocalContext.current
    val voiceModels = remember { VoiceModelEnvironment.get(context) }
    val viewModel = rememberVoiceCatalogViewModel(voiceModels)
    val snapshot by runtime.realtimeCatalog.collectAsStateWithLifecycle()
    val providers by remember { ProviderStore.get(context) }.providers.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val failureText = S.calls.actionFailed
    val sample = S.voiceEngine.trySample
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<CallActionResult?>(null) }
    var voicesOpen by rememberSaveable { mutableStateOf(false) }
    val s = snapshot.selections
    val follows = s.callEngine == null && s.callStt == null && s.callTts == null && s.callRealtime == null
    val engine = s.resolvedCallEngine
    val sharedListen = (s.stt as? SttSelection.Model)?.ref?.takeIf { it.usableForCalls() }

    fun run(action: suspend () -> CallActionResult) {
        if (busy) return
        busy = true
        feedback = null
        scope.launch {
            try {
                feedback = action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                feedback = CallActionResult(false, e.callText() ?: CallText.raw(failureText))
            } finally {
                busy = false
            }
        }
    }

    PageScaffold(S.calls.voiceTitle, onBack, Modifier.testTag("call-voice")) {
        PageIntro(S.calls.voicePhoneLead)
        feedback?.let { CallFeedback(it) }
        GroupCard {
            val followBad = s.resolvedEngine == CallEngine.Standard && sharedListen == null
            RadioRow(
                S.calls.voiceFollowSettings, selected = follows, enabled = !busy, first = true,
                subtitle = followLine(snapshot),
                below = if (followBad) { { Text(S.calls.voiceDeviceWarn, style = EzerType.Hint, color = EzerTheme.colors.warn) } } else null,
                onClick = { if (!follows) run { runtime.selectPhoneVoice(null, null, null) } },
                modifier = Modifier.testTag("call-voice-follow"),
            )
            RadioRow(
                S.calls.voiceOwnSettings, selected = !follows, enabled = !busy,
                note = S.calls.voiceOwnSettingsSub,
                onClick = {
                    if (follows) run { runtime.selectPhoneVoice(engine, sharedListen, s.tts) }
                },
                modifier = Modifier.testTag("call-voice-own"),
            )
        }
        if (!follows) {
            GroupLabel(S.calls.voiceForCalls)
            SegmentedControl(
                listOf(S.calls.callModeStandard, S.calls.callModeRealtime),
                if (engine == CallEngine.Standard) 0 else 1,
                { i ->
                    val picked = if (i == 0) CallEngine.Standard else CallEngine.Realtime
                    if (picked != engine) run { runtime.selectPhoneVoice(picked, s.callStt, s.callTts, s.callTtsVoice) }
                },
                Modifier.padding(bottom = 12.dp), tags = listOf("call-engine-standard", "call-engine-realtime"),
            )
            if (engine == CallEngine.Standard) {
                val listen = s.callStt ?: sharedListen
                GroupLabel(S.calls.callModeListen)
                VoiceOptionList(
                    callListenOptions(snapshot, providers),
                    listen, S.voiceEngine.tryStt, viewModel,
                    onPick = { option -> run { runtime.selectPhoneVoice(CallEngine.Standard, viewModel.ensureInCatalog(option), s.callTts, s.callTtsVoice) } },
                    onTest = { option -> viewModel.tryChoice(option, sample) },
                    pickable = { !busy },
                )
                val speak = s.callTts ?: s.tts
                GroupLabel(S.calls.callModeSpeak)
                VoiceOptionList(
                    voiceOptions(VoiceCapability.TTS, snapshot, providers).filter { it.ref != TtsSelectionController.SYSTEM_TTS_REF },
                    speak, S.voiceEngine.tryTts, viewModel,
                    onPick = { option -> run { runtime.selectPhoneVoice(CallEngine.Standard, s.callStt, viewModel.ensureInCatalog(option), "") } },
                    onTest = { option -> viewModel.tryChoice(option, sample) },
                    pickable = { !busy },
                )
                val own = s.callTts
                val model = snapshot.modelOf(own)
                if (own != null && model != null) {
                    GroupCard(Modifier.padding(top = 8.dp)) {
                        ListRow(null, S.voiceEngine.voice, first = true, onClick = { voicesOpen = true },
                            modifier = Modifier.testTag("call-voice-tts-voice")) {
                            RowValue(if (s.callTtsVoice.isBlank()) S.voiceEngine.voiceDefault else VoiceVoices.label(model, s.callTtsVoice))
                            RowChevron()
                        }
                    }
                    if (voicesOpen) {
                        VoicePickerSheet(
                            VoiceVoices.withCurrent(VoiceVoices.tts(model), s.callTtsVoice),
                            onPick = { picked -> run { runtime.selectPhoneVoice(CallEngine.Standard, s.callStt, own, picked) } },
                            onDismiss = { voicesOpen = false },
                            model = model,
                        )
                    }
                }
            } else {
                RealtimeForCalls(runtime, snapshot, providers, viewModel, voiceModels, busy, voicesOpen, { voicesOpen = it }, ::run)
            }
        }
        VoiceMoreServices(onOpenServices)
    }
}

@Composable
private fun followLine(snapshot: VoiceCatalogSnapshot): String {
    val s = snapshot.selections
    val none = S.voiceEngine.hubNone
    return when (s.resolvedEngine) {
        CallEngine.Standard -> {
            val listen = (s.stt as? SttSelection.Model)?.let { snapshot.nameOf(it.ref) } ?: S.voiceEngine.sourceDevice
            S.calls.voiceListenSpeak(listen = listen, speak = snapshot.nameOf(s.tts) ?: none)
        }
        CallEngine.Realtime -> callModeLine(snapshot, CallEngine.Realtime)
    }
}

/** Phone calls' own realtime model and its voice. */
@Composable
private fun RealtimeForCalls(
    runtime: CallRuntime, snapshot: VoiceCatalogSnapshot, providers: List<com.shlok.ezer.settings.Provider>,
    viewModel: VoiceCatalogViewModel, voiceModels: VoiceModelEnvironment, busy: Boolean,
    voicesOpen: Boolean, setVoicesOpen: (Boolean) -> Unit, run: (suspend () -> CallActionResult) -> Unit,
) {
    val s = snapshot.selections
    val own = s.callRealtime
    val effective = own ?: s.realtime
    val options = voiceOptions(VoiceCapability.REALTIME, snapshot, providers)
    if (options.isNotEmpty()) GroupLabel(S.calls.callModeRealtimeModel)
    VoiceOptionList(
        options, effective, S.voiceEngine.tryRealtime, viewModel,
        onPick = { option -> run { runtime.selectCallVoice(viewModel.ensureInCatalog(option)) } },
        onTest = { option -> viewModel.tryChoice(option, "") },
        pickable = { !busy },
    )
    val model = snapshot.modelOf(effective)
    val binding = model?.realtime
    if (model != null && binding != null) {
        val voice = if (own != null) s.callSpeaker.ifBlank { binding.speaker } else binding.speaker
        GroupCard(
            Modifier.padding(top = 8.dp),
            note = if (own == null) S.calls.voiceSharedNote else null,
        ) {
            ListRow(null, S.voiceEngine.voice, first = true, onClick = { setVoicesOpen(true) },
                modifier = Modifier.testTag("call-voice-speaker")) {
                RowValue(if (voice.isBlank()) S.voiceEngine.voiceDefault else VoiceVoices.label(voice))
                RowChevron()
            }
        }
        if (voicesOpen) {
            VoicePickerSheet(
                VoiceVoices.withCurrent(VoiceVoices.realtime(binding.protocol, binding.endpoint), voice),
                onPick = { picked ->
                    if (own != null) run { runtime.selectCallVoice(own, picked) }
                    else voiceModels.catalog.upsertModel(model.copy(realtime = binding.copy(speaker = picked)))
                },
                onDismiss = { setVoicesOpen(false) },
            )
        }
    }
}

/** One-line summary for the call settings row: how phone calls listen and speak. */
@Composable
internal fun callVoiceSummary(runtime: CallRuntime): String {
    val snapshot by runtime.realtimeCatalog.collectAsStateWithLifecycle()
    val s = snapshot.selections
    val follows = s.callEngine == null && s.callStt == null && s.callTts == null && s.callRealtime == null
    if (follows) return S.calls.voiceFollowSettings + " · " + followLine(snapshot)
    val none = S.voiceEngine.hubNone
    return S.calls.voiceOwnSettings + " · " + when (s.resolvedCallEngine) {
        CallEngine.Standard -> S.calls.voiceListenSpeak(listen = snapshot.nameOf(s.callStt ?: (s.stt as? SttSelection.Model)?.ref) ?: none, speak = snapshot.nameOf(s.callTts ?: s.tts) ?: none)
        CallEngine.Realtime -> snapshot.nameOf(s.callRealtime ?: s.realtime) ?: none
    }
}

@Composable
internal fun CallAudioScreen(
    config: CallConfig, audioDetail: String?, canConfigure: Boolean,
    onMode: (CallAudioMode) -> Unit, onBack: () -> Unit,
) {
    val context = LocalContext.current
    val audioNote = listOfNotNull(audioDetail, CallAudioConflicts.hint(context)).joinToString("\n")
    PageScaffold(S.calls.audioTitle, onBack, Modifier.testTag("call-audio")) {
        PageIntro(S.calls.audioLead)
        GroupLabel(S.calls.audioRoute)
        GroupCard(note = audioNote) {
            CallAudioMode.entries.forEachIndexed { i, mode ->
                RadioRow(
                    if (mode == CallAudioMode.DIRECT) S.calls.audioDirect else S.calls.audioRedirect,
                    selected = config.audioMode == mode, onClick = { if (config.audioMode != mode) onMode(mode) },
                    first = i == 0, enabled = canConfigure,
                    note = (if (mode == CallAudioMode.DIRECT) S.calls.audioDirectNote else S.calls.audioRedirectNote),
                    modifier = Modifier.testTag("call-audio-${mode.name.lowercase()}"),
                )
            }
        }
    }
}
