package com.shlok.ezer.voicecall

import com.shlok.ezer.voice.LiveVoiceException
import com.shlok.ezer.voice.CallRealtimeSession

/** One way to hold the conversation: a live model, or listening, thinking and speaking step by step. */
class VoiceCallModel(val name: String, val open: suspend () -> CallRealtimeSession)

/** [failed] did not work and the call goes on with [next]. */
data class VoiceCallSwitch(val failed: String, val next: String)

/** The models of one call, best first. The call moves down when one fails, and starts at the top again when the user retries. */
class VoiceCallLine(private val models: List<VoiceCallModel>) {
    init {
        require(models.isNotEmpty())
    }

    private var at = 0

    suspend fun open(): CallRealtimeSession = synchronized(this) { models[at] }.open()

    /** Moves on to the next model, or null when the one that failed was the last. */
    @Synchronized fun moveOn(): VoiceCallSwitch? {
        if (at == models.lastIndex) return null
        at++
        return VoiceCallSwitch(models[at - 1].name, models[at].name)
    }

    @Synchronized fun restart() {
        at = 0
    }
}

/** Whether another model can help. A silent microphone, a phone call or a broken speaker stays broken with any model. */
internal val VoiceCallError.anotherModelMayHelp: Boolean
    get() = when (this) {
        VoiceCallError.Auth, VoiceCallError.ConnectTimeout, VoiceCallError.Disconnected,
        VoiceCallError.RateLimited, VoiceCallError.Provider -> true
        VoiceCallError.MicSilent, VoiceCallError.AudioFocus, VoiceCallError.Playback, VoiceCallError.Busy -> false
    }
