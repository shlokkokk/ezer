package com.shlok.ezer.core.engine.agent

/**
 * Strips Markdown fenced and inline code blocks and scans for the 10 leaked tool call markers.
 */
object LeakedToolCall {
    val MARKERS: List<String> = listOf(
        "<tool_call>",
        "<function=",
        "<\uFF5CDSML",
        "<\uFF5C\uFF5CDSML",
        "<|python_tag|>",
        "[TOOL_CALLS]",
        "<\uFF5Ctool\u2581calls\u2581begin\uFF5C>",
        "<\uFF5Ctool\u2581call\u2581begin\uFF5C>",
        "<|tool_calls_section_begin|>",
        "<|tool_call_begin|>",
    )

    data class Detection(val marker: String, val markerIndex: Int, val toolName: String?)

    fun stripMarkdownCode(text: String): String {
        if ('`' !in text && '~' !in text) return text
        val fence = Regex("^[ \\t>]*(?:(?:[-*+]|\\d+[.)])[ \\t]+)*(`{3,}(?=[^`\\n]*$)|~{3,})[^\\n]*", RegexOption.MULTILINE)
        val ticks = Regex("`+")
        val blankLine = Regex("\\n[ \\t\\r]*\\n")
        val out = StringBuilder(text.length)
        var at = 0
        var nextFence = fence.find(text, 0)
        while (at < text.length) {
            if (nextFence != null && nextFence.range.first < at) {
                nextFence = fence.find(text, at)
            }
            val block = nextFence?.let { open ->
                val marks = open.groupValues[1]
                val close = Regex("^[ \\t>]*" + Regex.escape(marks) + Regex.escape(marks[0].toString()) + "*[ \\t\\r]*$", RegexOption.MULTILINE)
                    .find(text, open.range.last + 1)
                open.range.first..(close?.range?.last ?: text.lastIndex)
            }
            val limit = block?.first ?: text.length
            var inline: IntRange? = null
            var open = ticks.find(text, at)
            while (open != null && open.range.first < limit) {
                val stop = blankLine.find(text, open.range.last + 1)?.range?.first?.coerceAtMost(limit) ?: limit
                var close = open.next()
                while (close != null && close.range.first < stop) {
                    if (close.value.length == open.value.length) {
                        inline = open.range.first..close.range.last
                        break
                    }
                    close = close.next()
                }
                if (inline != null) break
                open = open.next()
            }
            val span = inline ?: block ?: break
            out.append(text, at, span.first).append(' ')
            at = span.last + 1
        }
        return out.append(text, at, text.length).toString()
    }

    /**
     * Scans [text] outside Markdown code for any of the 10 [MARKERS].
     * Returns the earliest marker found and the earliest whole-word matching tool name
     * appearing at or after that marker index (if any).
     */
    fun detect(text: String, toolNames: Collection<String> = emptyList()): Detection? {
        if (text.isEmpty()) return null
        val cleaned = stripMarkdownCode(text)
        var bestMarker: String? = null
        var bestIdx = Int.MAX_VALUE
        for (marker in MARKERS) {
            val idx = cleaned.indexOf(marker)
            if (idx >= 0 && idx < bestIdx) {
                bestIdx = idx
                bestMarker = marker
            }
        }
        if (bestMarker == null) {
            val defaultApi = DEFAULT_API_TAG.find(cleaned) ?: return null
            return Detection("default_api", defaultApi.range.first, defaultApi.groupValues[1])
        }

        val after = cleaned.substring(bestIdx)
        var bestTool: String? = null
        var bestToolIdx = Int.MAX_VALUE
        for (name in toolNames) {
            if (name.isEmpty()) continue
            val re = Regex("(?<![A-Za-z0-9_])" + Regex.escape(name) + "(?![A-Za-z0-9_])")
            val m = re.find(after)
            if (m != null && m.range.first < bestToolIdx) {
                bestToolIdx = m.range.first
                bestTool = name
            }
        }
        return Detection(bestMarker, bestIdx, bestTool)
    }

    private val DEFAULT_API_TAG = Regex("(?:<|(?<![A-Za-z0-9_])call:|print\\(\\s*)default_api[:.]([A-Za-z0-9_-]+)")

    fun hasLeak(text: String, toolNames: Collection<String> = emptyList()): Boolean =
        detect(text, toolNames) != null
}
