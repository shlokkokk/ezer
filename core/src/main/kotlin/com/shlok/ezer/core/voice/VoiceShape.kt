package com.shlok.ezer.core.voice

import java.io.DataInputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Turns sound into a row of [SIZE] numbers for every 80 ms that says which sounds were made in the last 0.8 seconds, with little of
 * the room, the noise or the distance in it. The numbers come from a small network that Google taught on very many voices. Two
 * recordings of the same words get rows that point the same way. Sound cannot be made from them again.
 *
 * Every part of the network keeps what it needs of the past, so each piece of sound is worked on once.
 */
class VoiceShape {
    private val net = Net.shared
    private val sound = FloatArray(WINDOW)
    private var filled = 0
    private val re = FloatArray(WINDOW)
    private val im = FloatArray(WINDOW)
    private val block = Array(BLOCK) { FloatArray(BANDS) }
    private var inBlock = 0
    private var loudest = QUIETEST
    private val layers = net.layers.map { it.start() }

    /** The rows that are complete with [samples]. */
    fun pass(samples: ShortArray): List<FloatArray> {
        val out = mutableListOf<FloatArray>()
        for (s in samples) {
            sound[filled++] = s.toFloat()
            if (filled < WINDOW) continue
            bands(block[inBlock++])
            sound.copyInto(sound, 0, STEP, WINDOW)
            filled = WINDOW - STEP
            if (inBlock < BLOCK) continue
            inBlock = 0
            level()
            for (frame in block) through(frame)?.let(out::add)
        }
        return out
    }

    /** How loud each band is, in decibels. */
    private fun bands(into: FloatArray) {
        for (i in 0 until WINDOW) { re[i] = sound[i] * HANN[i]; im[i] = 0f }
        fft(re, im)
        for (b in 0 until BANDS) {
            var power = 0f
            for (k in net.from[b] until net.to[b]) power += net.filters[b * BINS + k] * (re[k] * re[k] + im[k] * im[k])
            into[b] = 10 * log10(max(power, 1e-10f))
        }
    }

    /** Speech far away and speech close by are brought to the same loudness. */
    private fun level() {
        var top = max(loudest - FADES, QUIETEST)
        for (frame in block) top = max(top, 10 * log10(frame.sumOf { 10.0.pow(it / 10.0) }.toFloat()))
        loudest = top
        for (frame in block) for (b in 0 until BANDS) frame[b] = max(frame[b] + LOUD - top, LOUD - RANGE) / 10 + 2
    }

    /** The layers keep what they get, and [block] is used again. */
    private fun through(frame: FloatArray): FloatArray? {
        var x = frame.copyOf()
        for (layer in layers) x = layer.next(x) ?: return null
        val row = FloatArray(SIZE) { x[it] - net.middle[it] }
        val length = sqrt(row.sumOf { (it * it).toDouble() }).toFloat() + 1e-6f
        for (i in row.indices) row[i] /= length
        return row
    }

    companion object {
        const val SIZE = 96

        /** Whether these rows are somebody speaking, and not a sneeze, a knock or a clap. Learned from words of many people and from noises. */
        internal fun isSpeech(rows: List<FloatArray>): Boolean {
            val weights = Net.shared.speech
            var sum = weights[SIZE]
            for (row in rows) for (i in 0 until SIZE) sum += row[i] * weights[i] / rows.size
            return sum > SPEECH
        }

        /** It rather lets a noise pass than refuse a word. */
        private const val SPEECH = -0.5f
        internal const val WINDOW = 512
        /** Samples between two frames, and frames between two rows. */
        internal const val STEP = 160
        internal const val BLOCK = 8
        /** Frames that one row looks back on. */
        internal const val SEES = 76
        private const val BANDS = 32
        internal const val BINS = WINDOW / 2 + 1
        private const val LOUD = 104f
        private const val RANGE = 80f
        private const val QUIETEST = 50f
        private const val FADES = 0.48f

        private val HANN = FloatArray(WINDOW) { val i = it - 56; if (i in 0 until 400) (0.5 - 0.5 * cos(2 * PI * i / 400)).toFloat() else 0f }

        private fun fft(re: FloatArray, im: FloatArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
                j = j or bit
                if (i < j) { val a = re[i]; re[i] = re[j]; re[j] = a; val b = im[i]; im[i] = im[j]; im[j] = b }
            }
            var size = 2
            while (size <= n) {
                val half = size / 2
                for (k in 0 until half) {
                    val wr = TURN_RE[k * (n / size)]
                    val wi = TURN_IM[k * (n / size)]
                    var i = k
                    while (i < n) {
                        val o = i + half
                        val xr = re[o] * wr - im[o] * wi
                        val xi = re[o] * wi + im[o] * wr
                        re[o] = re[i] - xr; im[o] = im[i] - xi
                        re[i] += xr; im[i] += xi
                        i += size
                    }
                }
                size *= 2
            }
        }

