package com.shlok.ezer.core.engine.safety.verify

import java.text.Normalizer

/**
 * One way of writing for texts that are compared: no wide letters, hidden characters, markup or reference numbers, plain digits, and every
 * date with a month name as "2026/10/25" or "10/25".
 */
internal object PlainText {
    private val HIDDEN = Regex("[\\u200B-\\u200D\\u2060\\uFEFF]")
    private val MARKUP = Regex("\\*\\*|__|~~|`")

    /** "(@e12, @e13)", "@v3", "[1]", "[^1]", "【2】". */
    private val REFERENCE = Regex("[(\\[【]\\s*@[ev]\\d+(?:\\s*[,、]\\s*@[ev]\\d+)*+\\s*[)\\]】]|(?<![A-Za-z0-9_])@[ev]\\d+(?!\\d)|\\[\\^?\\d{1,3}]|【\\d{1,3}】")

    private const val MONTHS = "janfebmaraprmayjunjulaugsepoctnovdec"
    private const val MONTH = "(Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|June?|July?|Aug(?:ust)?|Sep(?:t(?:ember)?)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)"
    private const val DAY = "(\\d{1,2})(?:st|nd|rd|th)?"
    private const val YEAR = "(?:,?[ \\t]+(\\d{4}))?(?![\\d:])"
    private val MONTH_DAY = Regex("(?<![A-Za-z0-9])$MONTH\\.?[ \\t]+$DAY$YEAR")
    private val DAY_MONTH = Regex("(?<![A-Za-z0-9:./-])$DAY[ \\t]+$MONTH\\.?(?![A-Za-z])$YEAR")

    private val QUOTE = Regex("「([^」]*)」|『([^』]*)』|“([^”]*)”|\"([^\"]*)\"|‘([^’]*)’")
    private val BETWEEN_WORDS = Regex("[^\\p{L}\\p{N}]+")

    fun withoutReferences(s: String): String = REFERENCE.replace(s, " ")
    fun withoutMarkup(s: String): String = s.replace(HIDDEN, "").replace(MARKUP, "")

    fun of(s: String): String {
        val even = withoutReferences(withoutMarkup(Normalizer.normalize(s, Normalizer.Form.NFKC)))
        val digits = if (even.none { it > '9' && it.isDigit() }) even else buildString { even.forEach { append(if (it.isDigit()) '0' + Character.digit(it, 10) else it) } }
        return DAY_MONTH.replace(MONTH_DAY.replace(digits) { date(it, 1, 2) }) { date(it, 2, 1) }
    }

    private fun date(m: MatchResult, month: Int, day: Int): String {
        val number = m.groupValues[day].toInt()
        if (number !in 1..31) return m.value
        val numeric = "${MONTHS.indexOf(m.groupValues[month].take(3).lowercase()) / 3 + 1}/$number"
        return if (m.groupValues[3].isEmpty()) numeric else "${m.groupValues[3]}/$numeric"
    }

    /** Only letters and digits. */
    fun letters(s: String): String = s.filter(Char::isLetterOrDigit)
    fun squeezed(s: String): String = letters(s).lowercase()
    fun words(s: String): List<String> = s.lowercase().split(BETWEEN_WORDS).filter(String::isNotEmpty)

    fun quotes(s: String): List<String> = QUOTE.findAll(s).mapNotNull { m -> m.groupValues.drop(1).firstOrNull(String::isNotEmpty) }.toList()
    fun withoutQuotes(s: String, by: (String) -> String = { " " }): String = QUOTE.replace(s) { by(it.value) }

    fun isAsciiLetter(c: Char) = c in 'a'..'z' || c in 'A'..'Z'
    fun isAscii(c: Char) = isAsciiLetter(c) || c in '0'..'9'
}
