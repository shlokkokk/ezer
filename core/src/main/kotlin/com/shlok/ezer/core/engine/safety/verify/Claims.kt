package com.shlok.ezer.core.engine.safety.verify

import java.math.BigDecimal

/** What an answer claims that can be looked up: quotes, dates, numbers that mean something, and names like "A52s5G". All texts are [PlainText]. */
internal object Claims {
    /** Counts of a list or a ranking, which nobody has to find: "2. Pixel", "Step 3", "#4", "1st". */
    private const val LIST_START = "(?m)(?:^|(?<=[「『“\"‘]))[ \\t]*\\d{1,3}"
    private val POSITION = Regex(
        "(?i:step|item|page|episode|chapter|part|round|question|rank|top)[ \\t]*\\d+|(?i:no)\\.[ \\t]*\\d+|#\\d+|\\d+(?i:st|nd|rd|th)(?![A-Za-z])|(?m)^[ \\t]*\\d+[ \\t]*[.、)）](?!\\d)|" +
            "$LIST_START[ \\t]*[.、](?!\\d)|$LIST_START[ \\t]+(?=\\p{L})(?![A-Za-z%℃°])",
    )
    private val DATE = Regex(
        "(?<!\\d)(?:\\d{4}\\s*[-/]\\s*\\d{1,2}(?:\\s*[-/]\\s*\\d{1,2})?|\\d{4}\\.\\d{1,2}\\.\\d{1,2}|\\d{1,2}\\s*/\\s*\\d{1,2}|\\d{1,2}\\s*:\\s*\\d{2}(?:\\s*:\\s*\\d{2})?)(?!\\d)",
    )
    private val UNIT = Regex(
        "^\\s*(?:%|‰|℃|°|(?:(?i:usd|eur|gbp|inr|rs|dollars?|euros?|rupees?|pounds?|yen|degrees?|kilomet(?:er|re)s?|met(?:er|re)s?|kilograms?|grams?|lbs?|tons?|hours?|hrs?|minutes?|mins?|seconds?|secs?|years?|" +
            "inch(?:es)?|stars?)|km|cm|mm|kg|mAh|GB|MB|KB|TB|Hz|ms|[kKwWmgGM])(?![A-Za-z]))",
    )
    private val MONEY_SIGN = Regex("[¥$€£₹]\\s*$")

    fun dates(line: String): List<String> = DATE.findAll(line).map { it.value.trim() }.toList()

    /** Dates, names with digits in them, and numbers of one line. What the owner said themselves is no claim. */
    fun values(line: String, goal: Goal): List<Grounding.Claim> {
        val dates = dates(line).filter { d -> Figure.parts(d).any { it !in goal.digits } }
        var rest = withoutPositions(line)
        val figures = Figure.all(rest)
        val names = figures.filterNot { it.standsAloneIn(rest) }.map { f ->
            var from = f.range.first
            var to = f.range.last + 1
            while (from > 0 && PlainText.isAscii(rest[from - 1])) from--
            while (to < rest.length && PlainText.isAscii(rest[to])) to++
            from until to
        }.distinct()
        val said = names.map(rest::substring).filter { PlainText.squeezed(it) !in goal.squeezed }
        for (r in names) rest = rest.replaceRange(r, " ".repeat(r.last - r.first + 1))
        return dates.map { Grounding.Claim(Grounding.Kind.Date, it) } + said.map { Grounding.Claim(Grounding.Kind.Token, it) } +
            Figure.all(rest).filter { means(it, rest) && !goal.says(it) }.map { Grounding.Claim(Grounding.Kind.Number, it.text) }
    }

    /** A bare "3" could count anything. With a unit, a fraction or three digits a number means something. */
    private fun means(f: Figure, line: String): Boolean = f.magnitude.isNotEmpty() || '.' in f.digits || f.digits.takeWhile(Char::isDigit).length >= 3 ||
        UNIT.containsMatchIn(line.substring(f.range.last + 1).take(12)) || MONEY_SIGN.containsMatchIn(line.substring(0, f.range.first))

    fun withoutPositions(line: String): String = POSITION.replace(DATE.replace(line, " "), " ")
    fun withoutPositionsOnly(line: String): String = POSITION.replace(line, " ")

    class Goal(val text: String) {
        val squeezed = PlainText.squeezed(text)
        private val figures = Figure.all(text)
        val digits: Set<String> = figures.mapTo(HashSet()) { it.digits }
        private val values: List<BigDecimal> = figures.mapNotNull { it.value }
        fun says(f: Figure): Boolean = f.value != null && values.any { it.compareTo(f.value) == 0 }
    }
}
