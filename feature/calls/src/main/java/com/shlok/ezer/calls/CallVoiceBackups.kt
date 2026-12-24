package com.shlok.ezer.calls

import com.shlok.ezer.calls.CallRuntime.CallProblem
import com.shlok.ezer.voice.CallRealtimeSession
import com.shlok.ezer.voice.LiveVoiceException
import com.shlok.ezer.voice.model.VoiceModelError
import kotlinx.coroutines.withTimeoutOrNull

/** One live model an AI phone call can speak through. */
internal class PhoneVoice(val name: String, val connect: suspend () -> CallRealtimeSession)

/** Each model gets this long. Someone may already be on the line. */
internal const val VOICE_CONNECT_MS = 5_000L

/** No further backup is started after this. */
internal const val VOICE_BACKUPS_MS = 10_000L

/**
 * Connects the first of [voices] that works. A model that does not answer, refuses the key or is over its limit hands
 * over to the next one. When all failed, the error of the last one says why. [drop] closes what a failed try left open.
 */
internal suspend fun connectFirst(
    voices: List<PhoneVoice>,
    now: () -> Long,
    onSwitch: (failed: String, next: String) -> Unit,
    drop: suspend () -> Unit,
): CallRealtimeSession {
    val started = now()
    voices.forEachIndexed { i, voice ->
        val error = try {
            withTimeoutOrNull(VOICE_CONNECT_MS) { voice.connect() }?.let { return it }
            CallProblem(CallMsg.VOICE_CONNECT_TIMEOUT())
        } catch (e: LiveVoiceException) {
            e
        } catch (e: VoiceModelError) {
            e
        }
        val next = voices.getOrNull(i + 1)
        if (next == null || now() - started >= VOICE_BACKUPS_MS) throw error
        drop()
        onSwitch(voice.name, next.name)
    }
    error("no voice to connect")
}
