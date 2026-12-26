package com.shlok.ezer.core.engine.safety.guard

/**
 * Checks whether JavaScript source uses the `import` keyword outside strings,
 * comments, and regex literals. Handles unicode escapes (e.g. `\u0069mport`)
 * and explores both regex and division interpretations when `/` is ambiguous.
 */
object JsSource {
    private enum class Slash { Regex, Divide, Both }

    private data class State(val pos: Int, val slash: Slash, val stack: List<Char> = emptyList())

    private val BEFORE_EXPRESSION = setOf('(', '[', '{', ',', ';', ':', '?', '=', '!', '&', '|', '^', '~', '+', '-', '*', '%', '<', '>')
    private val EITHER = setOf(')', ']')

    fun usesImport(code: String): Boolean {
        if (code.isEmpty()) return false
        val visited = HashSet<State>()
        val queue = ArrayDeque<State>()
        queue.add(State(0, Slash.Regex))
        while (queue.isNotEmpty()) {
            val start = queue.removeFirst()
            if (!visited.add(start)) continue
            val lexer = Lexer(code, start) { branch ->
                if (branch !in visited) queue.addLast(branch)
            }
            if (lexer.run()) return true
        }
        return false
    }

    private class Lexer(
        private val s: String,
        start: State,
        private val fork: (State) -> Unit,
    ) {
        private var i = start.pos
        private var slash = start.slash
        private val stack = start.stack.toMutableList()

        fun run(): Boolean {
            val n = s.length
            while (i < n) {
                val c = s[i]
                when {
                    c.isWhitespace() -> i++
                    c == '/' && i + 1 < n && s[i + 1] == '/' -> skipLineComment()
                    c == '/' && i + 1 < n && s[i + 1] == '*' -> skipBlockComment()
                    c == '\'' || c == '"' -> { skipString(c); slash = Slash.Divide }
                    c == '`' -> { skipTemplate(); slash = Slash.Divide }
                    c == '/' -> {
                        when (slash) {
                            Slash.Regex -> { skipRegex(); slash = Slash.Divide }
                            Slash.Divide -> { i++; slash = Slash.Regex }
                            Slash.Both -> {
                                fork(State(i, Slash.Regex, stack.toList()))
                                i++
                                slash = Slash.Regex
                            }
                        }
                    }
                    c == '}' -> {
                        i++
                        if (stack.isNotEmpty() && stack.last() == '`') {
                            stack.removeAt(stack.lastIndex)
                            skipTemplateContinuation()
                            slash = Slash.Divide
                        } else {
                            if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
                            slash = Slash.Both
                        }
                    }
                    c == '{' || c == '(' || c == '[' -> {
                        stack.add(c)
                        i++
                        slash = Slash.Regex
                    }
                    c in EITHER -> {
                        if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
                        i++
                        slash = Slash.Both
                    }
                    c in BEFORE_EXPRESSION -> {
                        i++
                        slash = Slash.Regex
                    }
                    isIdentStart(c) -> {
                        val word = readIdent()
                        if (word == "import") return true
                        slash = if (word in KEYWORDS_BEFORE_EXPR) Slash.Regex else Slash.Divide
                    }
                    c.isDigit() -> {
                        while (i < n && (s[i].isLetterOrDigit() || s[i] == '.' || s[i] == '_')) i++
                        slash = Slash.Divide
                    }
                    else -> { i++; slash = Slash.Regex }
                }
            }
            return false
        }

        private fun skipLineComment() {
            i += 2
            while (i < s.length && s[i] != '\n' && s[i] != '\r') i++
        }

        private fun skipBlockComment() {
            i += 2
            while (i + 1 < s.length && !(s[i] == '*' && s[i + 1] == '/')) i++
            i = (i + 2).coerceAtMost(s.length)
        }

        private fun skipString(quote: Char) {
            i++
            while (i < s.length) {
                val c = s[i]
                if (c == '\\') { i += 2; continue }
                if (c == quote) { i++; return }
                i++
            }
        }

        private fun skipTemplate() {
            i++
            skipTemplateContinuation()
        }

        private fun skipTemplateContinuation() {
            while (i < s.length) {
                val c = s[i]
                if (c == '\\') { i += 2; continue }
                if (c == '`') { i++; return }
                if (c == '$' && i + 1 < s.length && s[i + 1] == '{') {
                    stack.add('`')
                    i += 2
                    slash = Slash.Regex
                    return
                }
                i++
            }
        }

        private fun skipRegex() {
            i++
            var inClass = false
            while (i < s.length) {
                val c = s[i]
                if (c == '\\') { i += 2; continue }
                if (c == '[') { inClass = true; i++; continue }
                if (c == ']') { inClass = false; i++; continue }
                if (c == '/' && !inClass) {
                    i++
                    while (i < s.length && s[i].isLetter()) i++
                    return
                }
                if (c == '\n' || c == '\r') return
                i++
            }
        }

        private fun isIdentStart(c: Char): Boolean =
            c.isLetter() || c == '_' || c == '$' || c == '\\'

        private fun readIdent(): String {
            val sb = StringBuilder()
            while (i < s.length) {
                val c = s[i]
                when {
                    c == '\\' && i + 5 < s.length && s[i + 1] == 'u' -> {
                        val hex = s.substring(i + 2, i + 6)
                        val code = hex.toIntOrNull(16)
                        if (code != null) {
                            sb.append(code.toChar())
                            i += 6
                            continue
                        }
                        break
                    }
                    c == '\\' && i + 2 < s.length && s[i + 1] == 'u' && s[i + 2] == '{' -> {
                        val close = s.indexOf('}', i + 3)
                        if (close > i + 3) {
                            val code = s.substring(i + 3, close).toIntOrNull(16)
                            if (code != null) {
                                sb.append(code.toChar())
                                i = close + 1
                                continue
                            }
                        }
                        break
                    }
                    c.isLetterOrDigit() || c == '_' || c == '$' -> {
                        sb.append(c)
                        i++
                    }
                    else -> break
                }
            }
            return sb.toString()
        }
    }

    private val KEYWORDS_BEFORE_EXPR = setOf(
        "return", "throw", "case", "delete", "void", "typeof", "yield", "await",
        "in", "instanceof", "new", "do", "else", "of",
    )
}
