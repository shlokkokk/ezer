package com.shlok.ezer.core.voice

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Turns sound into a row of numbers for every 20 ms that says how it sounds, not how loud it is or what the room adds. Two
 * recordings of the same words by the same person get rows that are close to each other. Sound cannot be made from it again.
 */
class VoiceShape {
    private val sound = FloatArray(WINDOW)
    private var filled = 0
    private var last = 0f
    private val recent = ArrayDeque<FloatArray>()
    private val sum = DoubleArray(BASE)
    private var before: FloatArray? = null
    private var now: FloatArray? = null
    private var even: FloatArray? = null
    private val re = FloatArray(FFT)
    private val im = FloatArray(FFT)

    /** The rows that are complete with [samples]. A row needs the one after it, so it comes 20 ms later. */
    fun pass(samples: ShortArray): List<FloatArray> {
        val out = mutableListOf<FloatArray>()
        for (s in samples) {
            val x = s / 32768f
            sound[filled++] = x - 0.97f * last
            last = x
            if (filled < WINDOW) continue
            row(cepstrum())?.let(out::add)
            sound.copyInto(sound, 0, HOP, WINDOW)
            filled = WINDOW - HOP
        }
        return out
    }

    private fun row(next: FloatArray): FloatArray? {
        val old = before
        val mid = now
        val flat = even
        recent.addLast(next)
        for (i in 0 until BASE) sum[i] += next[i]
        if (recent.size > ROOM) recent.removeFirst().let { for (i in 0 until BASE) sum[i] -= it[i] }
        before = mid
        now = next
        even = FloatArray(BASE) { next[it] - (sum[it] / recent.size).toFloat() }
        if (mid == null || flat == null) return null
        val row = FloatArray(SIZE) { if (it < BASE) flat[it] else if (old == null) 0f else next[it - BASE] - old[it - BASE] }
        val length = sqrt(row.sumOf { (it * it).toDouble() }).toFloat() + 1e-6f
        for (i in row.indices) row[i] /= length
        return row
    }

    private fun cepstrum(): FloatArray {
        re.fill(0f)
        im.fill(0f)
        for (i in 0 until WINDOW) re[i] = sound[i] * HANN[i]
        fft(re, im)
        val bands = FloatArray(BANDS) { b ->
            var power = 1e-6f
            val filter = MEL[b]
            for (k in filter.indices) if (filter[k] != 0f) power += filter[k] * (re[k] * re[k] + im[k] * im[k])
            ln(power)
        }
        return FloatArray(BASE) { k -> var v = 0f; for (b in 0 until BANDS) v += COS[k][b] * bands[b]; v }
    }

    companion object {
        const val SIZE = 24
        private const val BASE = SIZE / 2
        private const val WINDOW = 400
        const val HOP = 320
        private const val FFT = 512
        private const val BANDS = 26
        /** The sound of the room and the microphone is what stays the same for this many rows, 1.5 seconds. */
        private const val ROOM = 76

        private val HANN = FloatArray(WINDOW) { (0.5 - 0.5 * cos(2 * PI * it / (WINDOW - 1))).toFloat() }
        private val COS = Array(BASE) { k ->
            val lift = 1 + 11 * sin(PI * (k + 1) / 22)
            FloatArray(BANDS) { b -> (cos(PI * (k + 1) * (b + 0.5) / BANDS) * lift).toFloat() }
        }
        private val MEL: Array<FloatArray> = run {
            fun mel(hz: Double) = 2595 * log10(1 + hz / 700)
            val low = mel(80.0)
            val step = (mel(7000.0) - low) / (BANDS + 1)
            val at = IntArray(BANDS + 2) { ((FFT + 1) * 700 * (10.0.pow((low + step * it) / 2595) - 1) / 16_000).toInt() }
            Array(BANDS) { b ->
                FloatArray(FFT / 2 + 1) { k ->
                    when (k) {
                        in at[b] until at[b + 1] -> (k - at[b]).toFloat() / (at[b + 1] - at[b])
                        in at[b + 1] until at[b + 2] -> (at[b + 2] - k).toFloat() / (at[b + 2] - at[b + 1])
                        else -> 0f
                    }
                }
            }
        }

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

        private val TURN_RE = FloatArray(FFT / 2) { cos(-2 * PI * it / FFT).toFloat() }
        private val TURN_IM = FloatArray(FFT / 2) { sin(-2 * PI * it / FFT).toFloat() }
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
        val length = at - began2[size] + 1
        val distance = cost2[size] / steps2[size]
        cost = cost2.also { cost2 = cost }
        steps = steps2.also { steps2 = steps }
        began = began2.also { began2 = began }
        at++
        // Nobody says the same words twice as fast or half as fast.
        return if (length < size * 0.55f || length > size * 1.9f) 1f else max(0f, distance)
    }

    private companion object {
        const val FAR = 1e9f
        const val ALONE = 0.05f
    }
}
