package com.shlok.ezer.core.engine.safety.verify

import java.time.LocalDate

/** Looks up what an answer claims in the texts that were read. */
internal object Grounding {
    const val APP_HEADER = "Current app:"

    enum class Kind { Quote, Number, Date, Token }

    data class Claim(val kind: Kind, val text: String) {
        /** A name may stand in a picture. Digits have to be read. */
        val visualOnly: Boolean get() = kind == Kind.Quote && text.none(Char::isDigit)
    }

    /**
     * [found] is null when the answer gives nothing to look up. [located]: what it names as its basis is there. [anchored]: at least a
     * part of the answer is. [items]: how many separate findings of the answer were found.
     */
    class Result(val found: Boolean?, val claims: List<Claim>, val unmatched: List<Claim>, val anchored: Boolean, val located: Boolean, val items: Int)

    private const val CUT = "..."
    private const val SHORT_WORD = 3
    private val BASIS = Regex("(?i:evidence|basis|source(?:\\(s\\)|s)?)\\**\\s*[:：]")
    private val LIST_ITEM = Regex("^[ \\t]*(?:\\(?\\d{1,3}[.、)）:：]|（\\d{1,3}）|[①-⑳]|[-*•·])[ \\t]*")
    private val LABELLED = Regex("^[^:：]{1,12}[:：]\\s*(.+)$")
    private val BETWEEN_PHRASES = Regex("[^\\p{L} ]+")
    private const val PHRASE = 4

    fun stripRefs(s: String): String = PlainText.withoutReferences(s)
    fun plain(s: String): String = PlainText.withoutMarkup(s)

    fun found(goal: String, answer: String, screens: List<String>): Boolean? = check(goal, answer, screens).found

    /** One line of what was read. */
    private class Line(val text: String) {
        val squeezed = PlainText.squeezed(text)
        val figures by lazy { Figure.all(text).filter { it.standsAloneIn(text) } }
        val digits by lazy { Figure.partsAlone(text) }
        val names by lazy { NAME.findAll(text).mapTo(HashSet()) { it.value.lowercase() } }
        private val words by lazy { PlainText.words(text).joinToString(" ", " ", " ") }

        fun has(f: Figure) = figures.any(f::same)
        fun hasWords(s: List<String>) = s.joinToString(" ", " ", " ") in words
        fun wordsIn(other: String) = words in other
        fun hasRun(parts: List<String>) = parts.isNotEmpty() && digits.windowed(parts.size).any { it == parts }

        private companion object { val NAME = Regex("[A-Za-z0-9]+") }
    }

    private fun lines(screen: String): List<Line> = PlainText.of(screen).lines().filter(::counts).map(::Line)
    private fun counts(line: String) = line.isNotBlank() && !line.startsWith(APP_HEADER)

    /** Everything that was read, screen by screen. */
    private class Reads(screens: List<String>) {
        val screens: List<List<Line>> = screens.map(::lines)
        val lines: List<Line> = this.screens.flatten()

        fun has(claim: Claim, meant: Set<String>): Boolean = when (claim.kind) {
            Kind.Quote -> hasQuote(claim.text)
            Kind.Number -> Figure.all(claim.text).firstOrNull()?.let(::has) == true
            Kind.Date -> claim.text in meant || forms(claim.text).any { d -> lines.any { it.hasRun(d) } }
            Kind.Token -> claim.text.lowercase().let { name -> lines.any { name in it.names } }
        }

        fun has(f: Figure): Boolean = lines.any { it.has(f) }

        /** A quote with a gap has to have all its parts on one screen. */
        fun hasQuote(quote: String): Boolean {
            val parts = quote.split(CUT).filter { PlainText.letters(it).isNotEmpty() }.ifEmpty { return screens.isNotEmpty() }
            return screens.any { screen -> parts.all { hasText(it, screen) } }
        }

        fun hasText(text: String, where: List<Line> = lines): Boolean {
            val squeezed = PlainText.squeezed(text)
            if (squeezed.isEmpty()) return true
            val words = PlainText.words(text)
            // "On" must not be found inside "Connection".
            if (squeezed.length <= SHORT_WORD && squeezed.all(PlainText::isAsciiLetter)) return where.any { it.hasWords(words) }
            if (where.any { squeezed in it.squeezed }) return true
            // The words of a card can stand in several lines.
            return words.size > 1 && words.all { w -> where.any { w in it.squeezed } } &&
                Claims.withoutPositionsOnly(text.trim()).let { t -> Figure.all(t).filter { it.standsAloneIn(t) } }.all { f -> where.any { it.has(f) } }
        }
    }

