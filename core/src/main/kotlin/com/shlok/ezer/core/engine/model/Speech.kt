package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsError
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.core.model.TtsResponse
import okhttp3.Response

internal const val MAX_SOUND = 20L * 1024 * 1024
internal const val SPEECH_SEC = 300

/** Refuses what the voice cannot do before anything is sent. No [format] when the service has only one. */
internal fun TtsCapabilities.check(request: TtsRequest, voice: String?, format: String? = request.format) {
    fun refuse(why: String): Nothing = throw TtsError.Unsupported(why)
    val known = voices
    when {
        request.text.isBlank() -> refuse("text is empty")
        request.text.length > maxChars -> refuse("text is longer than $maxChars characters")
        format != null && format !in formats -> refuse("format $format is not supported")
        voice == null -> refuse("voice is required")
        known != null && voice !in known -> refuse("voice $voice is not supported")
    }
}

internal fun Response.sound(): ByteArray = try { readUpTo(MAX_SOUND) } catch (e: TooManyBytes) { throw TtsError.TooLarge(e.bytes) }

/** A whole sound file, whatever the service calls it. */
internal fun soundOf(bytes: ByteArray): TtsResponse {
    val mime = SoundHead.mimeOf(bytes) ?: throw TtsError.BadAudio("response is not a known audio format")
    val whole = if (mime == "audio/wav") SoundHead.repaired(bytes) else bytes
    val wav = WavParts.of(whole)
    return TtsResponse(whole, mime, wav?.sampleRate, wav?.let(SoundHead::millis))
}
