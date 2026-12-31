package com.shlok.ezer.core.engine.export.markdown

import java.net.URLEncoder

/** Text of people and programs as Markdown that shows exactly this text. */
internal object MarkdownText {
    private const val SIGNS = "\\`*_[]<>|#!~"
    private val NUMBER = Regex("""^([0-9]{1,9})([.)])""")
    private val LINE_BREAK = Regex("""\r\n|\r|\n""")

    fun plain(text: String): String {
        val lines = lines(text)
        return lines.indices.joinToString("\n") { i -> line(lines[i], afterBlank = i == 0 || lines[i - 1].isBlank()) }
    }

    fun oneLine(text: String): String = plain(text.replace(LINE_BREAK, " "))

    fun lines(text: String): List<String> = text.split(LINE_BREAK)

    private fun line(line: String, afterBlank: Boolean): String {
        val start = line.indexOfFirst { it != ' ' && it != '\t' }
        if (start < 0) return line
        val indent = line.substring(0, start)
        if (start >= 4 || '\t' in indent) {
            // Far to the right after an empty line is code, where a backslash would be seen. A written-out first space prevents that.
            val first = if (!afterBlank) indent else (if (indent[0] == '\t') "&#9;" else "&#32;") + indent.substring(1)
            // In a quote a tab is not as wide, so there the line could still start a list.
            return first + if (!afterBlank && '\t' in indent) lineStart(line.substring(start)) else inline(line.substring(start))
        }
        return indent + lineStart(line.substring(start))
    }

    private fun lineStart(rest: String): String {
        val number = NUMBER.find(rest)
        return when {
            number != null -> number.groupValues[1] + "\\" + number.groupValues[2] + inline(rest.substring(number.value.length))
            rest[0] in "-+=" || rest.startsWith(":-") -> "\\" + inline(rest)
            else -> inline(rest)
        }
    }

    private fun inline(text: String): String = buildString(text.length + 8) {
        for (i in text.indices) {
            if (text[i] in SIGNS || (text[i] == '&' && entity(text, i))) append('\\')
            append(text[i])
        }
    }

    /** `&amp;` would be shown as `&`. */
    private fun entity(text: String, at: Int): Boolean {
        var i = at + 1
        while (i < text.length && i - at < 40 && (text[i] in 'a'..'z' || text[i] in 'A'..'Z' || (i > at + 1 && text[i] in '0'..'9'))) i++
        return i > at + 1 && text.getOrNull(i) == ';'
    }

    /** Each line with `>`, the empty ones too, or the quote would end there. */
    fun quoted(markdown: String): String = markdown.split('\n').joinToString("\n") { if (it.isBlank()) ">" else "> $it" }

    fun codeSpan(text: String): String {
        val line = text.replace(LINE_BREAK, " ")
        val fence = "`".repeat(longestRun(line) + 1)
        val pad = if (line.startsWith('`') || line.endsWith('`') || (line.startsWith(' ') && line.endsWith(' ') && line.isNotBlank())) " " else ""
        return "$fence$pad$line$pad$fence"
    }

    fun codeBlock(text: String, language: String): String {
        val fence = "`".repeat(maxOf(3, longestRun(text) + 1))
        return "$fence$language\n${lines(text).joinToString("\n").trimEnd('\n')}\n$fence"
    }

    private fun longestRun(text: String): Int {
        var longest = 0
        var run = 0
        for (ch in text) {
            run = if (ch == '`') run + 1 else 0
            longest = maxOf(longest, run)
        }
        return longest
    }

    fun assetPath(fileName: String): String = "assets/" + URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")

    /** Null if it is not a web address. */
    fun webAddress(address: String): String? {
        val url = address.trim()
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) return null
        return buildString(url.length + 2) {
            append('<')
            for (i in url.indices) {
                when (val ch = url[i]) {
                    '<' -> append("%3C")
                    '>' -> append("%3E")
                    '\\' -> append("%5C")
                    '\r' -> Unit
                    '\n' -> append("%0A")
                    '&' -> append(if (entity(url, i)) "&amp;" else "&")
                    else -> append(ch)
                }
            }
            append('>')
        }
    }
}