    /** A date with a year is also found without it. */
    private fun forms(date: String): List<List<String>> = Figure.parts(date).let { p -> if (p.size == 3 && p[0].length == 4) listOf(p, p.drop(1)) else listOf(p) }

    fun check(goal: String, answer: String, screens: List<String>, today: LocalDate? = null): Result {
        val said = PlainText.of(answer)
        val asked = Claims.Goal(PlainText.of(goal))
        val reads = Reads(screens)
        val cut = BASIS.find(said)?.range
        val body = if (cut == null) said else said.substring(0, cut.first)
        val basis = if (cut == null) "" else said.substring(cut.last + 1)

        fun quotes(text: String) = PlainText.quotes(text).filter { PlainText.letters(it).length > 1 }
        // The owner's own words prove nothing. A label the screen shows as "On" does, also when they wrote "on".
        fun echoes(quote: String) = PlainText.letters(quote) in PlainText.letters(asked.text) || PlainText.squeezed(quote) in asked.squeezed && !reads.hasQuote(quote)
        val unquoted = PlainText.withoutQuotes(body)
        val bodyQuotes = quotes(body).filterNot { echoes(it) || isPattern(it, unquoted) }.map { Claim(Kind.Quote, it) }
        val bodyLines = body.lines()
        val values = bodyLines.map { Claims.values(it, asked) }
        val basisQuotes = quotes(basis)
        val claims = (bodyQuotes + values.flatten() + basisQuotes.map { Claim(Kind.Quote, it) }).distinct()

        val meant = if (today == null || claims.none { it.kind == Kind.Date }) emptySet() else meantDays(body, basis, asked.text, reads, today)
        fun wasRead(f: Figure) = !asked.says(f) && reads.has(f)
        val derived by lazy {
            val read = said.lines().flatMap { Figure.all(Claims.withoutPositions(it)) }.filter(::wasRead).mapNotNull { it.value }
            Derived.sums(body) { n -> Figure.all(n).firstOrNull()?.let(::wasRead) == true } + Derived.rounded(body, read)
        }
        val missing = claims.filterNot { reads.has(it, meant) || it.kind == Kind.Number && it.text in derived }
        val held = claims.toSet() - missing.toSet()

        val located = basisQuotes.isNotEmpty() && basisQuotes.all(reads::hasQuote) || namesALine(basis, reads)
        return Result(
            found = if (missing.isNotEmpty()) false else if (located || held.any { it.kind == Kind.Quote }) true else null,
            claims = claims, unmatched = missing, anchored = located || held.isNotEmpty(), located = located,
            items = items(bodyLines, values, (bodyQuotes + values.flatten()).toSet() intersect held, held, asked, reads),
        )
    }

    /** Dates that only say which day "tomorrow" is. */
    private fun meantDays(body: String, basis: String, goal: String, reads: Reads, today: LocalDate): Set<String> {
        val days = Derived.days(listOf(goal) + reads.lines.map { it.text }, today)
        if (days.isEmpty()) return emptySet()
        val stated = Claims.dates(PlainText.quotes(body).joinToString("\n") + "\n" + basis).toSet()
        return PlainText.withoutQuotes(body) { " ".repeat(it.length) }.lines().flatMap(Claims::dates).filterTo(HashSet()) { it !in stated && Derived.isOneOf(it, days) }
    }

    /** Whether the basis names something that was read, in either direction: "the first item in the list" does not. */
    private fun namesALine(basis: String, reads: Reads): Boolean {
        val squeezed = PlainText.squeezed(basis)
        val words = PlainText.words(basis).joinToString(" ", " ", " ")
        val phrases = PlainText.withoutQuotes(basis).split(BETWEEN_PHRASES).map(PlainText::squeezed).filter { it.length >= PHRASE }
        return reads.lines.any { l ->
            phrases.any { it in l.squeezed } || l.squeezed.length > 1 && l.squeezed in squeezed && (!l.squeezed.all(PlainText::isAscii) || l.wordsIn(words))
        }
    }

