package com.shlok.ezer.core.assembly

import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.tool.AgentTool

object DeskToolIndex {
    
    private const val HEADING = "Work tools (what a task you dispatch can use; you cannot call them yourself):"

    
    private const val MAX_LINE_CHARS = 300

    
    private val LABELS: Map<String?, String> = mapOf(
        null to "General (task basics: questions, memory, knowledge, web search, scheduling, Ezer itself)",
        "phone" to "Phone (apps on the phone's virtual display)",
        "web" to "Web (Ezer's built-in browser)",
        "sandbox" to "Linux sandbox (shell, files, scripts)",
        "audio" to "Audio (speech and sound files)",
        "transcribe" to "Transcription",
        "image" to "Images",
        "video" to "Video",
        "miniapp" to "Mini apps",
        "root" to "Root commands (rooted phones only)",
        "calls" to "Phone calls",
        "phonedata" to "Phone data (SMS, contacts, calendar, health, files)",
        "app_actions" to "Direct app actions (what installed apps offer without their screen)",
        "device_files" to "Device folders (folders the user granted)",
        "channel_owner" to "Owner chat push: Telegram / Discord / Slack (only when the task is asked to send to the user)",
    )

    
    val text: String by lazy { render(allTools()) }

    
    internal fun render(tools: List<AgentTool>): String {
        val groups = LinkedHashMap<String?, MutableList<AgentTool>>()
        tools.forEach { groups.getOrPut(it.capability) { mutableListOf() } += it }
        return buildString {
            append(HEADING)
            groups.forEach { (capability, members) ->
                append("\n\n").append(label(capability)).append(':')
                members.forEach { tool ->
                    append("\n- ").append(tool.name)
                    entryLine(tool)?.let { append(" — ").append(it) }
                }
            }
        }
    }

    
    internal fun label(capability: String?): String = LABELS[capability] ?: capability ?: "Other"

    internal fun knownCapabilities(): Set<String?> = LABELS.keys

    
    private fun entryLine(tool: AgentTool): String? =
        if (tool.entry == null) null else firstSentence(Prompts.entry(tool.name))

    
    private fun firstSentence(text: String): String {
        val sentence = SENTENCE.find(text)?.groupValues?.get(1) ?: text
        val line = sentence.replace(WHITESPACE, " ").trim()
        if (line.length <= MAX_LINE_CHARS) return line
        val cut = line.takeWhole(MAX_LINE_CHARS)
        return cut.substringBeforeLast(' ', cut).trimEnd() + "…"
    }

    
    private val SENTENCE = Regex("""^(.+?[.!?])(?:\s|$)""", RegexOption.DOT_MATCHES_ALL)
    private val WHITESPACE = Regex("""\s+""")
}
