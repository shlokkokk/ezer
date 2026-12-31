package com.shlok.ezer.core.engine.assembly

import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.tool.Door
import com.shlok.ezer.core.engine.tool.EngineTool
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.tool.AgentTool
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

/**
 * What a task can do, for the one who only talks to the user and hands work on. One line per tool, and a few words for those a task sees first.
 * [order] says how the groups follow each other, because a task opens them in another order.
 */
object DeskToolIndex {
    const val HEADING = "Work tools (what a task you dispatch can use; you cannot call them yourself):"

    /** The groups in their order, with the words for them. */
    private val GROUPS: Map<String?, String> = linkedMapOf(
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

    private val SENTENCE = Regex("^(.+?[.!?])(?:\\s|$)")
    private const val LONGEST = 300

    /** All tools there are. */
    val text: String by lazy { render(allTools()) }

    internal fun render(tools: List<AgentTool>): String {
        val groups = tools.groupBy { it.capability }
        val order = GROUPS.keys.filter { it in groups } + groups.keys.filter { it !in GROUPS }
        return (listOf(HEADING) + order.map { id -> "${label(id)}:\n" + groups.getValue(id).joinToString("\n", transform = ::line) }).joinToString("\n\n")
    }

    internal fun label(id: String?): String = GROUPS[id] ?: id ?: "Other"
    internal fun knownCapabilities(): Set<String?> = GROUPS.keys

    private fun line(tool: AgentTool): String {
        if (tool.entry == null) return "- ${tool.name}"
        val flat = Prompts.entry(tool.name).trim().replace(Regex("\\s+"), " ")
        val first = SENTENCE.find(flat)?.groupValues?.get(1) ?: flat
        return "- ${tool.name} — " + if (first.length <= LONGEST) first else first.takeWhole(LONGEST - 1) + "…"
    }
}
