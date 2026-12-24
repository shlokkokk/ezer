package com.shlok.ezer.settings.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shlok.ezer.settings.VoiceSettings
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.settings
import com.shlok.ezer.strings.voiceEngine
import com.shlok.ezer.voice.model.CallEngine
import com.shlok.ezer.voice.model.SttSelection
import com.shlok.ezer.voice.model.SttSelectionController
import com.shlok.ezer.voice.model.TtsSelectionController
import com.shlok.ezer.voice.model.VoiceCatalogSnapshot
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import com.shlok.ezer.voice.model.VoiceModelRef

/** What is in use for voice input, read aloud and calls, in a word or two. */
data class VoiceChoices(val input: String, val aloud: String, val calls: String)

@Composable
internal fun rememberVoiceChoices(): VoiceChoices {
    val context = LocalContext.current
    val catalog by remember { VoiceModelEnvironment.get(context) }.catalog.state.collectAsStateWithLifecycle()
    val aloud by remember { VoiceSettings.get(context) }.state.collectAsStateWithLifecycle()
    val chosen = catalog.selections
    return VoiceChoices(
        input = when (val stt = chosen.stt) {
            SttSelection.Off -> S.design.stateOff
            SttSelection.Auto -> S.voiceEngine.sourceDevice
            is SttSelection.Model -> catalog.nameFor(stt.ref) ?: S.voiceEngine.hubNone
        },
        aloud = if (!aloud.enabled) S.design.stateOff else catalog.nameFor(chosen.tts) ?: S.voiceEngine.hubNone,
        calls = when (chosen.resolvedEngine) {
            CallEngine.Standard -> S.settings.voiceCallsSteps
            CallEngine.Realtime -> catalog.nameFor(chosen.realtime) ?: S.voiceEngine.hubNone
        },
    )
}

/** The phone's own voices count as "This phone"; a model that is gone gives null. */
private fun VoiceCatalogSnapshot.nameFor(ref: VoiceModelRef?): String? = when (ref?.serviceId) {
    null -> null
    SttSelectionController.SYSTEM_STT_MODEL.serviceId, TtsSelectionController.SYSTEM_TTS_MODEL.serviceId -> S.voiceEngine.sourceDevice
    else -> models.firstOrNull { it.serviceId == ref.serviceId && it.id == ref.modelId }?.displayName
}
