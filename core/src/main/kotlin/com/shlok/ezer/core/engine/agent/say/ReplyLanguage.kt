package com.shlok.ezer.core.engine.agent.say

import java.lang.Character.UnicodeScript

/**
 * Notices an answer that is written in another script than the user writes in. Latin letters are one family: whether it is French or English is not judged.
 * Text is counted in units: a word, or a single sign where a script has no words with spaces.
 */
internal object ReplyLanguage {
    const val MIN_USER_UNITS = 3
    const val MIN_ANSWER_UNITS = 20

    /** So much of an answer has to be in the other script. */
    const val MISMATCH_SHARE = 0.6

    /** A line or cell with no more than this is likely to be a name. */
    const val NAME_UNITS = 6

    /** Han signs next to this share of kana are Japanese. */
    const val KANA_SHARE = 0.1

    data class Family(val display: String)
    data class Mismatch(val answer: Family, val user: Family)

    val CHINESE = Family("Chinese")
    val JAPANESE = Family("Japanese")
    val KOREAN = Family("Korean")

    private enum class Sign { Han, Kana, Other }
    private data class Kind(val sign: Sign, val script: UnicodeScript? = null)

    fun mismatch(user: String, answer: String): Mismatch? {
        val asked = units(user, skipNames = false)
        val said = units(stripQuoted(answer), skipNames = true)
        if (asked.values.sum() < MIN_USER_UNITS || said.values.sum() < MIN_ANSWER_UNITS) return null
        val theirs = asked.maxBy { it.value }.key
        val (ours, count) = said.maxBy { it.value }
        return if (ours != theirs && count >= said.values.sum() * MISMATCH_SHARE) Mismatch(ours, theirs) else null
    }

    fun units(text: String, skipNames: Boolean): Map<Family, Int> {
        val counts = LinkedHashMap<Kind, Int>()
        for (cell in text.split(CELL)) {
            val runs = runsOf(cell)
            if (skipNames && runs.size == 1 && runs[0].second <= NAME_UNITS) continue
            for ((kind, n) in runs) counts.merge(kind, n, Int::plus)
        }
        fun of(sign: Sign) = counts[Kind(sign)] ?: 0
        val kana = of(Sign.Kana)
        val han = if (kana > 0 && kana >= (kana + of(Sign.Han)) * KANA_SHARE) JAPANESE else CHINESE
        val out = LinkedHashMap<Family, Int>()
        for ((kind, n) in counts) out.merge(if (kind.sign == Sign.Other) family(kind.script!!) else han, n, Int::plus)
        return out
    }

    private fun family(script: UnicodeScript) = if (script == UnicodeScript.HANGUL) KOREAN else Family(script.name.lowercase().replaceFirstChar(Char::uppercaseChar) + " script")

    /** Stretches in one script, with their units. Digits and most marks end a stretch, spaces only a word. */
    private fun runsOf(cell: String): List<Pair<Kind, Int>> {
        val out = mutableListOf<Pair<Kind, Int>>()
        val word = StringBuilder()
        var kind: Kind? = null
        var units = 0
        fun endWord() { if (counts(word)) units++; word.clear() }
        fun endRun() { endWord(); kind?.let { if (units > 0) out += it to units }; kind = null; units = 0 }
        for (cp in cell.codePoints()) {
            val type = Character.getType(cp)
            if (type == Character.NON_SPACING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt()) continue
            if (!Character.isLetter(cp)) {
                if (cp in BETWEEN_WORDS) endWord() else endRun()
                continue
            }
            val script = UnicodeScript.of(cp)
            val now = when (script) {
                // Letters of no script, such as a sign for longer sounds.
                UnicodeScript.COMMON, UnicodeScript.INHERITED -> continue
                UnicodeScript.HAN -> Kind(Sign.Han)
                UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA -> Kind(Sign.Kana)
                else -> Kind(Sign.Other, script)
            }
            if (now != kind) { endRun(); kind = now }
            if (now.sign == Sign.Other) word.appendCodePoint(cp) else units++
        }
        endRun()
        return out
    }

    /** NASA and USB are the same everywhere. */
    private fun counts(word: CharSequence): Boolean = word.isNotEmpty() && when (UnicodeScript.of(Character.codePointAt(word, 0))) {
        UnicodeScript.LATIN, UnicodeScript.CYRILLIC -> word.any(Char::isLowerCase)
        else -> true
    }

    /** An answer may well quote something in another language. */
    fun stripQuoted(text: String): String {
        val open = NOT_SAID.fold(text) { s, quote -> quote.replace(s, " ") }
        // Brackets within brackets go from the inside.
        return generateSequence(open) { s -> BRACKETS.replace(s, " ").takeIf { it != s } }.last()
    }

    private val BETWEEN_WORDS = " -'’".map(Char::code)
    private val CELL = Regex("[\\n|\u3001]")
    private val NOT_SAID = listOf(
        "```[\\s\\S]*?```", "`[^`\\n]*`", "(?i)\\b(?:https?://|www\\.)\\S+", "<[^<>\\n]*>",
        "“[^”\\n]*”|\"[^\"\\n]*\"|\u300A[^\u300B\\n]*\u300B|\u300C[^\u300D\\n]*\u300D",
    ).map(::Regex)
    private val BRACKETS = Regex("[(\uFF08][^()\uFF08\uFF09\\n]*[)\uFF09]")
}
