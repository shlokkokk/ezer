package com.shlok.ezer.core.voice

import java.util.Base64
import java.util.Random
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * How one person says one phrase: the shape of a few recordings, never the recordings. The first half of [examples] is as they
 * were said, the second half the same with noise over them. [limit] is how close is close enough for the first half.
 */
class VoicePrint internal constructor(internal val examples: List<Array<FloatArray>>, val limit: Float) {
    fun save(): String = "$VERSION $limit " + examples.joinToString(" ") { rows ->
        Base64.getEncoder().encodeToString(rows.flatMap { row ->
            val most = row.maxOf(::abs)
            row.map { (it / most * 127).roundToInt().toByte() }
        }.toByteArray())
    }

    override fun equals(other: Any?) = other is VoicePrint && other.save() == save()
    override fun hashCode() = save().hashCode()

    companion object {
        /** What version 1 saved came from another way to listen. Such a voice is learned again. */
        private const val VERSION = "2"
        private const val MOST = 16

        fun read(saved: String): VoicePrint? = runCatching {
            val parts = saved.split(' ')
            require(parts[0] == VERSION && parts.size in 3..MOST)
            VoicePrint(parts.drop(2).map { part ->
                val bytes = Base64.getDecoder().decode(part)
                require(bytes.isNotEmpty() && bytes.size % VoiceShape.SIZE == 0)
                Array(bytes.size / VoiceShape.SIZE) { r ->
                    val length = sqrt((0 until VoiceShape.SIZE).sumOf { bytes[r * VoiceShape.SIZE + it].toDouble().pow(2) }).toFloat()
                    require(length > 0)
                    FloatArray(VoiceShape.SIZE) { bytes[r * VoiceShape.SIZE + it] / length }
                }
            }, parts[1].toFloat().also { require(it.isFinite()) }.coerceIn(VoiceLesson.STRICTEST, VoiceLesson.MOST_LOOSE))
        }.getOrNull()
    }
}

/** Listens for a [VoicePrint] in a stream of sound. */
class VoiceMatcher(private val print: VoicePrint) {
    private val shape = VoiceShape()
    private val followers = print.examples.map(::Follower)

    /** The closest anything came since the last [takeClosest]. */
    private var best = 1f

    /** True when the phrase just ended. [careful] wants it closer, for a phone that opens by it. */
    fun hears(chunk: ShortArray, careful: Boolean = false): Boolean {
        val limit = print.limit - if (careful) CAREFUL else 0f
        var heard = false
        for (row in shape.pass(chunk)) {
            val away = closest(row)
            best = minOf(best, away)
            if (away < limit) heard = true
        }
        return heard
    }

    /** For the log: how close the sound since the last time came to the phrase. */
    fun takeClosest(): Float = best.also { best = 1f }

    /** How far the best example is away. */
    internal fun closest(row: FloatArray): Float = followers.withIndex().minOf { (i, f) -> f.next(row) + if (i < followers.size / 2) 0f else NOISY }

    private companion object {
        const val CAREFUL = 0.03f
        /** An example with noise fits more sounds, so it has to fit better. */
        const val NOISY = 0.04f
    }
}

/** The user says the phrase a few times. Each take is judged at once, and a bad one is only asked for again. */
class VoiceLesson {
    enum class Take { Learned, TooShort, TooLong, Different }

    private val takes = mutableListOf<ShortArray>()
    val count: Int get() = takes.size
    val done: Boolean get() = count >= TAKES

    fun add(sound: ShortArray): Take {
        val words = trim(sound)
        if (words.size < SHORTEST) return Take.TooShort
        if (words.size > LONGEST) return Take.TooLong
        if (takes.isNotEmpty() && takes.minOf { distance(it, words) } > ALIKE) {
            // With one take nobody knows which of the two was wrong. The newer one counts.
            if (takes.size == 1) takes[0] = words
            return Take.Different
        }
        takes += words
        return Take.Learned
    }

    fun print(): VoicePrint {
        val examples = takes.map(::rows)
        // How far the phrase is from itself when this user says it again.
        val own = takes.indices.map { a -> takes.indices.filter { it != a }.minOfOrNull { distance(takes[it], takes[a]) } ?: 0f }.average().toFloat()
        // Few other words are close to a long phrase, so it may be further away.
        val long = ((examples.map { it.size }.average().toFloat() - SHORT_ROWS) * LONG_MAY).coerceIn(0f, LONG_MOST)
        return VoicePrint(examples + takes.mapIndexed { i, take -> rows(inNoise(take, i + 1L)) }, (own * OWN + ROOM).coerceIn(STRICTEST, LOOSEST) + long)
    }