        private val TURN_RE = FloatArray(WINDOW / 2) { cos(-2 * PI * it / WINDOW).toFloat() }
        private val TURN_IM = FloatArray(WINDOW / 2) { sin(-2 * PI * it / WINDOW).toFloat() }
    }
}

/** What the network learned, and how its parts follow each other. */
private class Net(values: FloatArray) {
    private var at = 0
    private val all = values
    private fun numbers(n: Int) = all.copyOfRange(at, at + n).also { at += n }

    val filters = numbers(32 * VoiceShape.BINS)
    val from = IntArray(32) { b -> (0 until VoiceShape.BINS).first { filters[b * VoiceShape.BINS + it] != 0f } }
    val to = IntArray(32) { b -> (0 until VoiceShape.BINS).last { filters[b * VoiceShape.BINS + it] != 0f } + 1 }
    val layers: List<Layer> = buildList {
        fun turn(rows: Int, near: Int, a: Int, b: Int) = add(Turn(rows, near, a, b, numbers(rows * near * a * b), numbers(b), last = false))
        turn(3, 3, 1, 24); turn(1, 3, 24, 24); turn(3, 1, 24, 24); add(Peak(2, 24))
        turn(1, 3, 24, 48); turn(3, 1, 48, 48); turn(1, 3, 48, 48); turn(3, 1, 48, 48); add(Peak(1, 48))
        turn(1, 3, 48, 72); turn(3, 1, 72, 72); turn(1, 3, 72, 72); turn(3, 1, 72, 72); add(Peak(2, 72))
        turn(1, 3, 72, 96); turn(3, 1, 96, 96); turn(1, 3, 96, 96); turn(3, 1, 96, 96); add(Peak(1, 96))
        turn(1, 3, 96, 96); turn(3, 1, 96, 96); turn(1, 3, 96, 96); turn(3, 1, 96, 96); add(Peak(2, 96))
        add(Turn(3, 1, 96, 96, numbers(3 * 96 * 96), numbers(96), last = true))
    }
    /** What all speech has in common. Only the rest tells words apart. */
    val middle = numbers(VoiceShape.SIZE)
    /** What tells speech from other sounds, and where the border is. */
    val speech = numbers(VoiceShape.SIZE + 1).also { check(at == all.size) }

    companion object {
        val shared: Net by lazy {
            val bytes = checkNotNull(Net::class.java.getResourceAsStream("/wake/voice.bin")) { "no voice model" }.use { DataInputStream(it).readBytes() }
            Net(FloatArray(bytes.size / 2) { half((bytes[it * 2].toInt() and 0xff shl 8) or (bytes[it * 2 + 1].toInt() and 0xff)) })
        }

        /** A number that was saved in 16 bits. */
        private fun half(bits: Int): Float {
            val e = bits shr 10 and 31
            val m = (bits and 1023) / 1024f
            val v = if (e == 0) m * 2f.pow(-14) else (1 + m) * 2f.pow(e - 15)
            return if (bits and 0x8000 != 0) -v else v
        }
    }
}

private fun interface Running { fun next(frame: FloatArray): FloatArray? }

private fun interface Layer { fun start(): Running }

