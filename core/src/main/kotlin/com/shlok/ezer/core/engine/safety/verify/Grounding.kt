package com.shlok.ezer.core.engine.safety.verify

import java.math.BigDecimal
import java.time.LocalDate
import java.time.Month
import java.time.format.DateTimeFormatter

/**
 * Verifies quotes, numbers, dates, and mixed tokens in an answer against read observations
 * without invoking a model (section 4.8).
 *
 * Uses linear-time scanning for numbers and quotes to avoid StackOverflowError on long inputs (S21).
 */
object Grounding {
    const val APP_HEADER: String = "Current app:"

    enum class Kind { Quote, Number, Date, Token }

    data class Claim(val kind: Kind, val text: String) {
        val visualOnly: Boolean get() = kind == Kind.Quote && text.none(Char::isDigit)
    }

    data class Result(
        val found: Boolean?,
        val claims: List<Claim>,
        val unmatched: List<Claim>,
        val anchored: Boolean = false,
        val located: Boolean = false,
        val items: Int = 0,
    )

    private data class Num(val value: BigDecimal, val magnitude: String = "") {
        fun matches(other: Num): Boolean {
            if (magnitude == other.magnitude) return value.compareTo(other.value) == 0
            val a = scaled()
            val b = other.scaled()
            return a.compareTo(b) == 0
        }

        private fun scaled(): BigDecimal {
            val factor = MAGNITUDE[magnitude.lowercase()] ?: BigDecimal.ONE
            return value.multiply(factor)
        }
    }

    private val REF_RE = Regex("\\s*\\[(?:obs|ref|src|source)?\\s*#?\\d+(?:\\s*,\\s*#?\\d+)*]", RegexOption.IGNORE_CASE)
    private val DATE_ISO = Regex("\\b(\\d{4})[-/](\\d{1,2})[-/](\\d{1,2})\\b")
    private val DATE_MDY = Regex("\\b(\\d{1,2})[/.-](\\d{1,2})(?:[/.-](\\d{2,4}))?\\b")
    private val MONTH_DATE = Regex("\\b(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\\s+(\\d{1,2})(?:st|nd|rd|th)?(?:,?\\s+(\\d{4}))?\\b", RegexOption.IGNORE_CASE)
    private val TOKEN_RE = Regex("\\b(?=[A-Za-z0-9_-]*\\d)(?=[A-Za-z0-9_-]*[A-Za-z])[A-Za-z0-9][A-Za-z0-9_-]{4,}\\b")
    private val WS = Regex("\\s+")
    private val MAGNITUDE = mapOf(
        "k" to BigDecimal("1000"),
        "thousand" to BigDecimal("1000"),
        "m" to BigDecimal("1000000"),
        "million" to BigDecimal("1000000"),
        "b" to BigDecimal("1000000000"),
        "billion" to BigDecimal("1000000000"),
        "lakh" to BigDecimal("100000"),
        "lakhs" to BigDecimal("100000"),
        "crore" to BigDecimal("10000000"),
        "crores" to BigDecimal("10000000"),
    )
    private val MONTHS = mapOf(
        "jan" to Month.JANUARY, "feb" to Month.FEBRUARY, "mar" to Month.MARCH, "apr" to Month.APRIL,
        "may" to Month.MAY, "jun" to Month.JUNE, "jul" to Month.JULY, "aug" to Month.AUGUST,
        "sep" to Month.SEPTEMBER, "oct" to Month.OCTOBER, "nov" to Month.NOVEMBER, "dec" to Month.DECEMBER,
    )

    fun stripRefs(text: String): String = REF_RE.replace(text, "").trim()

    fun plain(text: String): String = WS.replace(stripRefs(text).lowercase(), " ").trim()

    fun builtOnTruncated(answer: String, reads: List<String>): Boolean {
        val truncatedLines = reads.flatMap { it.lineSequence() }.filter { "..." in it || "…" in it }
        if (truncatedLines.isEmpty()) return false
        val claims = extractClaims(answer, goal = "", today = null)
        if (claims.isEmpty()) return false
        val fullReads = reads.flatMap { it.lineSequence() }.filter { "..." !in it && "…" !in it }.joinToString("\n")
        val truncText = truncatedLines.joinToString("\n")
        return claims.any { c ->
            !claimInText(c, fullReads, null) && claimInText(c, truncText, null)
        }
    }

