package com.shlok.ezer.core.engine.run.record

/**
 * Hides the texts inside a JavaScript program and keeps the program readable. Knows comments and patterns such as `/["']/`, since a
 * single quote in one of them would turn code into text and text into code for the rest of the program.
 */
internal class ScriptStrings private constructor(private val code: String, private val mask: String) {
    private val out = StringBuilder(code.length)
    private var at = 0

    /** Up to the end, or up to the brace that closes a hole in a template. */
    private fun program(inHole: Boolean, depth: Int) {
        var open = 0
        while (at < code.length) {
            val c = code[at]
            when {
                c == '\'' || c == '"' -> quoted(c)
                c == '`' -> template(depth)
                code.startsWith("//", at) -> copyTo(code.indexOf('\n', at))
                code.startsWith("/*", at) -> copyTo(code.indexOf("*/", at + 2).let { if (it < 0) it else it + 2 })
                c == '/' && patternMayStart() -> pattern()
                inHole && c == '}' && open == 0 -> return
                else -> {
                    if (c == '{') open++ else if (c == '}') open--
                    out.append(c)
                    at++
                }
            }
        }
    }

    private fun copyTo(end: Int) {
        val stop = if (end < 0) code.length else end
        out.append(code, at, stop)
        at = stop
    }

    /** A line that ends inside the quotes is broken code. The rest of it is hidden all the same. */
    private fun quoted(quote: Char) {
        val start = ++at
        while (at < code.length && code[at] != quote && code[at] != '\n') at += if (code[at] == '\\') 2 else 1
        at = at.coerceAtMost(code.length)
        out.append(quote)
        if (at > start) out.append(mask)
        if (at < code.length && code[at] == quote) at++
        out.append(quote)
    }

    private fun template(depth: Int) {
        out.append('`')
        var text = false
        at++
        while (at < code.length && code[at] != '`') {
            when {
                code[at] == '\\' -> { text = true; at += 2 }
                code.startsWith("\${", at) && depth < DEEPEST -> {
                    if (text) out.append(mask)
                    text = false
                    out.append("\${")
                    at += 2
                    program(inHole = true, depth = depth + 1)
                    out.append('}')
                    if (at < code.length) at++
                }
                else -> { text = true; at++ }
            }
        }
        if (text) out.append(mask)
        at = (at + 1).coerceAtMost(code.length)
        out.append('`')
    }

    /** After a value a slash divides. Everywhere else it starts a pattern. */
    private fun patternMayStart(): Boolean {
        val before = out.trimEnd()
        val last = before.lastOrNull() ?: return true
        if (last in ")]}'\"`") return false
        if (!last.isLetterOrDigit() && last != '_' && last != '$') return true
        return before.takeLastWhile { it.isLetterOrDigit() || it == '_' || it == '$' }.toString() in WORDS_BEFORE_PATTERN
    }

    private fun pattern() {
        val start = at++
        var inClass = false
        while (at < code.length && code[at] != '\n' && (inClass || code[at] != '/')) {
            when (code[at]) {
                '\\' -> at++
                '[' -> inClass = true
                ']' -> inClass = false
            }
            at++
        }
        at = at.coerceAtMost(code.length)
        if (at < code.length && code[at] == '/') at++ else at = start + 1
        out.append(code, start, at)
    }

    companion object {
        private const val DEEPEST = 20
        private val WORDS_BEFORE_PATTERN = setOf("return", "typeof", "case", "in", "of", "delete", "void", "throw", "new", "do", "else", "await", "yield")

        fun hide(code: String, mask: String): String = ScriptStrings(code, mask).run {
            program(inHole = false, depth = 0)
            out.toString()
        }
    }
}
