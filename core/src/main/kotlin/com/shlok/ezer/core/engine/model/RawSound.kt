package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.TtsAudioPart
import com.shlok.ezer.core.model.TtsError
import com.shlok.ezer.core.model.TtsResponse
import okhttp3.Response
import okio.Buffer
import java.io.IOException

/**
 * Raw sound that comes while the service speaks. Only whole frames are given on, wherever the network cuts it. What the service does not say
 * about it is as OpenAI defines it: 24,000 Hz and one channel.
 */
internal class RawSound(private val response: Response) {
    private val type = response.header("Content-Type").orEmpty().lowercase()
    private val raw = "pcm" in type || "l16" in type
    private val rate by lazy { number("x-audio-sample-rate", "rate", USUAL_RATE) { it in RATES } }
    private val channels by lazy { number("x-audio-channels", "channels", 1) { it in 1..2 } }

    /** All of it as a file. Raw sound becomes a WAV file, when it was [asked] for or the service says that it is raw. */
    fun whole(asked: Boolean): TtsResponse {
        val bytes = response.sound()
        if (isFile(bytes) || !(asked || raw)) return soundOf(bytes)
        checkRaw(bytes)
        return soundOf(Pcm16.wav(bytes.copyOf(bytes.size - bytes.size % (channels * 2)), rate, channels))
    }

    /** Some services answer with a file, whatever was asked. */
    private fun isFile(head: ByteArray) = SoundHead.nameOf(head) != null || (!raw && type.startsWith("audio/") && SoundHead.mimeOf(head) != null)

    private fun checkRaw(head: ByteArray) {
        if (head.isEmpty() || "json" in type || type.startsWith("text/")) throw TtsError.BadAudio("response is not a known audio format")
    }

    fun readTo(give: (TtsAudioPart) -> Unit) {
        val source = response.body!!.source()
        source.request(SoundHead.NEEDED.toLong())
        val head = source.buffer.peek().readByteArray(minOf(source.buffer.size, SoundHead.NEEDED.toLong()))
        if (isFile(head)) return give(TtsAudioPart.Complete(soundOf(response.sound())))
        checkRaw(head)
        val (rate, channels) = rate to channels
        val frame = channels * 2L
        val waiting = Buffer()
        var total = 0L
        fun giveWhole() {
            val whole = waiting.size - waiting.size % frame
            if (whole > 0) give(TtsAudioPart.Pcm(waiting.readByteArray(whole), rate, channels))
        }
        while (true) {
            val count = try { source.read(waiting, PIECE) } catch (e: IOException) { throw ModelError.Network(e) }
            if (count < 0) break
            total += count
            if (total > MAX_SOUND) throw TtsError.TooLarge(total)
            giveWhole()
        }
        if (waiting.size > 0) throw TtsError.BadAudio("the sound ends in the middle of a sample")
    }

    /** From its own header or from the type, as in `audio/pcm;rate=16000`. */
    private fun number(header: String, name: String, usual: Int, valid: (Int) -> Boolean): Int {
        val text = response.header(header) ?: Regex("\\b$name=\"?([^\";]*)").find(type)?.groupValues?.get(1) ?: return usual
        return text.trim().toIntOrNull()?.takeIf(valid) ?: throw TtsError.BadAudio("the service sends sound of an unknown kind ($header)")
    }

    private companion object {
        const val PIECE = 8 * 1024L
        const val USUAL_RATE = 24_000
        val RATES = 4_000..192_000
    }
}
