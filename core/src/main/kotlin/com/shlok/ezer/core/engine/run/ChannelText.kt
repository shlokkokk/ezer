package com.shlok.ezer.core.engine.run

enum class ChannelMarkup {
    /** The service reads Markdown itself. */
    Markdown,

    /** The own marks of Slack. */
    SlackMrkdwn,

    /** Every mark would be seen as a letter. */
    Plain,
}

/** Brings a Markdown answer into the form a chat service shows well, in pieces it accepts. */
object ChannelText {
    fun prepare(text: String, markup: ChannelMarkup, maxLen: Int): List<String> =
        split(format(text, markup), maxLen, keepIndent = markup == ChannelMarkup.Plain)

    fun format(text: String, markup: ChannelMarkup): String = when (markup) {
        ChannelMarkup.Markdown -> text
        ChannelMarkup.SlackMrkdwn -> blocks(text, SlackMarks)
        ChannelMarkup.Plain -> blocks(text, NoMarks)
    }

    /**
     * Cuts where a reader would pause: between paragraphs, lines, sentences or words, in this order. A place in the first third is not taken,
     * else many tiny messages would come. [keepIndent]: the blanks before the next line belong to it, as in code.
     */
    fun split(text: String, maxLen: Int, keepIndent: Boolean = true): List<String> {
        require(maxLen > 1)
        val whole = text.trim()
        val pieces = mutableListOf<String>()
        var from = 0
        while (whole.length - from > maxLen) {
            val end = from + pause(whole.substring(from, from + maxLen))
            pieces += whole.substring(from, end).trimEnd()
            from = end
            while (from < whole.length && whole[from].isWhitespace()) from++
            if (keepIndent) whole.lastIndexOf('\n', from - 1).takeIf { it >= end }?.let { from = it + 1 }
        }
        pieces += whole.substring(from)
        return pieces.filter { it.isNotEmpty() }
    }

    private fun pause(piece: String): Int {
        val early = piece.length / 3
        val places = sequence { yield(piece.lastIndexOf("\n\n")); yield(piece.lastIndexOf('\n')); yield(sentenceEnd(piece)); yield(piece.lastIndexOf(' ')) }
        return places.firstOrNull { it > early } ?: if (piece.last().isHighSurrogate()) piece.length - 1 else piece.length
    }

    /** "3.5" is no end. The last letter is not looked at, since nobody knows what follows it. */
    private fun sentenceEnd(piece: String): Int = 1 + piece.indices.indexOfLast { i ->
        piece[i] == '…' || piece[i] in ".!?;" && piece.getOrNull(i + 1)?.isWhitespace() == true
    }

    /** How one service writes what Markdown means. */
    private abstract class Marks {
        abstract fun text(plain: String): String
        abstract fun block(code: String): String
        abstract fun code(code: String): String
        abstract fun link(words: String, url: String): String
        abstract fun strong(words: String): String
        abstract fun leaning(words: String): String
        abstract fun struck(words: String): String
        open fun quotes(text: String): String = text
    }

    private object NoMarks : Marks() {
        override fun text(plain: String) = plain
        override fun block(code: String) = code
        override fun code(code: String) = code
        override fun link(words: String, url: String) = if (words.isBlank() || words == url) url else "$words ($url)"
        override fun strong(words: String) = words
        override fun leaning(words: String) = words
        override fun struck(words: String) = words
        override fun quotes(text: String) = QUOTED.replace(text, "")
    }

    private object SlackMarks : Marks() {
        /** Slack reads these three itself. A `>` at the start of a line is a quote there too. */
        override fun text(plain: String) = plain.split('\n').joinToString("\n") { line ->
            val quote = if (line.startsWith('>')) ">" else ""
            quote + line.drop(quote.length).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        }
        override fun block(code: String) = "```${text(code)}```"
        override fun code(code: String) = "`${text(code)}`"
        override fun link(words: String, url: String) = "<$url|$words>"
        override fun strong(words: String) = "$STAR$words$STAR"
        override fun leaning(words: String) = "_${words}_"
        override fun struck(words: String) = "~$words~"
    }

