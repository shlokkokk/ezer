package com.shlok.ezer.voice

import android.content.Context
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsModel
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.VoiceChoice
import com.shlok.ezer.settings.VoiceSettings
import com.shlok.ezer.settings.ttsModel
import com.shlok.ezer.voice.model.TtsSelectionController
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import com.shlok.ezer.voice.model.settingsProtocol

/** Check the current master switch before resolving a provider or synthesizing speech. */
internal suspend fun readAloud(
    text: String,
    settings: VoiceSettings,
    model: (VoiceChoice, TtsCapabilities) -> TtsModel?,
    play: suspend (TtsModel, List<TtsRequest>, Boolean) -> Unit,
) {
    val state = settings.state.value
    if (!state.enabled) return
    val choice = state.choice ?: return
    if (text.isBlank()) return
    val caps = settings.capabilities() ?: return
    val tts = model(choice, caps) ?: return
    play(tts, speechRequests(text, choice.voice, choice.speed), streamable(choice.speed))
}

internal suspend fun readAloudMigrated(
    text: String,
    settings: VoiceSettings,
    context: Context,
    tts: TtsSelectionController,
    asked: Boolean = false,
    play: suspend (TtsModel, List<TtsRequest>, Boolean) -> Unit,
) {
    val state = settings.state.value
    if (!state.enabled) return
    // Whoever asks to hear something hears it, with the phone's own voice when none was chosen.
    val ref = tts.current() ?: TtsSelectionController.SYSTEM_TTS_REF.takeIf { asked } ?: return
    val protocol = tts.requireModel(ref).model.tts?.protocol?.settingsProtocol() ?: return
    val caps = settings.capabilities(protocol)
    if (text.isBlank()) return
    val model = tts.createSpeaker(context, ref, caps)
    play(model, speechRequests(text, state.voice, state.speed), streamable(state.speed))
}

/** [asked]: the user wants to hear this now, it is not read on its own. */
suspend fun speakReadAloud(context: Context, voiceSettings: VoiceSettings, player: VoicePlayer, answer: String, asked: Boolean = false) {
    val text = SpokenText.of(answer)
    val voiceModels = VoiceModelEnvironment.get(context)
    if (voiceModels.tts.migrated || asked) {
        readAloudMigrated(
            text,
            voiceSettings,
            context,
            voiceModels.tts,
            asked,
            play = { model, requests, streaming -> player.playRequests(model, requests, streaming) },
        )
    } else {
        readAloud(
            text,
            voiceSettings,
            model = { choice, caps -> ProviderStore.get(context).ttsModel(choice, caps) },
            play = { model, requests, streaming -> player.playRequests(model, requests, streaming) },
        )
    }
}

fun streamable(speed: Float): Boolean = speed == 1f

private fun speechRequests(text: String, voice: String, speed: Float): List<TtsRequest> =
    splitForSpeech(text).map { segment -> TtsRequest(segment, voice.ifBlank { null }, speed, "wav") }
