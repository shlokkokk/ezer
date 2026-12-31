package com.shlok.ezer.core.engine.agent.say

import com.shlok.ezer.core.engine.model.WrittenText
import com.shlok.ezer.core.model.MarkdownCode

/** A call that a model wrote into its text, because the server did not see that it was one. In code it is a quote and nothing is wrong. */
internal object LeakedToolCall {
    /** How the models of this world begin a call. */
    private val STARTS = listOf(
        "<tool_call>", "<function=", "<|python_tag|>", "[TOOL_CALLS]", "<|tool_calls_section_begin|>", "<|tool_call_begin|>",
        "<\uFF5CDSML", "<\uFF5C\uFF5CDSML", "<\uFF5Ctool▁calls▁begin\uFF5C>", "<\uFF5Ctool▁call▁begin\uFF5C>",
    )
    private val DEFAULT_API = Regex("(?:<|(?<![A-Za-z0-9_])call:|print\\(\\s*)default_api[:.]([A-Za-z0-9_-]+)")

    private fun firstStart(text: String): Int? = STARTS.map { text.indexOf(it) }.filter { it >= 0 }.minOrNull()

    /** The first tool of ours that is named after the start of a call. */
    fun find(answer: String, toolNames: Collection<String>): String? {
        val text = MarkdownCode.without(answer)
        val from = firstStart(text) ?: return null
        return toolNames.filter(String::isNotEmpty).mapNotNull { name -> alone(name).find(text, from)?.let { name to it.range.first } }.minByOrNull { it.second }?.first
    }

    private fun alone(name: String) = Regex("(?<![A-Za-z0-9_])" + Regex.escape(name) + "(?![A-Za-z0-9_])")

    /** A whole call of a tool that does not exist. The model has to hear that, and the user must not get it as an answer. */
    fun unknown(answer: String): String? = WrittenText.callsIn(answer).firstOrNull() ?: DEFAULT_API.find(MarkdownCode.without(answer))?.groupValues?.get(1)

    /** What may be shown of a text that is still written: up to where a call begins. */
    fun beforeCall(draft: String): String {
        fun start(text: String) = listOfNotNull(firstStart(text), DEFAULT_API.find(text)?.range?.first).minOrNull()
        val at = start(draft) ?: return draft
        return if (start(MarkdownCode.without(draft)) == null) draft else draft.substring(0, at)
    }
}
