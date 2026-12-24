package com.shlok.ezer.core.voice

import java.text.Normalizer
import java.util.Locale

/**
 * The words that wake Ezer up. The user can choose any, so they are cut into the pieces the listening model knows.
 * The model knows English letters only.
 */
object WakePhrase {
    const val MAX_LENGTH = 40

    /** What to say to the user about a phrase. [Good] and [Short] can be used, the others cannot. */
    enum class Quality { Good, Short, Empty, Long, Letters }

    fun quality(text: String): Quality {
        val words = clean(text)
        val letters = words.count { it in 'A'..'Z' }
        return when {
            text.isBlank() -> Quality.Empty
            text.trim().length > MAX_LENGTH -> Quality.Long
            // Digits and other scripts would be left out, and Ezer would listen for something else than the user reads.
            words(text) != text || fold(text).any { it.isLetterOrDigit() && it.uppercaseChar() !in 'A'..'Z' } || letters < 2 -> Quality.Letters
            letters < SHORT || sounds(words) < 3 -> Quality.Short
            else -> Quality.Good
        }
    }

    /** Without emoji and other signs nobody can say: "Nova 🦊" is said as "Nova". */
    fun words(text: String): String {
        val signs = text.codePoints().toArray().filter { Character.getType(it).toByte() in SIGNS || it in JOINERS }.toSet()
        if (signs.isEmpty()) return text
        return buildString { text.codePoints().forEach { if (it !in signs) appendCodePoint(it) } }.trim()
    }

    fun usable(text: String): Boolean = quality(text) in setOf(Quality.Good, Quality.Short)

    /** The phrase in pieces, one line for each way to say it, or null when it cannot be used. */
    fun lines(text: String): String? {
        if (!usable(text)) return null
        return spoken(clean(text)).mapNotNull(::pieces).distinct().joinToString("\n") { it.joinToString(" ") }.ifEmpty { null }
    }

    /**
     * How the model writes down the phrase when this user says it: "hey as her" for "Hey Ezer". Listening for that too makes an accent
     * or a made-up name work. Null for a cough, silence or other words, which must never wake Ezer up.
     */
    fun taught(phrase: String, heard: List<String>): String? {
        val said = heard.filter { it.isNotBlank() }
        if (said.any { it !in SCORES }) return null
        val letters = said.joinToString("").filter { it in 'A'..'Z' }
        val meant = clean(phrase).filter { it in 'A'..'Z' }
        if (letters.length < SHORT || said.size < 3 || distance(letters, meant) > maxOf(letters.length, meant.length) * STRANGE) return null
        return said.joinToString(" ")
    }

    private fun distance(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            val next = IntArray(b.length + 1).also { it[0] = i + 1 }
            for (j in b.indices) next[j + 1] = minOf(next[j] + 1, row[j + 1] + 1, row[j] + if (a[i] == b[j]) 0 else 1)
            row = next
        }
        return row[b.length]
    }

    /** True for text that says the phrase, so an answer that Ezer reads aloud can be told apart from the user. */
    fun within(phrase: String, text: String): Boolean = clean(phrase).let { it.isNotEmpty() && " $it " in " ${clean(text)} " }

    /** The best split: the one whose pieces are the most likely together. */
    internal fun pieces(words: String): List<String>? {
        val text = START + words.replace(' ', START)
        val best = DoubleArray(text.length + 1) { Double.NEGATIVE_INFINITY }.also { it[0] = 0.0 }
        val from = IntArray(text.length + 1)
        for (end in 1..text.length) for (start in maxOf(0, end - LONGEST) until end) {
            val score = SCORES[text.substring(start, end)] ?: continue
            if (best[start] + score > best[end]) { best[end] = best[start] + score; from[end] = start }
        }
        if (best[text.length] == Double.NEGATIVE_INFINITY) return null
        return generateSequence(text.length) { from[it].takeIf { _ -> it > 0 } }.zipWithNext { end, start -> text.substring(start, end) }.toList().asReversed()
    }

    private fun fold(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private fun clean(text: String): String =
        fold(text).uppercase(Locale.ROOT).replace('’', '\'').replace(Regex("[^A-Z']+"), " ").trim()

    private fun sounds(words: String) = Regex("[AEIOUY]+").findAll(words).count()

    /** Names the model would read differently from how people say them. */
    private fun spoken(words: String): List<String> =
        listOf(words) + (SAID[words.substringAfterLast(' ')]?.map { words.substringBeforeLast(' ', "").let { w -> if (w.isEmpty()) it else "$w $it" } }.orEmpty())

    private val SIGNS = setOf(Character.OTHER_SYMBOL, Character.MODIFIER_SYMBOL, Character.SURROGATE, Character.UNASSIGNED)
    private val JOINERS = setOf(0x200D, 0xFE0F, 0x20E3)
    private const val START = '▁'
    private const val SHORT = 5
    private const val STRANGE = 0.6
    private val SAID = mapOf("EZER" to listOf("EASER", "EEZER", "EZZER", "AS HER"))
    private val SCORES: Map<String, Double> by lazy {
        checkNotNull(WakePhrase::class.java.getResourceAsStream("/wake/pieces.txt")).bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() }.associate { it.substringBeforeLast(' ') to it.substringAfterLast(' ').toDouble() }
        }
    }
    private val LONGEST by lazy { SCORES.keys.maxOf { it.length } }
}
