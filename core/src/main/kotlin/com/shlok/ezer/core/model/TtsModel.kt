package com.shlok.ezer.core.model

import kotlinx.coroutines.flow.Flow
import java.io.ByteArrayOutputStream
import java.util.Base64

interface TtsModel {
    
    val name: String

    val capabilities: TtsCapabilities

    
    suspend fun synthesize(request: TtsRequest): TtsResponse
}

interface StreamingTtsModel : TtsModel {
    
    fun streamAudio(request: TtsRequest): Flow<TtsAudioPart>
}

sealed interface TtsAudioPart {
    
    data class Pcm(val bytes: ByteArray, val sampleRate: Int, val channels: Int) : TtsAudioPart

    data class Complete(val response: TtsResponse) : TtsAudioPart
}

data class TtsRequest(
    val text: String,
    val voice: String? = null,
    val speed: Float? = null,
    val format: String = "wav",
)

class TtsResponse(val bytes: ByteArray, val mime: String, val sampleRate: Int? = null, val durationMs: Long? = null)

class StoredAudio(val path: String, val bytes: Int, val mime: String, val durationMs: Long? = null)

class SavedAudio(val savedAs: String, val uri: String, val bytes: Long)

data class TtsCapabilities(
    val voices: Set<String>? = null,
    val maxChars: Int = 4000,
    val formats: Set<String> = setOf("wav", "mp3"),
)

sealed class TtsError(message: String) : Exception(message) {
    class Unsupported(message: String) : TtsError(message)
    class BadAudio(message: String) : TtsError(message)
    class TooLarge(val bytes: Long) : TtsError("audio is too large")
}

internal const val MAX_TTS_BYTES = 20 * 1024 * 1024

internal fun sniffAudioMime(bytes: ByteArray): String? = when {
    bytes.size >= 12 && ascii(bytes, 0, 4) == "RIFF" && ascii(bytes, 8, 4) == "WAVE" -> "audio/wav"
    bytes.size >= 3 && ascii(bytes, 0, 3) == "ID3" -> "audio/mpeg"
    bytes.size >= 2 && u8(bytes, 0) == 0xFF && (u8(bytes, 1) and 0xF6) == 0xF0 -> "audio/aac"
    bytes.size >= 2 && u8(bytes, 0) == 0xFF && (u8(bytes, 1) and 0xE0) == 0xE0 -> "audio/mpeg"
    bytes.size >= 4 && ascii(bytes, 0, 4) == "OggS" -> "audio/ogg"
    bytes.size >= 4 && ascii(bytes, 0, 4) == "fLaC" -> "audio/flac"
    else -> null
}

internal fun audioMimeOrBad(bytes: ByteArray, declared: String?): String {
    sniffAudioMime(bytes)?.let { return it }
    if (bytes.size >= 4 && ascii(bytes, 0, 4) == "RIFF") {
        throw TtsError.BadAudio("response is not a complete audio file")
    }
    return declared?.substringBefore(';')?.takeIf { it.startsWith("audio/") }
        ?: throw TtsError.BadAudio("response is not a known audio format")
}

internal fun finalizeStreamingWavHeader(bytes: ByteArray) {
    if (bytes.size < 12 || ascii(bytes, 0, 4) != "RIFF" || ascii(bytes, 8, 4) != "WAVE") return
    fun sizeAt(offset: Int): Long =
        (0..3).fold(0L) { size, i -> size or ((bytes[offset + i].toLong() and 0xff) shl (8 * i)) }
    fun putSize(offset: Int, size: Int) {
        for (i in 0..3) bytes[offset + i] = (size ushr (8 * i)).toByte()
    }

    var offset = 12
    while (offset <= bytes.size - 8) {
        val length = sizeAt(offset + 4)
        val start = offset + 8
        if (ascii(bytes, offset, 4) == "data") {
            if (length == 0xffff_ffffL) putSize(offset + 4, bytes.size - start)
            if (sizeAt(4) == 0xffff_ffffL) putSize(4, bytes.size - 8)
            return
        }
        val next = start + length + (length and 1L)
        if (next > bytes.size) return
        offset = next.toInt()
    }
}

internal fun pcmRateOf(mime: String?): Int = mime?.let { Regex("rate=(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull() }
    ?.takeIf { it in 8_000..192_000 } ?: 24_000

internal fun decodeBase64Audio(data: String, mime: String?): ByteArray = try {
    Base64.getDecoder().decode(data)
} catch (e: IllegalArgumentException) {
    throw TtsError.BadAudio("response is not valid base64")
}

internal fun checkTtsSize(bytes: ByteArray) {
    if (bytes.size > MAX_TTS_BYTES) throw TtsError.TooLarge(bytes.size.toLong())
}

private fun u8(b: ByteArray, at: Int): Int = b[at].toInt() and 0xFF
private fun ascii(b: ByteArray, at: Int, n: Int): String = String(b, at, n, Charsets.ISO_8859_1)