    /** Code between fences is taken as it is, everything else is text. A fence nobody closes reaches to the end. */
    private fun blocks(text: String, marks: Marks): String = buildString {
        var from = 0
        while (true) {
            val open = FENCE.find(text, from) ?: break
            append(prose(text.substring(from, open.range.first), marks))
            val start = open.range.last + 1
            val close = FENCE_END.find(text, start)
            append(marks.block(text.substring(start, close?.range?.first ?: text.length).trimEnd('\n')))
            from = close?.let { it.range.last + 1 } ?: return@buildString
        }
        append(prose(text.substring(from), marks))
    }

    /** Finished parts are set aside behind a number, so that later marks do not reach into them. */
    private class Aside {
        private val parts = mutableListOf<String>()
        fun put(part: String): String { parts += part; return "$HOLD${parts.size - 1}$HOLD" }
        fun back(text: String): String = HELD.replace(text) { parts[it.groupValues[1].toInt()] }
    }

    private fun prose(given: String, marks: Marks): String {
        val code = Aside()
        var s = given.filterNot { it == HOLD || it == STAR || it == LINK_HOLD }
        for (inline in listOf(TRIPLE_CODE, INLINE_CODE)) s = inline.replace(s) { code.put(marks.code(it.groupValues[1])) }
        s = marks.text(s)
        val links = mutableListOf<String>()
        s = LINK.replace(s) { links += marks.link(it.groupValues[1], it.groupValues[2]); "$LINK_HOLD${links.size - 1}$LINK_HOLD" }
        // A heading is strong already. Two marks around it would be shown.
        s = HEADING.replace(s) { marks.strong(STRONG.replace(it.groupValues[1].trim()) { inner -> inner.either() }) }
        s = STRONG.replace(s) { marks.strong(it.either()) }
        s = LEANING.replace(s) { marks.leaning(it.groupValues[1]) }
        s = STRUCK.replace(s) { marks.struck(it.groupValues[1]) }
        s = LINE.replace(s, "")
        s = POINT.replace(s) { "${it.groupValues[1]}• " }
        s = marks.quotes(s).replace(STAR, '*')
        return code.back(LINK_HELD.replace(s) { links[it.groupValues[1].toInt()] })
    }

    private fun MatchResult.either() = groupValues[1].ifEmpty { groupValues[2] }

    private const val HOLD = '\u0000'
    private const val STAR = '\u0001'
    private const val LINK_HOLD = '\u0002'
    private val HELD = Regex("\u0000(\\d+)\u0000")
    private val LINK_HELD = Regex("\u0002(\\d+)\u0002")

    private val FENCE = Regex("(?m)^ {0,3}```[^\\n`]*(?:\\r?\\n|\\z)")
    private val FENCE_END = Regex("(?m)^ {0,3}```[ \\t]*(?=\\r?\\n|\\z)")
    private val TRIPLE_CODE = Regex("```((?:(?!```)[^\\n])+?)```")
    private val INLINE_CODE = Regex("`([^`\\n]+)`")

    /** An address may have a pair of brackets in it, as many of Wikipedia do. */
    private val LINK = Regex("!?\\[([^\\]\\n]*)]\\(((?:[^\\s()]|\\([^\\s()]*\\))+|\\S+?)\\)")
    private val HEADING = Regex("(?m)^#{1,6}[ \\t]+(.+?)[ \\t#]*$")
    private val STRONG = Regex("\\*\\*(?=\\S)(.+?)(?<=\\S)\\*\\*|__(?=\\S)(.+?)(?<=\\S)__")
    private val LEANING = Regex("(?<![\\w*])\\*(?=\\S)([^*\\n]+?)(?<=\\S)\\*(?![\\w*])")
    private val STRUCK = Regex("~~(?=\\S)(.+?)(?<=\\S)~~")
    private val POINT = Regex("(?m)^([ \\t]*)[-*+][ \\t]+")
    private val LINE = Regex("(?m)^[ \\t]*([-*_])(?:[ \\t]*\\1){2,}[ \\t]*$")
    private val QUOTED = Regex("(?m)^>[ \\t]?")
}
