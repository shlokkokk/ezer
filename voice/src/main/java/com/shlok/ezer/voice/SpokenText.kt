package com.shlok.ezer.voice

/** What a voice says of an answer: the words, without the marks that only an eye needs. */
internal object SpokenText {
    private val FENCE = Regex("""^\s{0,3}(`{3,}|~{3,}).*$""")
    private val TABLE_RULE = Regex("""^\s*\|?\s*:?-+:?\s*(\|\s*:?-+:?\s*)*\|?\s*$""")
    private val LINE = Regex("""^\s*([-*_])(\s*\1){2,}\s*$""")
    private val LINE_START = Regex("""^\s*(?:>\s*)*(?:#{1,6}\s+|[-*+]\s+(?:\[[ xX]]\s+)?)?""")
    private val PICTURE = Regex("""!\[([^]]*)]\([^)\s]*(?:\s+"[^"]*")?\)""")
    private val LINK = Regex("""\[([^]]+)]\((?:[^()\s]|\([^()\s]*\))*(?:\s+"[^"]*")?\)""")
    private val FOOTNOTE = Regex("""\[\^?\d+]""")
    private val ADDRESS = Regex("""<?\bhttps?://(?:www\.)?([^\s/<>()?#:]+)[^\s<>()]*>?""")
    private val TAG = Regex("""</?(?:br|b|i|u|em|strong|sub|sup|p|details|summary)\s*/?>""", RegexOption.IGNORE_CASE)
    private val MARKS = Regex("""\*\*|~~|`|(?<![\p{L}\p{N}*_])[*_]{1,3}(?=[^\s*_])|(?<=[^\s*_])[*_]{1,3}(?![\p{L}\p{N}*_])""")
    private val GAPS = Regex("""[ \t\u00a0]{2,}""")

    fun of(answer: String): String {
        val said = StringBuilder()
        var fence: String? = null
        for (line in answer.lines()) {
            val mark = FENCE.find(line)?.groupValues?.get(1)
            val open = fence
            when {
                open != null -> if (mark != null && mark[0] == open[0] && mark.length >= open.length) fence = null
                mark != null -> fence = mark
                TABLE_RULE.matches(line) && '-' in line && '|' in line || LINE.matches(line) -> Unit
                else -> said.append(words(line)).append('\n')
            }
        }
        // An answer that is nothing but code is read as it stands.
        return said.toString().trim().ifEmpty { SentenceSplitter.clean(answer) }
    }

    private fun words(line: String): String {
        var text = line.replaceFirst(LINE_START, "")
        if (text.trimStart().startsWith("|")) text = text.trim().trim('|').split('|').map(String::trim).filter(String::isNotEmpty).joinToString(", ")
        text = text.replace(PICTURE, "$1").replace(LINK, "$1").replace(FOOTNOTE, "").replace(ADDRESS, "$1").replace(TAG, " ").replace(MARKS, "")
        return buildString { text.codePoints().forEach { if (!picture(it)) appendCodePoint(it) } }.replace(GAPS, " ").trim()
    }

    /** Voices read the name of every emoji out. */
    private fun picture(code: Int) = code in 0x1F000..0x1FAFF || code in 0x2600..0x27BF || code == 0xFE0F || code == 0x200D || code in 0xE0020..0xE007F
}
