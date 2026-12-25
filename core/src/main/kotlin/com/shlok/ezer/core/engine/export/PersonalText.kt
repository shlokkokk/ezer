package com.shlok.ezer.core.engine.export

/** Mail addresses, phone and card numbers, private paths. Every scan reads the text once, so a long log cannot hang an export. */
internal object PersonalText {
    fun mask(text: String): String {
        val noMail = text.masked(mailAddresses(text))
        val noPaths = noMail.masked(PrivatePaths.find(noMail))
        return noPaths.masked(PersonalNumbers.find(noPaths))
    }

    private fun mailAddresses(text: String): List<IntRange> {
        val found = mutableListOf<IntRange>()
        var free = 0
        var signEnd = 0
        var i = 0
        while (i < text.length) {
            val sign = if (text[i] == '@') 1 else if (text.startsWith("%40", i)) 3 else 0
            if (sign == 0) {
                i++
                continue
            }
            // `%40` is made of signs that a name may have, so there the way back ends at the sign before.
            val floor = if (sign == 1) free else maxOf(free, signEnd)
            signEnd = i + sign
            var start = i
            while (start > floor && mailChar(text[start - 1], "._%+-")) start--
            var end = i + sign
            while (end < text.length && mailChar(text[end], ".-")) end++
            var domainEnd = end
            while (domainEnd > i + sign && text[domainEnd - 1] in ".-") domainEnd--
            if (start < i && hasTopLevel(text, i + sign, domainEnd)) {
                found += start until domainEnd
                free = domainEnd
            }
            i = end
        }
        return found
    }

    private fun hasTopLevel(text: String, from: Int, to: Int): Boolean =
        (from + 1 until to - 2).any { text[it] == '.' && text[it + 1].isLetter() && text[it + 2].isLetter() }

    /** Scripts that are written without spaces are left out, or the words around an address would go with it. */
    private fun mailChar(ch: Char, signs: String): Boolean =
        ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch in signs || (ch.code > 127 && Character.isLetterOrDigit(ch) &&
            Character.UnicodeScript.of(ch.code) in LETTERS)

    private val LETTERS = setOf(Character.UnicodeScript.LATIN, Character.UnicodeScript.GREEK, Character.UnicodeScript.CYRILLIC)
}

/** Files of the phone's owner. Paths inside the workspace are not private. */
internal object PrivatePaths {
    private val START = Regex(
        """/(?:data/(?:user|user_de)/[0-9]+|data/data|(?:mnt/)?sdcard|storage/(?:emulated|self|[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}))(?![A-Za-z0-9_\-])""",
    )
    private const val ENDS = "\"'`<>"

    fun find(text: String): List<IntRange> {
        val found = mutableListOf<IntRange>()
        var from = 0
        while (true) {
            val start = START.find(text, from) ?: return found
            val end = end(text, start.range.first, start.range.last + 1)
            found += start.range.first until end
            from = end
        }
    }

    private fun end(text: String, first: Int, prefixEnd: Int): Int {
        val quote = text.getOrNull(first - 1)?.takeIf { it in "\"'`" }
        if (quote != null) {
            val close = (prefixEnd until minOf(text.length, prefixEnd + MAX_QUOTED)).firstOrNull { text[it] == quote || text[it] == '\n' }
            if (close != null && text[close] == quote) return if (text[close - 1] == '\\') close - 1 else close
        }
        var end = wordEnd(text, prefixEnd)
        while (true) end = spacedPart(text, first, end) ?: return end
    }

    /** `/sdcard/My Files/a.txt`: a space belongs to the path if a slash or a file ending follows in one of the next words. */
    private fun spacedPart(text: String, first: Int, end: Int): Int? {
        val part = text.substring(maxOf(first, end - MAX_NAME), end).substringAfterLast('/')
        if ('.' in part.dropLast(1) || part.endsWith('.') || part.endsWith(',')) return null
        var at = end
        repeat(3) {
            if (text.getOrNull(at) != ' ') return null
            val next = wordEnd(text, at + 1)
            val word = text.substring(at + 1, minOf(next, at + 1 + MAX_NAME))
            if (word.isEmpty() || word[0] == '/' || "://" in word) return null
            if ('/' in word || ENDING.containsMatchIn(word)) return next
            at = next
        }
        return null
    }

    private fun wordEnd(text: String, from: Int): Int {
        var i = from
        while (i < text.length && !text[i].isWhitespace() && text[i] !in ENDS) i++
        return i
    }

    private val ENDING = Regex("""[^.]\.[A-Za-z][A-Za-z0-9]{1,4}[,.;:)]?$""")
    private const val MAX_NAME = 300
    private const val MAX_QUOTED = 1000
}
