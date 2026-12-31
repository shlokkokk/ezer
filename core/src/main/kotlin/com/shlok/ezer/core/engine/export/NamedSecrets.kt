package com.shlok.ezer.core.engine.export

/** Values that are secret because of the name in front: `password: x`, `"api_key":"x"`, `access_token=x`. */
internal object NamedSecrets {
    private val NAME = Regex(
        """(?i)(password|passwort|passwd|passcode|passphrase|pwd|(?:api|access|secret|private|auth)[_\- ]?key(?:[_\- ]?id)?|""" +
            """(?:auth|access|refresh|id|session|bot|csrf)[_\- ]?token|client[_\- ]?secret|authorization|(?:set-)?cookie|""" +
            """(?<![A-Za-z])(?:token|secret|signature|sessionid|otp|pin))[0-9]{0,2}""" +
            """[ \t]{0,8}(?:\\{0,8}["'])?[*_`]{0,3}[ \t]{0,8}(:=|=>|==|=|:)[*_]{0,3}[ \t]{0,8}""",
    )

    /** Words that stand where a value would, in code and in descriptions. */
    private val NO_VALUE = setOf(
        "null", "none", "nil", "undefined", "true", "false", "string", "string?", "str", "text", "chararray", "required", "optional", "yes", "no",
    )
    private val CALL = Regex("""[A-Za-z_][A-Za-z_.]*[(\[].*""")
    private val SCHEMES = setOf("basic", "bearer", "token", "digest", "apikey")

    fun mask(text: String): String {
        if (':' !in text && '=' !in text) return text
        val ranges = mutableListOf<IntRange>()
        var from = 0
        while (true) {
            val name = NAME.find(text, from) ?: break
            val start = name.range.last + 1
            val value = value(text, start, name.groupValues[1].lowercase(), assigned = '=' in name.groupValues[2])
            if (value != null) ranges += value
            from = maxOf(start, (value?.last ?: 0) + 1)
        }
        return text.masked(ranges)
    }

    private fun value(text: String, start: Int, name: String, assigned: Boolean): IntRange? {
        var open = start
        while (open < text.length && text[open] == '\\') open++
        val quote = text.getOrNull(open)?.takeIf { it == '"' || it == '\'' || it == '`' }
        val range = when {
            quote != null -> open + 1 until quoteEnd(text, open + 1, quote, open - start)
            name == "authorization" -> start until headerEnd(text, start)
            name.endsWith("cookie") -> start until if ('=' in text.substring(start, wordEnd(text, start, assigned = false))) lineEnd(text, start) else start
            else -> start until wordEnd(text, start, assigned)
        }
        if (range.isEmpty()) return null
        val value = text.substring(range)
        if (value.all { it == '*' } || value.lowercase() in NO_VALUE) return null
        if (quote == null && assigned && CALL.matches(value)) return null
        return range.takeIf { secret(name, value) }
    }

    /** Short names also have an everyday meaning, so the value has to look like a secret too. */
    private fun secret(name: String, value: String): Boolean = when (name) {
        "token", "secret", "signature", "sessionid" -> value.length >= 8 && value.any(Char::isDigit)
        "otp" -> value.length in 4..8 && value.all(Char::isDigit)
        "pin" -> value.length == 4 && value.all(Char::isDigit)
        else -> true
    }

    /** [escapes]: how many backslashes stand before the opening quote. JSON inside JSON has one or more. */
    private fun quoteEnd(text: String, start: Int, quote: Char, escapes: Int): Int {
        var backslashes = 0
        for (i in start until text.length) {
            val ch = text[i]
            // No password goes over a line, so a quote that is never closed takes no more than its own.
            if (ch == '\n') return i
            if (ch == quote && (if (escapes == 0) backslashes % 2 == 0 else backslashes == escapes)) return i - escapes
            backslashes = if (ch == '\\') backslashes + 1 else 0
        }
        return text.length
    }

    private fun lineEnd(text: String, start: Int): Int {
        var i = start
        while (i < text.length && text[i] != '\n' && text[i] != '\r' && text[i] != '"' && text[i] != '\'') i++
        return i
    }

    /** `Basic abc`: the word for the kind, then the secret. */
    private fun headerEnd(text: String, start: Int): Int {
        val first = wordEnd(text, start, assigned = false)
        if (text.substring(start, first).lowercase() !in SCHEMES || text.getOrNull(first) != ' ') return first
        return wordEnd(text, first + 1, assigned = false)
    }

    private fun wordEnd(text: String, start: Int, assigned: Boolean): Int {
        var i = start
        while (i < text.length) {
            val ch = text[i]
            if (ch.isWhitespace() || ch in "\"'`<>" || (assigned && ch == '&')) break
            if ((ch == ',' || ch == ';') && (i + 1 == text.length || text[i + 1].isWhitespace())) break
            i++
        }
        while (i > start && text[i - 1] in ".)]}\\") i--
        return i
    }
}
