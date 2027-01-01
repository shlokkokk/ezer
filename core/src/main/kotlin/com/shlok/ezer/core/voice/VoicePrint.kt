package com.shlok.ezer.core.voice

import java.util.Base64
import java.util.Random
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * How one person says one phrase: the shape of a few recordings, never the recordings. [clean] is as they were said, [noisy] the
 * same with noise over them, [later] comes from using it, in the rooms and moods of every day. [limit] is how close is close enough
 * for [clean].
 */
class VoicePrint internal constructor(
    internal val clean: List<Array<FloatArray>>, internal val noisy: List<Array<FloatArray>>, val limit: Float, internal val later: List<Array<FloatArray>> = emptyList(),
) {
    fun save(): String = "$VERSION $limit ${clean.size} ${noisy.size} " + (clean + noisy + later).joinToString(" ") { rows ->
        Base64.getEncoder().encodeToString(rows.flatMap { row ->
            val most = row.maxOf(::abs)
            row.map { (it / most * 127).roundToInt().toByte() }
        }.toByteArray())
    }

    /** With one more way to say it. The oldest of [later] goes when there are many, what the user taught always stays. */
    internal fun with(rows: Array<FloatArray>) = VoicePrint(clean, noisy, limit, (later + listOf(rows)).takeLast(LATER))

    override fun equals(other: Any?) = other is VoicePrint && other.save() == save()
    override fun hashCode() = save().hashCode()

    companion object {
        /** What version 1 saved came from another way to listen. Such a voice is learned again. */
        private const val VERSION = "3"
        private const val MOST = 24
        internal const val LATER = 4

        fun read(saved: String): VoicePrint? = runCatching {
            val parts = saved.split(' ')
            require(parts.size in 3..MOST)
            val before = if (parts[0] == VERSION) 4 else 2
            require(before == 4 || parts[0] == "2")
            val all = parts.drop(before).map(::rows)
            val clean = if (before == 4) parts[2].toInt() else (all.size + 1) / 2
            val noisy = if (before == 4) parts[3].toInt() else all.size - clean
            require(clean > 0 && noisy >= 0 && clean + noisy <= all.size)
            VoicePrint(
                all.take(clean), all.subList(clean, clean + noisy),
                parts[1].toFloat().also { require(it.isFinite()) }.coerceIn(VoiceLesson.STRICTEST, VoiceLesson.MOST_LOOSE), all.drop(clean + noisy),
            )
        }.getOrNull()

        private fun rows(part: String): Array<FloatArray> {
            val bytes = Base64.getDecoder().decode(part)
            require(bytes.isNotEmpty() && bytes.size % VoiceShape.SIZE == 0)
            return Array(bytes.size / VoiceShape.SIZE) { r ->
                val length = sqrt((0 until VoiceShape.SIZE).sumOf { bytes[r * VoiceShape.SIZE + it].toDouble().pow(2) }).toFloat()
                require(length > 0)
                FloatArray(VoiceShape.SIZE) { bytes[r * VoiceShape.SIZE + it] / length }
            }
        }
    }
}

/** Listens for a [VoicePrint] in a stream of sound. */
class VoiceMatcher(private val print: VoicePrint) {
    private val shape = VoiceShape()
    private val followers = print.clean.map { Follower(it) to 0f } + print.noisy.map { Follower(it) to NOISY } + print.later.map { Follower(it) to LATER }
    private val past = ArrayDeque<FloatArray>()

    /** The closest anything came since the last [takeClosest]. */
    private var best = 1f

    /** How close the last chunk came. */
    var away = 1f
        private set

    /** The phrase as it was just said, when it was surely the phrase and not the same as what is known. */
    var news: VoicePrint? = null
        private set

    /** True when the phrase just ended. [careful] wants it closer, for a phone that opens by it. */
    fun hears(chunk: ShortArray, careful: Boolean = false): Boolean {
        val limit = print.limit - if (careful) CAREFUL else 0f
        var heard = false
        away = 1f
        for (row in shape.pass(chunk)) {
            past.addLast(row)
            if (past.size > KEPT) past.removeFirst()
            val now = closest(row)
            away = minOf(away, now)
            best = minOf(best, now)
            if (now < limit) { heard = true; remember(now) }
        }
        return heard
    }

    private fun remember(away: Float) {
        // Measured against what was taught, or what it learns could drift to another word step by step.
        if (away < KNOWN || taught > print.limit - SURE) return
        news = print.with(past.toList().takeLast(nearest).toTypedArray())
    }

    /** For the log: how close the sound since the last time came to the phrase. */
    fun takeClosest(): Float = best.also { best = 1f }

    /** How many rows the phrase had in the best match of the last [closest]. */
    private var nearest = 0
    private var taught = 1f
    private val lessons = print.clean.size + print.noisy.size

