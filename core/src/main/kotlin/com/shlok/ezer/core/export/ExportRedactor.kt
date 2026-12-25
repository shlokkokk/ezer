package com.shlok.ezer.core.export

import com.shlok.ezer.core.run.record.Redactor

object ExportRedactor {
    private const val MASK = "***"

    private val WORD_EDGE = Regex("""\b""")
    private val PHONE_CN = Regex("""(?<!\d)1[3-9]\d{9}(?!\d)""")
    private val PHONE_IN = Regex("""(?<![\d.])(?:0|91[ -]?)?[6-9]\d{4}[ -]?\d{5}(?![\d.]?\d)""")
    private val PHONE_US = Regex("""(?<!\d)(?:\(\d{3}\) ?|\d{3}[-. ])\d{3}[-. ]\d{4}(?!\d)""")
    private val AADHAAR = Regex("""(?<!\d)[2-9]\d{3}([ -])\d{4}\1\d{4}(?![ -]?\d)""")
    private val PHONE_INTL = Regex("""\+\d[\d ()-]{7,}\d""")
    private val PRIVATE_PATH = Regex("""(?<![\w])(?:/data/user/\d+/|/storage/emulated/\d+/|/sdcard/)[^\s"'<>]+""")

    fun apply(text: String, level: RedactionLevel): String {
        var out = Redactor.text(text)
        if (level == RedactionLevel.SecretsAndPii) {
            out = emails(out)
            for (re in listOf(PHONE_INTL, PHONE_CN, PHONE_IN, PHONE_US, AADHAAR)) out = re.replace(out, MASK)
            out = PRIVATE_PATH.replace(out, MASK)
        }
        return out
    }

    /**
     * Finds what `\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b` finds. The pattern itself starts anew at every dot, which takes
     * minutes on a long page, so this one starts at each @ and looks to both sides once.
     */
    private fun emails(text: String): String {
        var at = text.indexOf('@')
        if (at < 0) return text
        val out = StringBuilder(text.length)
        var done = 0
        while (at >= 0) {
            val end = hostEnd(text, at + 1)
            if (end > 0) {
                var start = at
                while (start > done && (text[start - 1].isPlain() || text[start - 1] in "._%+-")) start--
                while (start < at && !WORD_EDGE.matchesAt(text, start)) start++
                if (start < at) {
                    out.append(text, done, start).append(MASK)
                    done = end
                }
            }
            at = text.indexOf('@', at + 1)
        }
        return out.append(text, done, text.length).toString()
    }

    /** Where the host that starts at [from] ends: behind its last dot with two letters or more and nothing of a word after them. -1 if there is none. */
    private fun hostEnd(text: String, from: Int): Int {
        var stop = from
        while (stop < text.length && (text[stop].isPlain() || text[stop] in ".-")) stop++
        var dot = stop - 1
        var lettersEnd = stop
        while (dot > from) {
            if (text[dot] == '.') {
                if (lettersEnd - dot > 2 && WORD_EDGE.matchesAt(text, lettersEnd)) return lettersEnd
                lettersEnd = dot
            } else if (!text[dot].isLetterAz()) lettersEnd = dot
            dot--
        }
        return -1
    }

    private fun Char.isLetterAz() = this in 'a'..'z' || this in 'A'..'Z'
    private fun Char.isPlain() = isLetterAz() || this in '0'..'9'
}
