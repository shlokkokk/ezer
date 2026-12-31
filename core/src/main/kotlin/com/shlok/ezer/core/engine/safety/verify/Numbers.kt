package com.shlok.ezer.core.engine.safety.verify

import java.math.BigDecimal

/** A number as it is written, with the "million" behind it. Two are the same when they are worth the same. */
internal class Figure(val digits: String, val magnitude: String, val range: IntRange, private val end: Int) {
    val value: BigDecimal? = digits.toBigDecimalOrNull()?.let { n -> BigDecimal(n.movePointRight(POWERS[magnitude.lowercase()] ?: 0).stripTrailingZeros().toPlainString()) }
    val text: String get() = digits + magnitude

    fun same(other: Figure): Boolean =
        digits == other.digits && (magnitude.isEmpty() || magnitude == other.magnitude) || value != null && other.value != null && value.compareTo(other.value) == 0

    /** Whether it stands alone in [text], or with a unit: "5km", but not "A52s5G". */
    fun standsAloneIn(text: String): Boolean = standsAlone(text, range.first, end)

    companion object {
        private val POWERS = mapOf("thousand" to 3, "lakh" to 5, "lac" to 5, "lakhs" to 5, "million" to 6, "crore" to 7, "crores" to 7, "billion" to 9, "bn" to 9)
        private val MAGNITUDES = POWERS.keys.sortedByDescending { it.length }.joinToString("|")
        private val NUMBER = Regex("(?<!\\d)(?<!\\d[.,])\\d++(?:[.,]\\d++)*+(?:[ \\t]*+((?i:$MAGNITUDES))(?![A-Za-z]))?")
        /** "1,234,567", also "12,34,567". */
        private val GROUPED = Regex("(?:\\d{1,3}(?:,\\d{3})++|\\d{1,2}(?:,\\d{2}(?!\\d))++,\\d{3})(?:\\.\\d+)?")

        fun all(s: String): List<Figure> = NUMBER.findAll(s).map { m ->
            val written = m.value.takeWhile { it.isDigit() || it in ".," }
            Figure(if (GROUPED.matches(written)) written.replace(",", "") else written, m.groupValues[1], m.range, m.range.first + written.length)
        }.toList()

        /** The runs of digits, without zeros in front: "2026/01/05" is 2026, 1 and 5. */
        fun parts(s: String): List<String> = RUN.findAll(s).map(::part).toList()
        fun partsAlone(s: String): List<String> = RUN.findAll(s).filter { standsAlone(s, it.range.first, it.range.last + 1) }.map(::part).toList()

        private val RUN = Regex("\\d+")
        private fun part(m: MatchResult) = m.value.trimStart('0').ifEmpty { "0" }

        private fun standsAlone(s: String, from: Int, to: Int): Boolean {
            if (from > 0 && PlainText.isAscii(s[from - 1])) return false
            var i = to
            while (i < s.length && PlainText.isAsciiLetter(s[i])) i++
            return i == to || i == s.length || s[i] !in '0'..'9'
        }
    }
}
