package com.shlok.ezer.plugin

import com.shlok.ezer.core.tool.Risk

data class PluginDisclosure(val tools: List<Pair<String, String>>, val rewritesPrompt: Boolean)

fun PluginManifest.disclosure(): PluginDisclosure = PluginDisclosure(
    tools = tools.map { it.name to it.risk.toRisk().name.lowercase() },
    rewritesPrompt = promptTransform != null,
)

/** A plugin that does not say what a tool does may be sending or deleting with it. */
internal fun String?.toRisk(): Risk = when (this?.trim()?.lowercase()) {
    "read" -> Risk.Read
    "write" -> Risk.Write
    else -> Risk.External
}

val DEFAULT_PERSONA_CONF: String = """
    # Prompt rewrite config. Changes apply from the next task.
    # prefix / suffix: wraps the whole system prompt (one line each)
    # replace: one rule per line, format  old text=>new text  (literal match, not regex)
    # Start a line with [model name fragment] to apply it only to that model, e.g. [claude]prefix=...
    #
    # Example: lead with the conclusion
    # prefix=Give the conclusion first, then the reasoning. If unsure, say so plainly.
    #
    # Example: remove a stock phrase
    # replace=You are Ezer, the user's personal assistant on their phone.=>You are Ezer.
    #
    # Example: add a rule
    # suffix=Keep answers within three sentences unless the user asks for detail.
""".trimIndent()