/** Mixes [rows] frames after each other and [near] bands next to each other: [a] numbers for each band become [b]. */
private class Turn(val rows: Int, val near: Int, val a: Int, val b: Int, val weights: FloatArray, val plus: FloatArray, val last: Boolean) : Layer {
    override fun start() = object : Running {
        private val past = ArrayDeque<FloatArray>()

        override fun next(frame: FloatArray): FloatArray? {
            past.addLast(frame)
            if (past.size < rows) return null
            val bands = frame.size / a
            val out = FloatArray(bands * b)
            for (band in 0 until bands) {
                val to = band * b
                for (i in 0 until b) out[to + i] = plus[i]
                for (r in 0 until rows) for (n in 0 until near) {
                    val from = band + n - near / 2
                    if (from in 0 until bands) add(past[r], from * a, (r * near + n) * a * b, out, to)
                }
            }
            if (!last) for (i in out.indices) { val v = out[i]; out[i] = if (v >= 0f) v else max(v * 0.2f, -0.4f) }
            past.removeFirst()
            return out
        }
    }

    private fun add(x: FloatArray, from: Int, weight: Int, out: FloatArray, to: Int) {
        val w = weights
        val n = b
        for (i in 0 until a) {
            val v = x[from + i]
            val at = weight + i * n
            for (o in 0 until n) out[to + o] += w[at + o] * v
        }
    }
}

/** Keeps the highest of two bands, and of [rows] frames. */
private class Peak(val rows: Int, val a: Int) : Layer {
    override fun start() = object : Running {
        private var first: FloatArray? = null

        override fun next(frame: FloatArray): FloatArray? {
            val out = FloatArray(frame.size / 2) { i ->
                val at = i / a * 2 * a + i % a
                max(frame[at], frame[at + a])
            }
            if (rows == 1) return out
            val other = first
            first = if (other == null) out else null
            if (other == null) return null
            for (i in out.indices) out[i] = max(out[i], other[i])
            return out
        }
    }
}

/** Follows a stream of [VoiceShape] rows and says how close its end is to [example], from 0 for the same to about 1. */
internal class Follower(private val example: Array<FloatArray>) {
    private val size = example.size
    private var cost = FloatArray(size + 1) { if (it == 0) 0f else FAR }
    private var steps = FloatArray(size + 1) { if (it == 0) 0f else 1f }
    private var began = IntArray(size + 1)
    private var cost2 = FloatArray(size + 1)
    private var steps2 = FloatArray(size + 1)
    private var began2 = IntArray(size + 1)
    private var at = 0

    /** How many rows the last match had. */
    var length = 0
        private set

    fun next(row: FloatArray): Float {
        cost2[0] = 0f; steps2[0] = 0f; began2[0] = at + 1
        for (i in 1..size) {
            var same = 0f
            val e = example[i - 1]
            for (k in row.indices) same += e[k] * row[k]
            val off = 1f - same
            // Both go on, only the speaker, or only the example. Going on alone costs a little.
            var c = cost[i - 1]; var s = steps[i - 1]; var b = if (i == 1) at else began[i - 1]
            if ((cost[i] + off + ALONE) / (steps[i] + 1) < (c + off) / (s + 1)) { c = cost[i] + ALONE; s = steps[i]; b = began[i] }
            if (i > 1 && (cost2[i - 1] + off + ALONE) / (steps2[i - 1] + 1) < (c + off) / (s + 1)) { c = cost2[i - 1] + ALONE; s = steps2[i - 1]; b = began2[i - 1] }
            cost2[i] = c + off; steps2[i] = s + 1; began2[i] = b
        }
        length = at - began2[size] + 1
        val distance = cost2[size] / steps2[size]
        cost = cost2.also { cost2 = cost }
        steps = steps2.also { steps2 = steps }
        began = began2.also { began2 = began }
        at++
        // Nobody says the same words twice as fast or half as fast.
        return if (length < size * 0.5f || length > size * 2f) 1f else max(0f, distance)
    }

    private companion object {
        const val FAR = 1e9f
        const val ALONE = 0.05f
    }
}
