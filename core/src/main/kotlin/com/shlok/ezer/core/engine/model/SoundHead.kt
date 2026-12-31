package com.shlok.ezer.core.engine.model

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The type of a sound file, read from its first bytes. */
internal object SoundHead {
    const val NEEDED = 12

    fun mimeOf(bytes: ByteArray): String? = nameOf(bytes) ?: marksOf(bytes)

    /** Only what begins with letters. Raw sound can begin with any numbers, also with those of an MP3. */
    fun nameOf(bytes: ByteArray): String? {
        fun has(at: Int, text: String) = bytes.size >= at + text.length && text.indices.all { bytes[at + it].toInt() == text[it].code }
        return when {
            WavParts.isWav(bytes) -> "audio/wav"
            has(0, "OggS") -> "audio/ogg"
            has(0, "fLaC") -> "audio/flac"
            has(0, "ID3") -> "audio/mpeg"
            else -> null
        }
    }

    private fun marksOf(bytes: ByteArray): String? {
        if (bytes.size < 2 || bytes[0].toInt() != -1) return null
        val second = bytes[1].toInt()
        return when {
            // Both begin with eleven or twelve set bits. Layer 0 is only used by AAC.
            second and 0xF6 == 0xF0 -> "audio/aac"
            second and 0xE0 == 0xE0 && second and 0x06 != 0 -> "audio/mpeg"
            else -> null
        }
    }

    /** Writes the real lengths into a WAV file whose service did not know them yet. */
    fun repaired(bytes: ByteArray): ByteArray {
        val wav = WavParts.of(bytes)?.takeIf { it.sizeIsWrong } ?: return bytes
        return bytes.copyOf(wav.dataAt + wav.dataSize).also {
            ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(4, it.size - 8).putInt(wav.dataAt - 4, wav.dataSize)
        }
    }

    fun millis(wav: WavParts): Long = wav.dataSize * 1_000L / (wav.sampleRate * wav.channels * 2L)
}
