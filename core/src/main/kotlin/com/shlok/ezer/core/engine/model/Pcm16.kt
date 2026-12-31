package com.shlok.ezer.core.engine.model

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Raw sound: 16 bits a sample, low byte first. */
object Pcm16 {
    const val WAV_HEADER = 44
    const val FULL_SCALE = 32768.0

    fun toBytes(samples: ShortArray, count: Int = samples.size): ByteArray =
        ByteArray(count * 2).also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(samples, 0, count) }

    fun toSamples(bytes: ByteArray, count: Int = bytes.size): ShortArray =
        ShortArray(count / 2).also { ByteBuffer.wrap(bytes, 0, count).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) }

    /** Another rate, with straight lines between the samples. */
    fun resample(samples: ShortArray, from: Int, to: Int): ShortArray {
        require(from > 0 && to > 0) { "A sample rate must be positive" }
        if (from == to || samples.isEmpty()) return samples
        val step = from.toDouble() / to
        return ShortArray((samples.size.toLong() * to / from).toInt().coerceAtLeast(1)) { n ->
            val at = n * step
            val left = at.toInt().coerceAtMost(samples.lastIndex)
            val right = (left + 1).coerceAtMost(samples.lastIndex)
            (samples[left] * (1 - (at - left)) + samples[right] * (at - left)).toInt().toShort()
        }
    }

    /** Two samples become three, over the edges of the pieces. A piece may end in the middle of a sample. */
    class Upsampler16To24 {
        private var rest = ByteArray(0)
        private var last: Short = 0

        fun convert(bytes: ByteArray, count: Int): ByteArray {
            val all = rest + bytes.copyOf(count)
            val whole = all.size - all.size % PAIR
            rest = all.copyOfRange(whole, all.size)
            val samples = toSamples(all, whole)
            val out = ShortArray(samples.size / 2 * 3)
            for (pair in 0 until samples.size / 2) {
                val a = samples[pair * 2]
                val b = samples[pair * 2 + 1]
                out[pair * 3] = ((last * 2 + a) / 3).toShort()
                out[pair * 3 + 1] = a
                out[pair * 3 + 2] = ((a + b * 2) / 3).toShort()
                last = b
            }
            return toBytes(out)
        }

        private companion object {
            const val PAIR = 4
        }
    }

    /** One channel with the average of all. */
    fun downmix(samples: ShortArray, channels: Int): ShortArray =
        if (channels <= 1) samples else ShortArray(samples.size / channels) { frame -> ((0 until channels).sumOf { samples[frame * channels + it].toInt() } / channels).toShort() }

    /** Loudness from 0 to 1. */
    fun level(samples: ShortArray, count: Int = samples.size, fullScale: Double = FULL_SCALE): Float = level(count, fullScale) { samples[it] }

    fun level(pcm: ByteArray, byteCount: Int, fullScale: Double = FULL_SCALE): Float =
        level(byteCount / 2, fullScale) { ((pcm[it * 2 + 1].toInt() shl 8) or (pcm[it * 2].toInt() and 0xFF)).toShort() }

    private inline fun level(count: Int, fullScale: Double, sample: (Int) -> Short): Float {
        if (count <= 0) return 0f
        var sum = 0.0
        for (at in 0 until count) sample(at).toDouble().let { sum += it * it }
        return (sqrt(sum / count) / fullScale).coerceIn(0.0, 1.0).toFloat()
    }

    fun wavHeader(dataBytes: Int, sampleRate: Int, channels: Int = 1): ByteArray = ByteBuffer.allocate(WAV_HEADER).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(WAV_HEADER - 8 + dataBytes); put("WAVEfmt ".toByteArray())
        putInt(16); putShort(1); putShort(channels.toShort()); putInt(sampleRate); putInt(sampleRate * channels * 2); putShort((channels * 2).toShort()); putShort(16)
        put("data".toByteArray()); putInt(dataBytes)
    }.array()

    fun wav(pcm: ByteArray, sampleRate: Int, channels: Int = 1): ByteArray = wavHeader(pcm.size, sampleRate, channels) + pcm

    class Decoded(val samples: ShortArray, val sampleRate: Int)

    /** One channel of a WAV file. Null for everything but 16-bit PCM. */
    fun parseWav(bytes: ByteArray): Decoded? {
        val wav = WavParts.of(bytes) ?: return null
        val samples = toSamples(bytes.copyOfRange(wav.dataAt, wav.dataAt + wav.dataSize))
        return Decoded(downmix(samples, wav.channels), wav.sampleRate)
    }

    /** The samples of a file as they are. When its blocks cannot be followed, all behind a header of the usual size. */
    fun rawSamples(wav: ByteArray): ShortArray {
        val sound = WavParts.sound(wav) ?: (minOf(WAV_HEADER, wav.size) until wav.size)
        return if (sound.isEmpty()) ShortArray(0) else toSamples(wav.copyOfRange(sound.first, sound.last + 1))
    }
}

/** Where things are in a WAV file. [dataSize] is what is really there. */
internal class WavParts private constructor(val sampleRate: Int, val channels: Int, val dataAt: Int, val dataSize: Int, private val namedSize: Long) {
    /** A service that sends while it makes the sound cannot know the length at the start. */
    val sizeIsWrong get() = namedSize != dataSize.toLong()

    companion object {
        fun isWav(bytes: ByteArray) = bytes.size >= 12 && word(bytes, 0) == "RIFF" && word(bytes, 8) == "WAVE"

        fun of(bytes: ByteArray): WavParts? {
            if (!isWav(bytes)) return null
            val numbers = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            var format: Pair<Int, Int>? = null
            var at = 12
            while (at + 8 <= bytes.size) {
                val size = numbers.getInt(at + 4).toLong() and 0xFFFFFFFFL
                val body = at + 8
                when (word(bytes, at)) {
                    "fmt " -> {
                        if (size < 16 || body + 16 > bytes.size) return null
                        val kind = numbers.getShort(body).toInt() and 0xFFFF
                        val channels = numbers.getShort(body + 2).toInt()
                        val rate = numbers.getInt(body + 4)
                        val pcm = kind == PCM || kind == EXTENSIBLE
                        if (!pcm || numbers.getShort(body + 14).toInt() != 16 || channels !in 1..MAX_CHANNELS || rate <= 0) return null
                        format = rate to channels
                    }
                    "data" -> {
                        val (rate, channels) = format ?: return null
                        val here = present(size, bytes.size - body)
                        return WavParts(rate, channels, body, here - here % (channels * 2), size)
                    }
                }
                at = (body + size + size % 2).takeIf { it <= bytes.size }?.toInt() ?: return null
            }
            return null
        }

        /** Where the sound is, whatever its format. */
        fun sound(bytes: ByteArray): IntRange? {
            if (!isWav(bytes)) return null
            val numbers = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            var at = 12
            while (at + 8 <= bytes.size) {
                val size = numbers.getInt(at + 4).toLong() and 0xFFFFFFFFL
                val body = at + 8
                if (word(bytes, at) == "data") return body until body + present(size, bytes.size - body)
                at = (body + size + size % 2).takeIf { it <= bytes.size }?.toInt() ?: return null
            }
            return null
        }

        /** A service that does not know the length yet writes 0 or the largest number, and then the sound goes on to the end. */
        private fun present(named: Long, left: Int): Int = if (named == 0L) left else minOf(named, left.toLong()).toInt()

        private fun word(bytes: ByteArray, at: Int) = String(bytes, at, 4, Charsets.ISO_8859_1)
        private const val PCM = 1
        private const val EXTENSIBLE = 0xFFFE
        private const val MAX_CHANNELS = 8
    }
}
