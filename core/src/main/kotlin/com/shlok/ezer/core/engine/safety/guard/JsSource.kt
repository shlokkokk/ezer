package com.shlok.ezer.core.engine.safety.guard

/**
 * Whether a script loads other code with `import`. The word may also stand in a text, a comment or a pattern, and whether a slash begins a
 * pattern or divides can depend on code far away. Where that is open, both readings are followed; one that finds the word is enough.
 */
object JsSource {
    /** What a slash means at this place. */
    private enum class Slash { Pattern, Divides, Open }

    /** [nested]: the open braces, true for one that belongs to a text in backticks. */
    private data class Place(val at: Int, val slash: Slash, val nested: List<Boolean>)

    private val BEFORE_VALUE = setOf("return", "typeof", "instanceof", "in", "new", "delete", "void", "throw", "case", "do", "else")

    /** Words that can also be names. */
    private val PERHAPS_NAMES = setOf("of", "yield", "await", "let", "async", "get", "set", "static")
    private const val LINE_ENDS = "\n\r\u2028\u2029"

    fun usesImport(code: String): Boolean {
        val open = ArrayDeque(listOf(Place(0, Slash.Pattern, emptyList())))
        val done = HashSet<Place>()
        while (open.isNotEmpty()) {
            val place = open.removeLast()
            if (done.add(place) && Reader(code, place, open).findsImport()) return true
        }
        return false
    }

    private class Reader(private val code: String, from: Place, private val open: ArrayDeque<Place>) {
        private var at = from.at
        private var slash = from.slash
        private var nested = from.nested

        private fun peek(ahead: Int = 0): Char? = code.getOrNull(at + ahead)
        private fun ends() = peek().let { it == null || it in LINE_ENDS }

        /** Ends early where the code cannot be read this way. */
        fun findsImport(): Boolean {
            while (at < code.length) {
                val c = code[at]
                val next = peek(1)
                val readable = when {
                    c.isWhitespace() -> move(1, slash)
                    c == '/' && next == '/' -> { while (!ends()) at++; true }
                    c == '/' && next == '*' -> { at = code.indexOf("*/", at + 2).let { if (it < 0) code.length else it + 2 }; true }
                    c == '/' -> when (slash) {
                        Slash.Divides -> move(1, Slash.Pattern)
                        Slash.Pattern -> pattern()
                        Slash.Open -> {
                            open += Place(at, Slash.Pattern, nested)
                            open += Place(at, Slash.Divides, nested)
                            false
                        }
                    }
                    c == '\'' || c == '"' -> text(c)
                    c == '`' -> move(1, slash) && template()
                    c == '{' -> { nested = nested + false; move(1, Slash.Pattern) }
                    c == '}' -> {
                        val inTemplate = nested.lastOrNull() == true
                        nested = nested.dropLast(1)
                        move(1, Slash.Open) && (!inTemplate || template())
                    }
                    c == ')' -> move(1, Slash.Open)
                    c == ']' -> move(1, Slash.Divides)
                    (c == '+' || c == '-') && next == c -> move(2, Slash.Open)
                    c.isDigit() || c == '.' && next?.isDigit() == true -> { while (peek()?.let { it.isLetterOrDigit() || it in "._" } == true) at++; move(0, Slash.Divides) }
                    startsName(c) -> {
                        val word = name()
                        if (word == "import") return true
                        move(0, if (word in BEFORE_VALUE) Slash.Pattern else if (word in PERHAPS_NAMES) Slash.Open else Slash.Divides)
                    }
                    else -> move(1, Slash.Pattern)
                }
                if (!readable) return false
            }
            return false
        }

        private fun move(by: Int, then: Slash): Boolean {
            at += by
            slash = then
            return true
        }

        private fun startsName(c: Char) = c.isLetter() || c in "$" + "_\\"
        private fun inName(c: Char) = startsName(c) || c.isDigit() || c == '\u200C' || c == '\u200D'

        /** Letters may be written by their number: "\u0069mport" is the word as well. */
        private fun name(): String = buildString {
            while (peek()?.let(::inName) == true) {
                if (peek() != '\\' || peek(1) != 'u') { append(code[at++]); continue }
                val braces = peek(2) == '{'
                val from = at + if (braces) 3 else 2
                val to = (if (braces) code.indexOf('}', from).takeIf { it >= 0 } else from + 4)?.coerceAtMost(code.length) ?: code.length
                code.substring(from.coerceAtMost(to), to).toIntOrNull(16)?.takeIf(Character::isValidCodePoint)?.let(::appendCodePoint)
                at = if (braces) minOf(to + 1, code.length) else to
            }
        }

        private fun text(quote: Char): Boolean {
            at++
            while (!ends()) {
                val c = code[at]
                at += if (c == '\\') 2 else 1
                if (c == quote) return move(0, Slash.Divides)
            }
            return false
        }

        /** Up to the closing backtick, or to code within the text. */
        private fun template(): Boolean {
            while (at < code.length) {
                val c = code[at]
                when {
                    c == '`' -> return move(1, Slash.Divides)
                    c == '$' && peek(1) == '{' -> { nested = nested + true; return move(2, Slash.Pattern) }
                    else -> at += if (c == '\\') 2 else 1
                }
            }
            return false
        }

        private fun pattern(): Boolean {
            at++
            var inSet = false
            while (!ends()) {
                val c = code[at]
                at += if (c == '\\') 2 else 1
                if (c == '[') inSet = true else if (c == ']') inSet = false else if (c == '/' && !inSet) {
                    while (peek()?.let(::inName) == true) at++
                    return move(0, Slash.Divides)
                }
            }
            return false
        }
    }
}
