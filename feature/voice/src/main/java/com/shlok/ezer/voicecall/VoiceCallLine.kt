package com.shlok.ezer.voicecall

import com.shlok.ezer.voice.LiveVoiceException
import com.shlok.ezer.voice.CallRealtimeSession

/** One way to hold the conversation: a live model, or listening, thinking and speaking step by step. */
class VoiceCallModel(
    val name: String,
    /** Whether the same model has another key to go on with. */
    val hasFreeKey: () -> Boolean = { false },
    val open: suspend () -> CallRealtimeSession,
)

/** [failed] did not work and the call goes on with [next], which can be the same model once more. */
data class VoiceCallSwitch(val failed: String, val next: String) {
    val sameModel get() = failed == next
}

/** The models of one call, best first. The call moves down when one fails, and starts at the top again when the user retries. */
class VoiceCallLine(private val models: List<VoiceCallModel>) {
    init {
        require(models.isNotEmpty())
    }

    private var at = 0
    private var again = 0

    suspend fun open(): CallRealtimeSession = synchronized(this) { models[at] }.open()

    /**
     * Moves on to the next model, or null when the one that failed was the last. A call that had been going for [talkedMs]
     * stays with its model when another key or a new connection is likely to do.
     */
    @Synchronized fun moveOn(error: VoiceCallError, talkedMs: Long): VoiceCallSwitch? {
        val model = models[at]
        val stays = again < MAX_AGAIN && when (error) {
            VoiceCallError.RateLimited, VoiceCallError.Auth -> talkedMs > 0 && model.hasFreeKey()
            VoiceCallError.Disconnected -> talkedMs >= STEADY_MS
            else -> false
        }
        if (stays) {
            again++
            return VoiceCallSwitch(model.name, model.name)
        }
        if (at == models.lastIndex) return null
        at++
        return VoiceCallSwitch(models[at - 1].name, models[at].name)
    }

    @Synchronized fun restart() {
        at = 0
        again = 0
    }

    private companion object {
        const val MAX_AGAIN = 5
        /** A connection that held this long works. Its end was an accident. */
        const val STEADY_MS = 15_000L
    }
}

/** Whether another model can help. A silent microphone, a phone call or a broken speaker stays broken with any model. */
internal val VoiceCallError.anotherModelMayHelp: Boolean
    get() = when (this) {
        VoiceCallError.Auth, VoiceCallError.ConnectTimeout, VoiceCallError.Disconnected,
        VoiceCallError.RateLimited, VoiceCallError.Provider -> true
        VoiceCallError.MicSilent, VoiceCallError.AudioFocus, VoiceCallError.Playback, VoiceCallError.Busy -> false
    }
