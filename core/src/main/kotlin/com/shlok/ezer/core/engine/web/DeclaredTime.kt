package com.shlok.ezer.core.engine.web

import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime

/** The time a page declares for itself, in whatever form, as ISO 8601. Never guesses: `yesterday` or an impossible date gives null. */
object DeclaredTime {
    fun read(raw: String): String? {
        val text = raw.trim()
        NUMBERS.find(text)?.let { m ->
            val date = date(m.groupValues[1], m.groupValues[2], m.groupValues[3]) ?: return null
            return date + clock(text.substring(m.range.last + 1))
        }
        val m = DAY_LAST.find(text) ?: MONTH_LAST.find(text) ?: return null
        val (first, second, year) = m.destructured
        val (month, day) = if (first[0].isLetter()) first to second else second to first
        val date = date(year, "${MONTHS.indexOf(month.take(3).lowercase()) + 1}", day) ?: return null
        return date + clock(text.substring(m.range.last + 1).trimStart(','))
    }

    private fun date(year: String, month: String, day: String): String? = try {
        LocalDate.of(year.toInt(), month.toInt(), day.toInt()).toString()
    } catch (_: DateTimeException) { null }

    /** `T10:20:00+08:00` for what follows a date, or nothing when that is no time of day. */
    private fun clock(rest: String): String {
        val m = CLOCK.find(rest) ?: return ""
        val (hour, minute, second, half, zone) = m.destructured
        val h = hour.toInt().let { if (half.isEmpty()) it else if (it in 1..12) it % 12 + (if (half[0] in "pP") 12 else 0) else return "" }
        val time = try { LocalTime.of(h, minute.toInt(), second.ifEmpty { "0" }.toInt()) } catch (_: DateTimeException) { return "" }
        return "T%02d:%02d:%02d".format(java.util.Locale.ROOT, time.hour, time.minute, time.second) + zone(zone)
    }

    private fun zone(text: String): String {
        if (text.isEmpty()) return ""
        val digits = text.filter(Char::isDigit).padEnd(4, '0')
        return if (digits.all { it == '0' }) "Z" else "${text[0]}${digits.take(2)}:${digits.drop(2)}"
    }

    private const val MONTH = "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\\.?"
    private const val DAY = "([0-9]{1,2})(?:st|nd|rd|th)?"
    private const val YEAR = "([0-9]{4})\\b"
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val NUMBERS = Regex("^[^0-9]*([0-9]{4})[-/.\\u5E74]([0-9]{1,2})[-/.\\u6708]([0-9]{1,2})(?![0-9])")
    private val DAY_LAST = Regex("\\b$MONTH\\s+$DAY,?\\s+$YEAR", RegexOption.IGNORE_CASE)
    private val MONTH_LAST = Regex("\\b$DAY\\s+$MONTH,?\\s+$YEAR", RegexOption.IGNORE_CASE)
    private val CLOCK = Regex("^(?:[Tt]|\\s+|\\s*at\\s+)([0-9]{1,2}):([0-9]{2})(?::([0-9]{2})(?:[.,][0-9]+)?)?\\s?([AaPp]\\.?[Mm]\\b)?\\s?([Zz]|[+-][0-9]{2}(?::?[0-9]{2})?)?")
}
