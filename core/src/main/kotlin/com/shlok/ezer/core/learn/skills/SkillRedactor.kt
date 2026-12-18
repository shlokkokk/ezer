package com.shlok.ezer.core.learn.skills

import com.shlok.ezer.core.learn.memory.NumberText
import com.shlok.ezer.core.miniapp.PageValues

object SkillRedactor {
    const val PLACEHOLDER = "<param>"

    private val QUOTED = listOf("“", "”", "«", "»", "\"", "\"", "‘", "’")
        .chunked(2).map { (open, close) -> Regex(Regex.escape(open) + "([^" + Regex.escape(close) + "\\n]+)" + Regex.escape(close)) }
    private val AMOUNT = Regex("[¥$€£₹]\\s*\\d+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?\\s*(?:dollars?|bucks|usd|eur|gbp|inr|rupees?)", RegexOption.IGNORE_CASE)
    private val DIGITS = Regex("\\d{2,}")
    private val ONLY_DIGITS = Regex("\\d+")
    private val PIECE_SPLIT = Regex("\\s*(?:[,:;!?·\\n]|\\.(?=\\s|$))+\\s*")
    
    private val KEEP_LINES = Regex("^(?:name|apps|packages|domains|learned_from|source):")

    
    fun norm(s: String): String = PageValues.plain(NumberText.collapse(s))

    fun literals(goal: String, criteria: List<String>): Set<String> {
        val out = LinkedHashSet<String>()
        fun quoted(t: String) = QUOTED.forEach { re -> re.findAll(t).forEach { out += it.groupValues[1].trim() } }
        val g = norm(goal)
        quoted(g)
        out += numbers(g)
        criteria.map(::norm).forEach(::quoted)
        return keep(out)
    }

    
    fun textLiterals(texts: List<String>): Set<String> =
        keep(texts.map(::norm).flatMap { t -> listOf(t.trim()) + numbers(t) + t.split(PIECE_SPLIT) })

    
    fun redact(md: String, literals: Set<String>): String {
        var out = NumberText.collapse(md)
        for (lit in keep(literals.map(::norm)).sortedByDescending { it.length }) {
            val re = if (ONLY_DIGITS.matches(lit)) Regex("(?<!\\d)" + lit + "(?!\\d)") else Regex((if (lit.first().isWordChar()) "(?<![A-Za-z0-9])" else "") + Regex.escape(lit) + (if (lit.last().isWordChar()) "(?![A-Za-z0-9])" else ""))
            out = PageValues.replace(out, re, ours = true) { PLACEHOLDER }
        }
        return out
    }

    
    fun scrubNumbers(md: String, keepDigits: Set<String>): String {
        val lines = NumberText.collapse(md).lines()
        val words = lines.map(PageValues::plain)
        val frontEnd = if (words.firstOrNull()?.trimEnd() == "---") (1 until words.size).firstOrNull { words[it].trimEnd() == "---" } ?: -1 else -1
        return lines.mapIndexed { i, line ->
            if (i in 1 until frontEnd && KEEP_LINES.containsMatchIn(words[i])) line
            else PageValues.replace(PageValues.replace(line, AMOUNT, ours = true) { m -> if (m.value.filter(Char::isDigit) in keepDigits) m.value else PLACEHOLDER }, DIGITS, ours = true) { m ->
                if (m.value in keepDigits) m.value else PLACEHOLDER
            }
        }.joinToString("\n")
    }

    private fun Char.isWordChar() = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'

    private fun numbers(t: String) = AMOUNT.findAll(t).map { it.value.trim() } + DIGITS.findAll(t).map { it.value }

    private fun keep(values: Iterable<String>) =
        values.map { it.trim() }.filter { it.isNotEmpty() && (it.length >= 2 || ONLY_DIGITS.matches(it)) }.toSet()
}
