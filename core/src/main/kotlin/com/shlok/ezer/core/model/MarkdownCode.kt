package com.shlok.ezer.core.model

/** Finds the code blocks and inline code of a Markdown text, from front to back. */
internal class MarkdownCode(private val text: String) {
    private var fence: IntRange? = fenceFrom(0)

    /** The next code at or after [from]. A block that is not closed reaches to the end. */
    fun next(from: Int): IntRange? {
        if (fence.let { it != null && it.first < from }) fence = fenceFrom(from)
        val block = fence
        val inline = inlineFrom(from, block?.first ?: text.length)
        return inline ?: block
    }

    fun fenced(span: IntRange): Boolean = span == fence

    /** Whether the line of [at] is a code block made by indenting it. */
    fun indented(at: Int): Boolean {
        val line = text.lastIndexOf('\n', at - 1) + 1
        val lead = text.substring(line, at)
        if (lead.isNotBlank() || !deep(lead)) return false
        val above = if (line == 0) "" else text.substring(0, line - 1).substringAfterLast('\n')
        return above.isBlank() || deep(above)
    }

    private fun deep(line: String) = line.startsWith("    ") || line.startsWith("\t")

    private fun fenceFrom(from: Int): IntRange? {
        val open = FENCE.find(text, from) ?: return null
        val marks = open.groupValues[1]
        val close = Regex("^[ \\t>]*" + marks + marks[0] + "*[ \\t\\r]*$", RegexOption.MULTILINE).find(text, open.range.last + 1)
        return open.range.first..(close?.range?.last ?: text.lastIndex)
    }

    /** Backticks close with a run of the same length in the same paragraph. */
    private fun inlineFrom(from: Int, end: Int): IntRange? {
        var open = TICKS.find(text, from)
        while (open != null && open.range.first < end) {
            val stop = BLANK_LINE.find(text, open.range.last + 1)?.range?.first?.coerceAtMost(end) ?: end
            var close = open.next()
            while (close != null && close.range.first < stop) {
                if (close.value.length == open.value.length) return open.range.first..close.range.last
                close = close.next()
            }
            open = open.next()
        }
        return null
    }

    companion object {
        private val FENCE = Regex("^[ \\t>]*(?:(?:[-*+]|\\d{1,9}[.)])[ \\t]+)*(`{3,}(?=[^`\\n]*$)|~{3,})[^\\n]*", RegexOption.MULTILINE)
        private val TICKS = Regex("`+")
        private val BLANK_LINE = Regex("\\n[ \\t\\r]*\\n")

        fun without(text: String): String {
            val code = MarkdownCode(text)
            val out = StringBuilder()
            var at = 0
            while (true) {
                val span = code.next(at) ?: break
                out.append(text, at, span.first).append(' ')
                at = span.last + 1
            }
            return out.append(text, at, text.length).toString()
        }
    }
}
