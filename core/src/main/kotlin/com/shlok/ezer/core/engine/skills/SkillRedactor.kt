package com.shlok.ezer.core.engine.skills

import com.shlok.ezer.core.engine.memory.NumberText
import com.shlok.ezer.core.engine.miniapp.PageValues

/** Takes names, amounts and numbers of one task out of what is learned from it. */
object SkillRedactor {
    const val PLACEHOLDER = "<param>"

    private val QUOTES = listOf('“' to '”', '«' to '»', '"' to '"', '‘' to '’').map { (open, close) -> Regex("$open([^$close\\n]+)$close") }
    private val AMOUNT = Regex("[¥$€£₹]\\s*\\d+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?\\s*(?:dollars?|bucks|usd|eur|gbp|inr|rupees?)", RegexOption.IGNORE_CASE)
    private val DIGITS = Regex("\\d{2,}")
    private val PIECE_END = Regex("\\s*(?:[,:;!?·\\n]|\\.(?=\\s|$))+\\s*")
    private val KEPT_LINE = Regex("^(?:name|apps|packages|domains|learned_from|source):")

    fun norm(text: String): String = PageValues.plain(NumberText.collapse(text))

    /** What is quoted, and the numbers and amounts of the goal. */
    fun literals(goal: String, criteria: List<String>): Set<String> =
        worthHiding((listOf(goal) + criteria).map(::norm).flatMap(::quoted) + numbers(norm(goal)))

    /** What the user's own texts say: whole, in pieces, and their numbers. */
    fun textLiterals(texts: List<String>): Set<String> = worthHiding(texts.map(::norm).flatMap { listOf(it) + numbers(it) + it.split(PIECE_END) })

    /** Only whole words and whole numbers: "to" is not taken out of "photo". */
    fun redact(md: String, literals: Set<String>): String =
        worthHiding(literals.map(::norm)).sortedByDescending { it.length }.fold(NumberText.collapse(md)) { text, literal ->
            val (before, after) = when {
                literal.all { it in '0'..'9' } -> "(?<!\\d)" to "(?!\\d)"
                else -> (if (wordPart(literal.first())) "(?<![A-Za-z0-9])" else "") to (if (wordPart(literal.last())) "(?![A-Za-z0-9])" else "")
            }
            PageValues.replace(text, Regex(before + Regex.escape(literal) + after), ours = true) { PLACEHOLDER }
        }

    /** Every number of two or more digits, but not in the header lines that name apps and sites. */
    fun scrubNumbers(md: String, keepDigits: Set<String>): String {
        val lines = NumberText.collapse(md).lines()
        val plain = lines.map(PageValues::plain)
        val headerEnd = if (plain.first().trimEnd() == "---") plain.drop(1).indexOfFirst { it.trimEnd() == "---" } + 1 else 0
        return lines.withIndex().joinToString("\n") { (i, line) ->
            if (i in 1 until headerEnd && KEPT_LINE.containsMatchIn(plain[i])) line
            else listOf(AMOUNT, DIGITS).fold(line) { text, number ->
                PageValues.replace(text, number, ours = true) { if (it.value.filter(Char::isDigit) in keepDigits) it.value else PLACEHOLDER }
            }
        }
    }

    private fun quoted(text: String) = QUOTES.flatMap { quote -> quote.findAll(text).map { it.groupValues[1] } }

    private fun numbers(text: String) = (AMOUNT.findAll(text) + DIGITS.findAll(text)).map { it.value }.toList()

    private fun wordPart(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'

    private fun worthHiding(values: List<String>): Set<String> =
        values.map { it.trim() }.filter { it.length >= 2 || it.singleOrNull()?.isDigit() == true }.toSet()
}
