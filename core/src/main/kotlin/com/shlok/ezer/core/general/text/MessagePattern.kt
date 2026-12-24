package com.shlok.ezer.core.general.text

/**
 * A text with places for values, in the part of the ICU message syntax that Ezer allows: `{name}` and
 * `{name, plural, =0 {…} one {…} other {# …}}`. Everything else ICU knows is refused, so a translator cannot use it by accident.
 *
 * Also compiled into `build-logic`, which checks every English text at build time. So it uses nothing but the Kotlin library.
 */
class MessagePattern private constructor(val parts: List<Part>) {
    sealed interface Part {
        /** Words as the reader sees them, without quoting. */
        data class Words(val text: String) : Part
        data class Value(val name: String) : Part

        /** `#`: the number of the plural around it. */
        data object Count : Part
        data class Plural(val name: String, val forms: Map<String, List<Part>>) : Part
    }

    /** The text of a pattern without places, or null when it has some. */
    val plain: String? get() = if (parts.isEmpty()) "" else (parts.singleOrNull() as? Part.Words)?.text

    /** Names of values that are put in as they are, and of those that choose a plural form. A name can be in both. */
    val values: Set<String> get() = all().filterIsInstance<Part.Value>().mapTo(LinkedHashSet()) { it.name }
    val plurals: Set<String> get() = all().filterIsInstance<Part.Plural>().mapTo(LinkedHashSet()) { it.name }

    private fun all(): Sequence<Part> = parts.asSequence().flatMap(::inside)

    private fun inside(part: Part): Sequence<Part> =
        sequenceOf(part) + if (part is Part.Plural) part.forms.values.asSequence().flatten().flatMap(::inside) else emptySequence()

    /** [at] counts characters from 0. */
    class SyntaxError(message: String, val at: Int) : Exception("$message, at character ${at + 1}")

    private class Reader(val text: String) {
        var at = 0

        fun fail(message: String, where: Int = at): Nothing = throw SyntaxError(message, where)

        fun parts(plural: Boolean): List<Part> {
            val out = mutableListOf<Part>()
            val words = StringBuilder()
            fun end() {
                if (words.isNotEmpty()) out += Part.Words(words.toString())
                words.clear()
            }
            while (at < text.length) {
                val c = text[at]
                when {
                    c == '\'' -> quote(words, plural)
                    c == '{' -> { end(); out += place(plural) }
                    c == '}' -> if (plural) break else fail("a } without its {. Write '}' to show it")
                    c == '#' && plural -> { end(); out += Part.Count; at++ }
                    else -> { words.append(c); at++ }
                }
            }
            end()
            return out
        }

        /** ICU's rule: `''` is one quote, a quote before `{`, `}` (or `#` in a plural) starts quoted words, any other quote is just a quote. */
        private fun quote(words: StringBuilder, plural: Boolean) {
            val next = text.getOrNull(at + 1)
            when {
                next == '\'' -> { words.append('\''); at += 2 }
                next == '{' || next == '}' || next == '#' && plural -> {
                    val start = at++
                    while (true) {
                        val c = text.getOrNull(at) ?: fail("a quoted part without its closing '", start)
                        if (c != '\'') { words.append(c); at++; continue }
                        at++
                        if (text.getOrNull(at) != '\'') return
                        words.append('\'')
                        at++
                    }
                }
                else -> { words.append('\''); at++ }
            }
        }

        private fun place(plural: Boolean): Part {
            val start = at++
            val name = word("the name of a value")
            if (!NAME.matches(name)) fail("$name is not a name of a value", start + 1)
            space()
            when (text.getOrNull(at)) {
                '}' -> { at++; return Part.Value(name) }
                ',' -> at++
                null -> fail("a { without its }", start)
                else -> fail("a value needs a } or a comma after its name")
            }
            val kindAt = at
            val kind = word("plural")
            if (kind != "plural") fail("only plural is possible here, not $kind", kindAt)
            if (plural) fail("a plural inside a plural", start)
            space()
            if (text.getOrNull(at) != ',') fail("a comma belongs after plural")
            at++
            val forms = LinkedHashMap<String, List<Part>>()
            while (true) {
                space()
                val c = text.getOrNull(at) ?: fail("a { without its }", start)
                if (c == '}') { at++; break }
                val formAt = at
                val form = word("a plural form")
                if (form !in FORMS && !EXACT.matches(form)) fail("$form is not a plural form", formAt)
                space()
                if (text.getOrNull(at) != '{') fail("the plural form $form needs { and }")
                val open = at++
                val inner = parts(plural = true)
                if (text.getOrNull(at) != '}') fail("a { without its }", open)
                at++
                if (forms.put(form, inner) != null) fail("the plural form $form is there twice", formAt)
            }
            if ("other" !in forms) fail("a plural needs the form other", start)
            return Part.Plural(name, forms)
        }

        private fun space() { while (text.getOrNull(at)?.isWhitespace() == true) at++ }

        private fun word(what: String): String {
            space()
            val from = at
            while (at < text.length && !text[at].isWhitespace() && text[at] !in "{},'#") at++
            return text.substring(from, at).ifEmpty { fail("$what is missing", from) }
        }
    }

    companion object {
        private val NAME = Regex("[a-z][A-Za-z0-9]*")
        private val EXACT = Regex("=(0|[1-9][0-9]{0,8})")
        private val FORMS = setOf("zero", "one", "two", "few", "many", "other")

        /** Throws [SyntaxError] and nothing else. */
        fun parse(text: String): MessagePattern = MessagePattern(Reader(text).parts(plural = false))

        /** [words] as a pattern that shows exactly these words. */
        fun quote(words: String): String {
            val out = StringBuilder()
            words.forEachIndexed { i, c ->
                when (c) {
                    '{', '}' -> out.append('\'').append(c).append('\'')
                    '\'' -> out.append(if (words.getOrNull(i + 1).let { it == null || it in "{}'#" } || words.getOrNull(i - 1).let { it != null && it in "{}'" }) "''" else "'")
                    else -> out.append(c)
                }
            }
            return out.toString()
        }
    }
}
