package com.shlok.ezer.core.engine.safety.verify

import java.math.BigDecimal
import java.math.MathContext
import java.time.DayOfWeek
import java.time.LocalDate

/** Values of an answer that stand nowhere but follow from what was read: "3 × ₹200 = ₹600", "about 5 million", the date of "tomorrow". */
internal object Derived {
    // Sums

    private const val MONEY = "([¥$€£₹]?)"
    private const val VALUE = "(\\d++(?:(?:,\\d{2}(?!\\d))*+,\\d{3}(?!\\d))*+(?:\\.\\d++)?+)"
    private const val OPERAND = "$MONEY\\s*$VALUE\\s*([\\p{L}℃°%]{0,4})\\s*(?:[(（][^()（）\\n]{1,20}[)）])?\\s*"
    private val SUM = Regex("$OPERAND([+\\-−×*÷/])\\s*$OPERAND(=|≈)\\s*((?i:about|approx\\.?|around)\\s*|~|≈)?\\s*$MONEY\\s*$VALUE(\\s*%)?\\s*([\\p{L}℃°]{0,4})")

    private class Measure(val of: String, val size: BigDecimal)

    private val MEASURES: Map<String, Measure> = buildMap {
        fun put(of: String, size: Int, names: String) = names.split(' ').forEach { put(it, Measure(of, BigDecimal(size))) }
        put("length", 1000, "km kilometers kilometres"); put("length", 1, "m meters metres")
        put("mass", 1000, "kg kilograms"); put("mass", 1, "g grams")
        put("time", 3600, "h hours hrs"); put("time", 60, "min minutes mins"); put("time", 1, "s seconds secs")
        put("percent", 1, "% percent")
        put("usd", 1, "$ USD dollars"); put("inr", 1, "₹ INR rupees Rs"); put("eur", 1, "€ EUR euros"); put("gbp", 1, "£ GBP pounds"); put("cny", 1, "¥ CNY RMB")
    }

    /** Results that are calculated right from two numbers which both were [read]. */
    fun sums(text: String, read: (String) -> Boolean): Set<String> = text.lines().filter { '=' in it || '≈' in it }.flatMap { SUM.findAll(it) }.mapNotNullTo(HashSet()) { m ->
        val g = m.groupValues
        if (!read(g[2]) || !read(g[6])) return@mapNotNullTo null
        val percent = g[12].isNotBlank()
        var a = number(g[2]) ?: return@mapNotNullTo null
        var b = number(g[6]) ?: return@mapNotNullTo null
        val said = number(g[11]) ?: return@mapNotNullTo null
        var result = said
        if (g[4] in "+-−") {
            val left = operand(g[1], g[3])
            val right = operand(g[5], g[7])
            val whole = measure(g[10], if (percent) "%" else g[13])
            val measures = listOfNotNull(left, right, whole)
            // Hours and rupees cannot be added.
            if (measures.distinctBy { it.of }.size > 1) return@mapNotNullTo null
            val usual = measures.firstOrNull()
            if (usual != null) {
                a *= (left ?: usual).size
                b *= (right ?: usual).size
                result *= (whole ?: left ?: usual).size
            }
        }
        val right = when (g[4]) {
            "+" -> a + b
            "-", "−" -> a - b
            "×", "*" -> a * b
            else -> if (b.signum() == 0) return@mapNotNullTo null else a.divide(b, MathContext.DECIMAL64) * (if (percent) BigDecimal(100) else BigDecimal.ONE)
        }
        g[11].replace(",", "").takeIf { isRounded(result, right, roughly = g[8] == "≈" || g[9].isNotEmpty()) }
    }

    private fun number(s: String) = s.replace(",", "").toBigDecimalOrNull()

    private fun measure(sign: String, word: String): Measure? = MEASURES[sign] ?: MEASURES[word] ?: MEASURES.entries.firstOrNull { it.key.length > 1 && it.key.equals(word, ignoreCase = true) }?.value
        ?: MEASURES.entries.filter { (name, _) -> word.startsWith(name, ignoreCase = PlainText.isAsciiLetter(name[0])) && word.getOrNull(name.length)?.let(PlainText::isAsciiLetter) != true }.maxByOrNull { it.key.length }?.value

    /** A word that is no known measure still has to be the same on both sides. */
    private fun operand(sign: String, word: String): Measure? = measure(sign, word) ?: (sign + word.trim()).ifBlank { null }?.let { Measure("other:" + it.lowercase(), BigDecimal.ONE) }

    // Rounding

    private val ROUGHLY = Regex("(?:(?i:about|approx\\.?|around)|~|≈)\\s*[¥$€£₹]?\\s*$")
    private const val ROUND_TO_MILLIONS = 6
    private val ROUND_AT_MOST = BigDecimal("0.05")

    /** "about 5,300" for a 5,312 that was [read]. */
    fun rounded(text: String, read: List<BigDecimal>): Set<String> = if (read.isEmpty()) emptySet() else text.lines().flatMapTo(HashSet()) { line ->
        Figure.all(line).filter { f -> f.value != null && ROUGHLY.containsMatchIn(line.substring(0, f.range.first)) && read.any { isRounded(f.value, it, roughly = true) } }.map { it.text }
    }

    /** Whether [said] is [exact] up to the last place it gives. Only a value that is called rough may be rounded to tens and more, by at most 5 percent. */
    private fun isRounded(said: BigDecimal, exact: BigDecimal, roughly: Boolean): Boolean {
        val off = (said - exact).abs()
        if (off.signum() == 0) return true
        val zeros = -said.stripTrailingZeros().scale()
        val place = if (said.scale() > 0) -said.scale() else if (roughly) zeros.coerceIn(0, ROUND_TO_MILLIONS) else 0
        if (off * BigDecimal(2) > BigDecimal.ONE.scaleByPowerOfTen(place)) return false
        return !roughly || exact.signum() != 0 && off.divide(exact.abs(), MathContext.DECIMAL64) <= ROUND_AT_MOST
    }

    // Days

    private val DAY_WORD = Regex("\\b(?:today|tomorrow|yesterday|(?:this\\s+|next\\s+|on\\s+)?(monday|tuesday|wednesday|thursday|friday|saturday|sunday))\\b", RegexOption.IGNORE_CASE)
    private const val WEEK = 7L

    /** The days that [texts] mean by "tomorrow" or "on Friday". */
    fun days(texts: List<String>, today: LocalDate): Set<LocalDate> = texts.flatMapTo(HashSet()) { t ->
        DAY_WORD.findAll(t).flatMap { m ->
            when (m.value.lowercase()) {
                "today" -> sequenceOf(today)
                "tomorrow" -> sequenceOf(today.plusDays(1))
                "yesterday" -> sequenceOf(today.minusDays(1))
                else -> DayOfWeek.valueOf(m.groupValues[1].uppercase()).let { day -> (-1..WEEK).asSequence().map(today::plusDays).filter { it.dayOfWeek == day } }
            }
        }
    }

    /** Whether a date as it is written means one of [days]. A time of day does not. */
    fun isOneOf(date: String, days: Set<LocalDate>): Boolean {
        if (':' in date) return false
        val n = Figure.parts(date).map { it.toIntOrNull() ?: return false }
        return when {
            n.size == 3 && n[0] >= 1000 -> days.any { it.year == n[0] && it.monthValue == n[1] && it.dayOfMonth == n[2] }
            n.size == 2 && !YEAR_FIRST.containsMatchIn(date) -> days.any { it.monthValue == n[0] && it.dayOfMonth == n[1] }
            else -> false
        }
    }

    private val YEAR_FIRST = Regex("^\\s*\\d{4}")
}