    fun hitLines(text: String, goal: String, answer: String, today: LocalDate? = null): Set<Int> {
        val claims = extractClaims(answer, goal, today)
        if (claims.isEmpty()) return emptySet()
        val hits = mutableSetOf<Int>()
        val lines = text.lines()
        for (i in lines.indices) {
            val line = lines[i]
            if (line.startsWith(APP_HEADER)) continue
            if (claims.any { claimInText(it, line, today) }) hits.add(i)
        }
        return hits
    }

    fun quoteInReads(quote: String, reads: List<String>): Boolean {
        val q = plain(quote)
        if (q.length < 2) return false
        val cleanedReads = reads.flatMap { r ->
            r.lineSequence().filterNot { it.startsWith(APP_HEADER) }
        }.joinToString("\n")
        return containsWholeOrPhrase(plain(cleanedReads), q)
    }

    fun found(goal: String, answer: String, reads: List<String>): Boolean? =
        check(goal, answer, reads, today = null).found

    fun check(goal: String, answer: String, reads: List<String>, today: LocalDate? = null): Result {
        val claims = extractClaims(answer, goal, today)
        if (claims.isEmpty()) {
            return Result(found = null, claims = emptyList(), unmatched = emptyList())
        }
        val filteredReads = reads.map { r ->
            r.lineSequence().filterNot { it.startsWith(APP_HEADER) }.joinToString("\n")
        }
        val combined = filteredReads.joinToString("\n")
        val unmatched = claims.filterNot { claimInText(it, combined, today) }
        val allFound = unmatched.isEmpty()
        return Result(
            found = allFound,
            claims = claims,
            unmatched = unmatched,
            anchored = allFound,
            located = filteredReads.isNotEmpty(),
            items = claims.size,
        )
    }

    private fun extractClaims(answer: String, goal: String, today: LocalDate?): List<Claim> {
        val out = mutableListOf<Claim>()
        val goalNums = extractNumbers(goal)
        val seen = mutableSetOf<String>()

        // 1. Quoted phrases (linear-time scan to avoid catastrophic backtracking on many marks, S21).
        for (q in extractQuotes(answer)) {
            if (q.length >= 2 && seen.add("Q:$q")) out.add(Claim(Kind.Quote, q))
        }
        // 2. Dates
        for (m in DATE_ISO.findAll(answer)) {
            if (seen.add("D:${m.value}")) out.add(Claim(Kind.Date, m.value))
        }
        for (m in MONTH_DATE.findAll(answer)) {
            if (seen.add("D:${m.value}")) out.add(Claim(Kind.Date, m.value))
        }
        // 3. Mixed tokens (order numbers, IDs, etc.)
        for (m in TOKEN_RE.findAll(answer)) {
            val tok = m.value
            if (seen.add("T:$tok")) out.add(Claim(Kind.Token, tok))
        }
        // 4. Significant numbers (decimal, 3+ digits, or with magnitude).
        for ((raw, num) in extractNumberTokens(answer)) {
            if (goalNums.any { it.matches(num) }) continue
            val significant = '.' in raw || raw.count(Char::isDigit) >= 3 || num.magnitude.isNotEmpty()
            if (significant && seen.add("N:$raw")) {
                out.add(Claim(Kind.Number, raw))
            }
        }
        // Relative dates resolved when clock is provided.
        if (today != null) {
            val lower = answer.lowercase()
            if (Regex("\\btoday\\b").containsMatchIn(lower) && seen.add("D:today")) {
                out.add(Claim(Kind.Date, today.format(DateTimeFormatter.ISO_LOCAL_DATE)))
            }
        }
        return out
    }

    private fun claimInText(claim: Claim, text: String, today: LocalDate?): Boolean {
        if (text.isBlank()) return false
        return when (claim.kind) {
            Kind.Quote -> containsWholeOrPhrase(plain(text), plain(claim.text))
            Kind.Token -> text.contains(claim.text, ignoreCase = true)
            Kind.Number -> {
                val target = parseSingleNumber(claim.text) ?: return text.contains(claim.text)
                val readNums = extractNumbers(text)
                readNums.any { it.matches(target) }
            }
            Kind.Date -> {
                val normTarget = normalizeDate(claim.text)
                if (text.contains(claim.text, ignoreCase = true)) return true
                if (normTarget == null) return false
                extractDates(text).any { it == normTarget }
            }
        }
    }

