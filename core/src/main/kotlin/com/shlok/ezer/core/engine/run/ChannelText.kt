package com.shlok.ezer.core.engine.run

enum class ChannelMarkup {
    Markdown,
    SlackMrkdwn,
    Plain,
}

object ChannelText {
    fun prepare(text: String, markup: ChannelMarkup, maxLen: Int): List<String> {
        val formatted = format(text, markup)
        return split(formatted, maxLen, keepIndent = markup == ChannelMarkup.Plain)
    }

    fun format(text: String, markup: ChannelMarkup): String = when (markup) {
        ChannelMarkup.Markdown, ChannelMarkup.Plain -> text
        ChannelMarkup.SlackMrkdwn -> formatSlack(text)
    }

    private fun formatSlack(text: String): String =
        text.split('\n').joinToString("\n") { line ->
            val escaped = line.replace("&", "&amp;")
            if (escaped.startsWith("> ")) {
                "> " + escaped.substring(2).replace("<", "&lt;").replace(">", "&gt;")
            } else if (escaped.startsWith(">")) {
                ">" + escaped.substring(1).replace("<", "&lt;").replace(">", "&gt;")
            } else {
                escaped.replace("<", "&lt;").replace(">", "&gt;")
            }
        }

    fun split(text: String, maxLen: Int, keepIndent: Boolean = false): List<String> {
        require(maxLen > 1) { "maxLen must be > 1" }
        if (text.isEmpty()) return emptyList()
        val trimmed = text.trimEnd()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.length <= maxLen) return listOf(trimmed)

        val chunks = ArrayList<String>()
        var start = 0
        while (start < text.length) {
            val rest = if (keepIndent) text.substring(start) else text.substring(start).trimEnd()
            if (rest.length <= maxLen) {
                chunks.add(rest)
                break
            }

            val end = start + maxLen
            val minSplit = start + maxLen / 3
            val cut = findCut(text, start, end, minSplit)
            val part = text.substring(start, cut)
            chunks.add(if (keepIndent) part else part.trimEnd())

            start = cut
            if (!keepIndent) {
                while (start < text.length && (text[start] == ' ' || text[start] == '\t' || text[start] == '\n')) {
                    start++
                }
            }
        }
        return chunks.filter { it.isNotEmpty() }
    }

    private fun findCut(text: String, start: Int, end: Int, minSplit: Int): Int {
        // 1. Paragraph break
        val para = text.lastIndexOf("\n\n", end - 2)
        if (para > minSplit) return para + 2

        // 2. Line break
        val nl = text.lastIndexOf('\n', end - 1)
        if (nl > minSplit) return nl + 1

        // 3. Sentence end
        for (i in end - 2 downTo minSplit + 1) {
            val c = text[i]
            if (c == '.' || c == '!' || c == '?') {
                val next = text[i + 1]
                if (next == ' ' || next == '\n') {
                    return i + 1
                }
            }
        }

        // 4. Space
        val sp = text.lastIndexOf(' ', end - 1)
        if (sp > minSplit) return sp + 1

        // 5. Surrogate-safe hard cut
        var hard = end
        if (hard > start && hard < text.length &&
            Character.isHighSurrogate(text[hard - 1]) &&
            Character.isLowSurrogate(text[hard])
        ) {
            hard--
        }
        return if (hard > start) hard else end
    }
}
