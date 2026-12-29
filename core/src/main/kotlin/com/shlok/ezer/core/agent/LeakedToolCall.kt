package com.shlok.ezer.core.agent

import com.shlok.ezer.core.model.LeakedToolMarkup
import com.shlok.ezer.core.model.MarkdownCode

internal object LeakedToolCall {
    
    private val MARKERS = listOf(
        "<tool_call>", "<function=",
        "<\uFF5CDSML", "<\uFF5C\uFF5CDSML",
        "<|python_tag|>",
        "[TOOL_CALLS]",
        "<\uFF5Ctool▁calls▁begin\uFF5C>", "<\uFF5Ctool▁call▁begin\uFF5C>",
        "<|tool_calls_section_begin|>", "<|tool_call_begin|>",
    )

    
    /** Code in the answer is a quote, for example of a page or a file, and no attempt to call a tool. */
    fun find(answer: String, toolNames: Collection<String>): String? {
        val text = MarkdownCode.without(answer)
        val start = MARKERS.mapNotNull { m -> text.indexOf(m).takeIf { it >= 0 } }.minOrNull() ?: return null
        return toolNames.filter { it.isNotEmpty() }
            .mapNotNull { name -> wholeWord(name).find(text, start)?.let { name to it.range.first } }
            .minByOrNull { it.second }?.first
    }

    /** A complete call of a tool that does not exist. The model has to hear that, and the user must not get the raw call as an answer. */
    fun unknown(answer: String): String? =
        LeakedToolMarkup.scan(answer).calls.firstOrNull()?.name
            ?: DEFAULT_API_TAG.find(MarkdownCode.without(answer))?.groupValues?.get(1)

    private val DEFAULT_API_TAG = Regex("<default_api:([A-Za-z0-9_.-]+)")
    private fun wholeWord(name: String) = Regex("(?<![A-Za-z0-9_])" + Regex.escape(name) + "(?![A-Za-z0-9_])")
}