    private fun containsWholeOrPhrase(haystack: String, needle: String): Boolean {
        if (needle.isEmpty()) return false
        var from = 0
        while (true) {
            val idx = haystack.indexOf(needle, from)
            if (idx < 0) return false
            val beforeOk = idx == 0 || !haystack[idx - 1].isLetterOrDigit()
            val end = idx + needle.length
            val afterOk = end >= haystack.length || !haystack[end].isLetterOrDigit()
            if (beforeOk && afterOk) return true
            from = idx + 1
        }
    }

    /** Linear-time quote extractor (handles straight and curly quotes safely). */
    private fun extractQuotes(text: String): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        val n = text.length
        while (i < n && out.size < 32) {
            val c = text[i]
            if (c == '"' || c == '“') {
                val closeChar = if (c == '“') '”' else '"'
                val close = text.indexOf(closeChar, i + 1)
                if (close > i + 1 && close - i <= 200) {
                    val inner = text.substring(i + 1, close).trim()
                    if (inner.isNotEmpty()) out.add(inner)
                    i = close + 1
                    continue
                }
            }
            i++
        }
        return out
    }

    /** Linear-time number token scanner (immune to StackOverflowError on "1,1,1,..." inputs, S21). */
    private fun extractNumberTokens(text: String): List<Pair<String, Num>> {
        val out = mutableListOf<Pair<String, Num>>()
        val n = text.length
        var i = 0
        while (i < n) {
            if (!text[i].isDigit()) { i++; continue }
            val start = i
            var hasDot = false
            while (i < n) {
                val c = text[i]
                when {
                    c.isDigit() -> i++
                    c == ',' && i + 1 < n && text[i + 1].isDigit() -> {
                        // Only treat comma as grouping if followed by 3 digits (or 2 in lakh style).
                        var j = i + 1
                        while (j < n && text[j].isDigit() && j - i <= 4) j++
                        val seg = j - (i + 1)
                        if (seg == 2 || seg == 3) i++ else break
                    }
                    c == '.' && !hasDot && i + 1 < n && text[i + 1].isDigit() -> {
                        hasDot = true
                        i++
                    }
                    else -> break
                }
            }
            val rawNum = text.substring(start, i)
            val cleanNum = rawNum.replace(",", "")
            val bd = runCatching { BigDecimal(cleanNum) }.getOrNull()
            if (bd != null) {
                var mag = ""
                var k = i
                while (k < n && text[k] == ' ') k++
                val wordEnd = (k until n).firstOrNull { !text[it].isLetter() } ?: n
                if (wordEnd > k) {
                    val word = text.substring(k, wordEnd).lowercase()
                    if (word in MAGNITUDE) mag = word
                }
                val display = if (mag.isNotEmpty()) "$rawNum $mag" else rawNum
                out.add(display to Num(bd, mag))
            }
        }
        return out
    }

    private fun extractNumbers(text: String): List<Num> = extractNumberTokens(text).map { it.second }

    private fun parseSingleNumber(raw: String): Num? = extractNumberTokens(raw).firstOrNull()?.second

    private fun extractDates(text: String): Set<Pair<Int, Int>> {
        val out = mutableSetOf<Pair<Int, Int>>()
        for (m in DATE_ISO.findAll(text)) {
            val mo = m.groupValues[2].toIntOrNull()
            val d = m.groupValues[3].toIntOrNull()
            if (mo != null && d != null && mo in 1..12 && d in 1..31) out.add(mo to d)
        }
        for (m in MONTH_DATE.findAll(text)) {
            val mo = MONTHS[m.groupValues[1].take(3).lowercase()]?.value
            val d = m.groupValues[2].toIntOrNull()
            if (mo != null && d != null && d in 1..31) out.add(mo to d)
        }
        for (m in DATE_MDY.findAll(text)) {
            val a = m.groupValues[1].toIntOrNull() ?: continue
            val b = m.groupValues[2].toIntOrNull() ?: continue
            if (a in 1..12 && b in 1..31) out.add(a to b)
        }
        return out
    }

    private fun normalizeDate(raw: String): Pair<Int, Int>? = extractDates(raw).firstOrNull()
}
