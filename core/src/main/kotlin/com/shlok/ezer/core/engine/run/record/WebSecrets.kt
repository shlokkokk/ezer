package com.shlok.ezer.core.engine.run.record

/** Secrets in addresses, headers and bodies of web requests, found by the name they stand under. */
internal class WebSecrets(private val mask: String) {
    fun address(url: String): String {
        val fragment = url.indexOf('#')
        val page = if (fragment < 0) url else url.take(fragment)
        val query = page.indexOf('?')
        return buildString {
            append(if (query < 0) page else page.take(query + 1) + fields(page.substring(query + 1), inAddress = true))
            if (fragment >= 0) {
                val rest = url.substring(fragment + 1)
                append('#').append(if ('=' in rest) fields(rest, inAddress = true) else rest)
            }
        }
    }

    fun body(text: String): String = if (isForm(text)) fields(text, inAddress = false) else namedValues(text)

    /** `a=1&b=2`. A plain "key" is a secret in an address only, in a form it is often just a name. */
    private fun fields(text: String, inAddress: Boolean): String {
        val all = text.split('&')
        val names = all.map { it.substringBefore('=').lowercase() }
        val signIn = names.any { it in SIGN_IN } && ("code" in names || names.any(::isSecret))
        return all.joinToString("&") { field ->
            val name = field.substringBefore('=', "")
            val low = name.lowercase()
            val hidden = name.isNotEmpty() && (isSecret(name) || (inAddress && low == "key") || (signIn && low in SIGN_IN_ANSWER))
            if (hidden) "$name=$mask" else field
        }
    }

    private fun isForm(text: String): Boolean {
        val equals = text.indexOf('=', 1)
        return equals > 0 && text.none(Char::isWhitespace) && text.take(equals).none { it in NOT_IN_A_NAME }
    }

    /** `"name": value` anywhere in [text]. It need not be sound JSON, and JSON that is a text inside JSON counts too. */
    private fun namedValues(text: String): String {
        if ('"' !in text) return text
        val out = StringBuilder(text.length)
        var copied = 0
        var at = text.indexOf('"')
        while (at >= 0) {
            val quote = if (at > 0 && text[at - 1] == '\\') INNER_QUOTE else "\""
            val nameEnd = closing(text, at + 1, quote, LONGEST_NAME)
            val value = if (nameEnd > at + 1) afterColon(text, nameEnd + quote.length) else -1
            if (value < 0) {
                at = text.indexOf('"', at + 1)
                continue
            }
            var next = value + 1
            if (isSecret(text.substring(at + 1, nameEnd))) {
                val end = valueEnd(text, value, quote)
                if (end > value) {
                    out.append(text, copied, value).append(quote).append(mask).append(quote)
                    copied = end
                    next = end
                }
            }
            at = text.indexOf('"', next)
        }
        return if (copied == 0) text else out.append(text, copied, text.length).toString()
    }

    /** Where the text that began at [from] ends, or -1. */
    private fun closing(text: String, from: Int, quote: String, most: Int): Int {
        var at = from
        var signs = 0
        while (at < text.length && signs++ <= most) {
            if (text.startsWith(quote, at)) return at
            // An unescaped quote ends the outer text, so the inner one is over as well.
            if (text[at] == '"') return -1
            at += if (text[at] == '\\') 2 else 1
        }
        return -1
    }

    private fun afterColon(text: String, from: Int): Int {
        var at = skipBlanks(text, from)
        if (at >= text.length || text[at] != ':') return -1
        at = skipBlanks(text, at + 1)
        return if (at < text.length) at else -1
    }

    private fun skipBlanks(text: String, from: Int): Int {
        var at = from
        while (at < text.length && text[at].isWhitespace()) at++
        return at
    }

    /** The end of a text, a number or a word such as true. Not of a list or an object: the names inside decide. A text that was cut counts to the end. */
    private fun valueEnd(text: String, from: Int, quote: String): Int {
        if (text.startsWith(quote, from)) {
            val end = closing(text, from + quote.length, quote, Int.MAX_VALUE - 1)
            return if (end >= 0) end + quote.length else (from + quote.length..text.length).first { it == text.length || (quote == INNER_QUOTE && text[it] == '"') }
        }
        var end = from
        while (end < text.length && (text[end].isLetterOrDigit() || text[end] in "+-.")) end++
        return end
    }

    companion object {
        private const val INNER_QUOTE = "\\\""
        private const val LONGEST_NAME = 100
        private const val NOT_IN_A_NAME = "{}[]\"<>"
        private val SIGN_IN = setOf("client_id", "code_verifier", "redirect_uri", "state")
        private val SIGN_IN_ANSWER = setOf("code", "state")
        private val ONE_WORD = setOf(
            "apikey", "auth", "authorization", "bearer", "cookie", "credential", "credentials", "csrf", "jwt", "otp", "passcode", "passwd", "password",
            "pin", "privatekey", "pwd", "secret", "sessid", "session", "sessionid", "sid", "sig", "signature", "token", "tokens", "xsrf",
        )
        private val TOGETHER = setOf("accesskey", "apikey", "authkey", "clientsecret", "privatekey", "secretkey", "sessionkey")

        /** "accessToken", "x-api-key" and "SESSION_ID" are names of secrets, "tokenizer" is not. */
        fun isSecret(name: String): Boolean {
            val words = words(name)
            return words.any { it in ONE_WORD } || words.joinToString("") in TOGETHER
        }

        private fun words(name: String): List<String> {
            val words = ArrayList<StringBuilder>()
            var last = ' '
            for (c in name) {
                val letter = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'
                val starts = last == ' ' || (c in 'A'..'Z' && last !in 'A'..'Z')
                if (letter) {
                    if (starts) words += StringBuilder()
                    words.last().append(c.lowercaseChar())
                }
                last = if (letter) c else ' '
            }
            return words.map { it.toString() }
        }
    }
}