    /** Lines of the answer with something that was found, or single findings when there are more, and list items that stand on the screen as they are. */
    private fun items(body: List<String>, values: List<List<Claim>>, found: Set<Claim>, held: Set<Claim>, asked: Claims.Goal, reads: Reads): Int {
        val rows = HashSet<String>()
        val plain = HashSet<String>()
        body.forEachIndexed { i, line ->
            val key = PlainText.squeezed(line).ifEmpty { return@forEachIndexed }
            val claims = values[i] + PlainText.quotes(line).map { Claim(Kind.Quote, it) }
            if (claims.any(held::contains)) rows += key
            else if (claims.isEmpty() && LIST_ITEM.containsMatchIn(line)) {
                val item = LIST_ITEM.replace(line, "").trim().let { LABELLED.find(it)?.groupValues?.get(1) ?: it }
                val name = PlainText.squeezed(item)
                if (name.length > 1 && name !in asked.squeezed && reads.hasText(item)) plain += name
            }
        }
        return maxOf(rows.size, found.size) + plain.size
    }

    private val LETTER = Regex("(?<![A-Za-z])[A-Za-z](?![A-Za-z])")
    private val SPACES = Regex("\\s+")

    /** "Send N ₹ to X" describes what the rest of the answer fills in. */
    private fun isPattern(quote: String, rest: String): Boolean = LETTER.containsMatchIn(quote) && Regex(
        quote.trim().split(SPACES).joinToString("\\s*") { word -> word.split(LETTER).joinToString("\\d+(?:[.,]\\d+)*", transform = Regex::escape) },
    ).containsMatchIn(rest)

    fun quoteInReads(quote: String, screens: List<String>): Boolean {
        val lines = screens.flatMap(::lines)
        return PlainText.of(quote).lines().map(PlainText::squeezed).any { q -> q.length > 1 && lines.any { q in it.squeezed } }
    }

    /** The lines of [text] that hold a part of the answer. */
    fun hitLines(goal: String, answer: String, text: String, today: LocalDate? = null): Set<Int> {
        val result = check(goal, answer, listOf(text), today)
        val held = result.claims - result.unmatched.toSet()
        if (held.isEmpty()) return emptySet()
        val (quotes, values) = held.partition { it.kind == Kind.Quote }
        val pieces = quotes.flatMap { q -> PlainText.words(q.text).map(PlainText::squeezed) }.filter { it.length > 1 }
        return PlainText.of(text).lines().withIndex().filter { (_, l) -> counts(l) }.filter { (_, l) ->
            val line = Line(l)
            pieces.any { it in line.squeezed } || values.any { c ->
                when (c.kind) {
                    Kind.Number -> Figure.all(c.text).firstOrNull()?.let(line::has) == true
                    Kind.Date -> Figure.parts(c.text).let { p -> line.hasRun(p) || p.size == 3 && line.hasRun(p.drop(1)) }
                    else -> c.text.lowercase() in line.names
                }
            }
        }.mapTo(LinkedHashSet()) { it.index }
    }

    private val BEFORE_CUT = Regex("([^\\n.「」『』“”\"]{2,20})\\.\\.\\.")

    /** Whether the answer takes a text for whole that the screen had cut off: "Kotlin + Jetpack…". */
    fun builtOnTruncated(answer: String, screens: List<String>): Boolean {
        val said = PlainText.of(answer)
        val lines = screens.flatMap { PlainText.of(it).lines() }.filter(::counts).map { it.trim() to PlainText.squeezed(it) }
        fun onlyWhere(piece: String, atCut: (String, String) -> Boolean): Boolean {
            val p = PlainText.squeezed(piece)
            val hits = if (p.length < 2) emptyList() else lines.filter { p in it.second }
            return hits.isNotEmpty() && hits.all { atCut(it.first, p) }
        }
        fun endsCut(piece: String) = onlyWhere(piece) { line, p -> line.endsWith(CUT) && PlainText.squeezed(line).endsWith(p) }
        fun beginsCut(piece: String) = onlyWhere(piece) { line, p -> line.startsWith(CUT) && PlainText.squeezed(line).startsWith(p) }
        return PlainText.quotes(said).map(String::trim).any { q -> endsCut(q) || q.startsWith(CUT) && beginsCut(q) } || BEFORE_CUT.findAll(said).any { m ->
            val before = m.groupValues[1]
            // The longest end of it that stands on a screen.
            before.indices.map(before::substring).firstOrNull { t -> PlainText.squeezed(t).let { p -> p.length > 1 && lines.any { p in it.second } } }?.let(::endsCut) == true
        }
    }
}