    /** How far the best example is away. */
    internal fun closest(row: FloatArray): Float {
        var least = 1f
        taught = 1f
        for ((i, known) in followers.withIndex()) {
            val (follower, more) = known
            val away = follower.next(row) + more
            if (i < lessons) taught = minOf(taught, away)
            if (away < least) { least = away; nearest = follower.length }
        }
        return least
    }

    private companion object {
        const val CAREFUL = 0.03f
        /** An example with noise fits more sounds, so it has to fit better. */
        const val NOISY = 0.04f
        const val LATER = 0.03f
        /** Nearer than this it is what is known already. */
        const val KNOWN = 0.12f
        /** A sound that only just counts is nothing to learn from. */
        const val SURE = 0.05f
        /** Rows of the longest phrase, five seconds. */
        const val KEPT = 64
    }
}

/**
 * The user says the phrase a few times, each time as it comes. Nothing said is taken as the right one: the takes that belong
 * together count, so a wrong one at any place, also the first, only costs one more try. Noises do not count at all.
 */
class VoiceLesson(private val speech: (List<FloatArray>) -> Boolean = VoiceShape::isSpeech) {
    /** [Works]: it was learned before, and this was heard with it. */
    enum class Take { Learned, Works, Noise, TooShort, TooLong, Different }

    private class Said(val words: ShortArray, val rows: Array<FloatArray>, val stream: List<FloatArray>)

    private val said = mutableListOf<Said>()
    private var takes = listOf<Said>()
    private val missed = mutableListOf<Said>()

    val count: Int get() = takes.size.coerceAtMost(TAKES)

    /** What was learned, once there are enough takes. */
    var print: VoicePrint? = null
        private set

    fun add(sound: ShortArray): Take {
        val words = trim(sound)
        if (words.size < SHORTEST) return Take.TooShort
        if (words.size > LONGEST) return Take.TooLong
        val stream = VoiceShape().pass(inRoom(words))
        val new = Said(words, rows(words, stream), stream)
        if (!speech(new.rows.toList())) return Take.Noise
        print?.let { return check(it, new) }
        said += new
        if (said.size > KEPT) said.removeAt(0)
        val before = count
        sort()
        return if (count > before) Take.Learned else Take.Different
    }

    /** The largest group of takes that sound like one of them. Of two as large the newer one. */
    private fun sort() {
        takes = said.map { one -> said.filter { it === one || distance(one, it) < ALIKE || distance(it, one) < ALIKE } }.withIndex()
            .maxWith(compareBy({ it.value.size }, { it.index })).value
        if (takes.size >= TAKES) print = learn()
    }

    private fun learn(): VoicePrint {
        val takes = takes.takeLast(TAKES + 1)
        // How far the phrase is from itself when this user says it again.
        val own = takes.map { a -> takes.filter { it !== a }.minOf { distance(it, a) } }.average().toFloat()
        // Few other words are close to a long phrase, so it may be further away.
        val long = ((takes.map { it.rows.size }.average().toFloat() - SHORT_ROWS) * LONG_MAY).coerceIn(0f, LONG_MOST)
        return VoicePrint(takes.map { it.rows }, takes.mapIndexed(::noisy), (own * OWN + ROOM).coerceIn(STRICTEST, LOOSEST) + long)
    }

    /** Whether what was learned hears [new]. Then it is one more example. When it only just does not, the limit gives a little. */
    private fun check(known: VoicePrint, new: Said): Take {
        val matcher = VoiceMatcher(known)
        val away = new.stream.minOf(matcher::closest)
        if (away < minOf(known.limit + JUST_MISSED, MOST_LOOSE - STEP_LOOSER)) {
            print = VoicePrint(known.clean + listOf(new.rows), known.noisy + listOf(noisy(known.clean.size, new)), maxOf(known.limit, away + STEP_LOOSER))
            return Take.Works
        }
        missed += new
        if (missed.size == TAKES) {
            // What was learned is not how the user says it. These last ones are, as far as they belong together.
            said.clear(); said += missed; missed.clear()
            print = null
            sort()
        }
        return Take.Different
    }

    private fun noisy(at: Int, take: Said): Array<FloatArray> = inNoise(take.words, at + 1L).let { rows(it, VoiceShape().pass(inRoom(it))) }

    private fun distance(a: Said, b: Said): Float {
        val follower = Follower(a.rows)
        return b.stream.minOf(follower::next)
    }

    /** The rows of the words, without those that hear mostly the room before or after. */
    private fun rows(words: ShortArray, all: List<FloatArray>): Array<FloatArray> {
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
        /** Of two takes of one person. Other words are this close once in forty times. */
        private const val ALIKE = 0.50f
        private const val KEPT = 8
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
