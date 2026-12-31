package com.shlok.ezer.core.voice

import java.util.Base64
import java.util.Random
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * How one person says one phrase: the shape of a few recordings, never the recordings. The first half of [examples] is as they
 * were said, the second half the same with a noisy room behind. [limit] is how close is close enough for the first half.
 */
class VoicePrint internal constructor(internal val examples: List<Array<FloatArray>>, val limit: Float) {
    fun save(): String = "$VERSION $limit " + examples.joinToString(" ") { rows ->
        Base64.getEncoder().encodeToString(ByteArray(rows.size * VoiceShape.SIZE) { (rows[it / VoiceShape.SIZE][it % VoiceShape.SIZE] * 127).roundToInt().toByte() })
    }

    override fun equals(other: Any?) = other is VoicePrint && other.save() == save()
    override fun hashCode() = save().hashCode()

    companion object {
        private const val VERSION = "1"

        fun read(saved: String): VoicePrint? = runCatching {
            val parts = saved.split(' ')
            require(parts[0] == VERSION && parts.size in 3..MOST)
            VoicePrint(parts.drop(2).map { part ->
                val bytes = Base64.getDecoder().decode(part)
                require(bytes.isNotEmpty() && bytes.size % VoiceShape.SIZE == 0)
                Array(bytes.size / VoiceShape.SIZE) { r -> FloatArray(VoiceShape.SIZE) { bytes[r * VoiceShape.SIZE + it] / 127f } }
            }, parts[1].toFloat().coerceIn(VoiceLesson.STRICTEST, VoiceLesson.MOST_LOOSE))
        }.getOrNull()

        private const val MOST = 16
    }
}

/** Listens for a [VoicePrint] in a stream of sound. */
class VoiceMatcher(private val print: VoicePrint) {
    private val shape = VoiceShape()
    private val followers = print.examples.map(::Follower)
    private var since = Int.MAX_VALUE

    /** True for about a second after something that is not the phrase for sure, but could be. */
    val near: Boolean get() = since < NEAR_ROWS

    /** True when the phrase just ended. [careful] wants it closer, for a phone that opens by it. */
    fun hears(chunk: ShortArray, careful: Boolean = false): Boolean {
        val limit = print.limit - if (careful) CAREFUL else 0f
        var heard = false
        for (row in shape.pass(chunk)) {
            val away = closest(row)
            if (away < limit) heard = true
            if (away < limit + NEAR) since = 0 else if (since < Int.MAX_VALUE) since++
        }
        return heard
    }

    /** How far the best example is away. */
    internal fun closest(row: FloatArray): Float {
        var best = 1f
        followers.forEachIndexed { i, f -> best = minOf(best, f.next(row) - if (i < followers.size / 2) 0f else NOISY_MAY) }
        return best
    }

    private companion object {
        const val CAREFUL = 0.02f
        const val NOISY_MAY = 0.03f
        const val NEAR = 0.05f
        const val NEAR_ROWS = 60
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
        // How far the phrase is from itself when this user says it again.
        val own = takes.indices.maxOfOrNull { a -> takes.indices.filter { it != a }.minOfOrNull { distance(takes[it], takes[a]) } ?: 0f } ?: 0f
        return VoicePrint(takes.map { rows(it, QUIET) } + takes.map { rows(it, NOISY) }, (own * ROOM).coerceIn(STRICTEST, LOOSEST))
    }

    /** Whether [print] hears the phrase in [sound]. When it only just does not, it gives back a print that does. Null for something else. */
    fun check(print: VoicePrint, sound: ShortArray): VoicePrint? {
        val words = trim(sound)
        if (words.size < SHORTEST) return null
        val matcher = VoiceMatcher(print)
        val away = VoiceShape().pass(inRoom(words, QUIET)).minOf(matcher::closest)
        return if (away < print.limit) print else if (away < MOST_LOOSE - STEP_LOOSER) VoicePrint(print.examples, away + STEP_LOOSER) else null
    }

    private fun distance(a: ShortArray, b: ShortArray): Float {
        val follower = Follower(rows(a, QUIET))
        return VoiceShape().pass(inRoom(b, QUIET)).minOf(follower::next)
    }

    /** The rows of the words, without those of the room before and after. */
    private fun rows(words: ShortArray, over: Double): Array<FloatArray> {
        val all = VoiceShape().pass(inRoom(words, over))
        val first = BEFORE / VoiceShape.HOP
        return all.subList(first, minOf(all.size, first + words.size / VoiceShape.HOP)).toTypedArray()
    }

    /** [words] with a soft hiss that is [over] decibels below, which starts before and ends after them. */
    private fun inRoom(words: ShortArray, over: Double): ShortArray {
        val random = Random(7)
        val hiss = DoubleArray(BEFORE + words.size + BEFORE)
        val last = DoubleArray(8)
        for (i in hiss.indices) { last[i % 8] = random.nextGaussian(); hiss[i] = last.average() }
        val level = level(words, 0, words.size) / sqrt(hiss.sumOf { it * it } / hiss.size) / Math.pow(10.0, over / 20)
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
        internal const val STRICTEST = 0.28f
        internal const val LOOSEST = 0.32f
        /** Only after a check that nearly worked. */
        internal const val MOST_LOOSE = 0.35f
        private const val STEP_LOOSER = 0.01f
        private const val ALIKE = 0.40f
        private const val ROOM = 1.1f
        private const val QUIET = 30.0
        private const val NOISY = 10.0
        private const val STEP = 160
        private const val BEFORE = 8_000
        private const val SHORTEST = 16_000 * 3 / 10
        private const val LONGEST = 16_000 * 3
    }
}