    /** Whether [print] hears the phrase in [sound]. When it only just does not, it gives back a print that does. Null for something else. */
    fun check(print: VoicePrint, sound: ShortArray): VoicePrint? {
        val words = trim(sound)
        if (words.size < SHORTEST) return null
        val matcher = VoiceMatcher(print)
        val away = VoiceShape().pass(inRoom(words)).minOf(matcher::closest)
        return if (away < print.limit - STEP_LOOSER) print else if (away < minOf(print.limit + JUST_MISSED, MOST_LOOSE - STEP_LOOSER)) VoicePrint(print.examples, away + STEP_LOOSER) else null
    }

    private fun distance(a: ShortArray, b: ShortArray): Float {
        val follower = Follower(rows(a))
        return VoiceShape().pass(inRoom(b)).minOf(follower::next)
    }

    /** The rows of the words, without those that hear mostly the room before or after. */
    private fun rows(words: ShortArray): Array<FloatArray> {
        val all = VoiceShape().pass(inRoom(words))
        fun row(sample: Int) = (sample / VoiceShape.STEP - VoiceShape.SEES).toFloat() / VoiceShape.BLOCK
        val first = ceil(row(BEFORE + BEGUN)).toInt()
        val last = row(BEFORE + words.size + ENDED).toInt()
        // A very short word needs a little of what is before it.
        return all.subList(minOf(first, last + 1 - FEWEST_ROWS), last + 1).toTypedArray()
    }

    /** [words] with something loud running next to them. */
    private fun inNoise(words: ShortArray, seed: Long): ShortArray {
        val random = Random(seed)
        var last = 0.0
        val noise = DoubleArray(words.size) { last = last * 0.6 + random.nextGaussian(); last }
        val level = level(words, 0, words.size) / sqrt(noise.sumOf { it * it } / noise.size) / 10.0.pow(LOUD / 20)
        return ShortArray(words.size) { (words[it] + noise[it] * level).roundToInt().coerceIn(-32768, 32767).toShort() }
    }

    /** [words] with a soft hiss that is [QUIET] decibels below, which starts before and ends after them. */
    private fun inRoom(words: ShortArray): ShortArray {
        val random = Random(7)
        val hiss = DoubleArray(BEFORE + words.size + AFTER)
        val last = DoubleArray(8)
        for (i in hiss.indices) { last[i % 8] = random.nextGaussian(); hiss[i] = last.average() }
        val level = level(words, 0, words.size) / sqrt(hiss.sumOf { it * it } / hiss.size) / 10.0.pow(QUIET / 20)
        return ShortArray(hiss.size) { i ->
            val word = words.getOrElse(i - BEFORE) { 0 }
            (word + hiss[i] * level).roundToInt().coerceIn(-32768, 32767).toShort()
        }
    }

    private fun trim(sound: ShortArray): ShortArray {
        val steps = (0 until sound.size - STEP step STEP).map { level(sound, it, it + STEP) }
        val loud = (steps.maxOrNull() ?: 0.0) * 0.08
        val first = steps.indexOfFirst { it > loud }
        if (first < 0 || loud == 0.0) return ShortArray(0)
        val end = steps.indexOfLast { it > loud } + 1
        return sound.copyOfRange(maxOf(0, (first - 2) * STEP), minOf(sound.size, (end + 2) * STEP))
    }

    private fun level(s: ShortArray, from: Int, to: Int): Double {
        var sum = 0.0
        for (i in from until to) sum += s[i].toDouble() * s[i]
        return sqrt(sum / maxOf(1, to - from))
    }

    companion object {
        const val TAKES = 3
        internal const val STRICTEST = 0.33f
        internal const val LOOSEST = 0.40f
        /** Only after a check that nearly worked. */
        internal const val MOST_LOOSE = 0.46f
        private const val STEP_LOOSER = 0.02f
        private const val JUST_MISSED = 0.04f
        private const val ALIKE = 0.45f
        private const val OWN = 0.8f
        private const val ROOM = 0.23f
        private const val SHORT_ROWS = 7
        private const val FEWEST_ROWS = 4
        private const val LONG_MAY = 0.015f
        private const val LONG_MOST = 0.04f
        private const val QUIET = 26.0
        private const val LOUD = 10.0
        private const val STEP = 160
        private const val BEFORE = 24_000
        private const val AFTER = 16_000
        /** A row counts from this much of the phrase on, and until this long after it. */
        private const val BEGUN = 16_000 * 3 / 10
        private const val ENDED = 16_000 * 2 / 10
        private const val SHORTEST = 16_000 / 4
        private const val LONGEST = 16_000 * 3
    }
}
