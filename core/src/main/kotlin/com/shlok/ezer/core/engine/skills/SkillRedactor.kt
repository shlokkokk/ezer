package com.shlok.ezer.core.engine.skills

import com.shlok.ezer.core.miniapp.PageValues
import java.text.Normalizer

object SkillRedactor {
    const val PLACEHOLDER = "<param>"

    private val SEPARATED = Regex("\\d(?:[\\s\\-.,]*\\d)+")
    private const val MIN_SEPARATED = 3

    private val QUOTED_PATTERNS = listOf(
        Regex("\u201C([^\u201D\n]+)\u201D"),
        Regex("\u00AB([^\u00BB\n]+)\u00BB"),
        Regex("\"([^\"\n]+)\""),
        Regex("\u2018([^\u2019\n]+)\u2019"),
    )

    private val AMOUNT = Regex(
        "[¥$€£₹]\\s*\\d+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?\\s*(?:dollars?|bucks|usd|eur|gbp|inr|rupees?)",
        RegexOption.IGNORE_CASE,
    )
    private val DIGITS = Regex("\\d{2,}")
    private val ONLY_DIGITS = Regex("\\d+")
    private val PIECE_SPLIT = Regex("\\s*(?:[,:;!?·\\n]|\\.(?=\\s|$))+\\s*")
    private val KEEP_LINES = Regex("^(?:name|apps|packages|domains|learned_from|source):")

    fun norm(text: String): String = PageValues.plain(collapseNumbers(text))

    fun literals(goal: String, criteria: List<String>): Set<String> {
        val out = LinkedHashSet<String>()
        for (raw in listOf(goal) + criteria) {
            val s = norm(raw)
            for (q in QUOTED_PATTERNS) {
                for (m in q.findAll(s)) {
                    val inner = m.groupValues[1].trim()
                    if (inner.length >= 2) out.add(inner)
                }
            }
            for (m in AMOUNT.findAll(s)) {
                val v = m.value.trim()
                if (v.isNotEmpty()) out.add(v)
            }
            for (m in DIGITS.findAll(s)) {
                out.add(m.value)
            }
        }
        return out
    }

    fun textLiterals(texts: List<String>): Set<String> {
        val out = LinkedHashSet<String>()
        for (raw in texts) {
            val s = norm(raw).trim()
            if (s.isEmpty()) continue
            if (s.length >= 2) out.add(s)
            for (m in DIGITS.findAll(s)) out.add(m.value)
            for (piece in s.split(PIECE_SPLIT)) {
                val t = piece.trim()
                if (t.length >= 2) out.add(t)
            }
        }
        return out
    }

    fun redact(md: String, literals: Set<String>): String {
        if (literals.isEmpty()) return md
        val ordered = literals
            .map { norm(it).trim() }
            .filter { it.isNotEmpty() && it != PLACEHOLDER }
            .distinct()
            .sortedByDescending { it.length }
        var out = md
        for (lit in ordered) {
            out = out.replace(lit, PLACEHOLDER)
        }
        return out
    }

    fun scrubNumbers(md: String, keepDigits: Set<String>): String {
        val lines = md.split('\n')
        var inFrontMatter = lines.firstOrNull()?.trimEnd() == "---"
        var frontMatterClosed = false
        val out = ArrayList<String>(lines.size)
        for ((idx, line) in lines.withIndex()) {
            if (inFrontMatter && !frontMatterClosed) {
                if (idx > 0 && line.trimEnd() == "---") {
                    frontMatterClosed = true
                    out.add(line)
                    continue
                }
                if (idx > 0 && KEEP_LINES.containsMatchIn(line.trimStart())) {
                    out.add(line)
                    continue
                }
            }
            val afterAmounts = AMOUNT.replace(line) { m ->
                val digits = m.value.filter(Char::isDigit)
                if (digits in keepDigits) m.value else PLACEHOLDER
            }
            val afterDigits = DIGITS.replace(afterAmounts) { m ->
                if (m.value in keepDigits) m.value else PLACEHOLDER
            }
            out.add(afterDigits)
        }
        return out.joinToString("\n")
    }

    internal fun collapseNumbers(s: String): String {
        val nfkc = Normalizer.normalize(s, Normalizer.Form.NFKC)
        val ascii = buildString(nfkc.length) {
            for (ch in nfkc) {
                if (Character.isDigit(ch) && ch !in '0'..'9') {
                    val d = Character.getNumericValue(ch)
                    if (d in 0..9) append(('0'.code + d).toChar()) else append(ch)
                } else {
                    append(ch)
                }
            }
        }
        return PageValues.replace(ascii, SEPARATED) { m ->
            val digits = m.value.filter { it in '0'..'9' }
            if (digits.length >= MIN_SEPARATED) digits else m.value
        }
    }

    internal fun digitRuns(text: String): Set<String> =
        ONLY_DIGITS.findAll(text).map { it.value }.toSet()
}
