package com.shlok.ezer.core.engine.mcp

import com.shlok.ezer.core.engine.remote.ExternalDesk
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Puts what the desk says into words and fields. Its words are never changed. */
internal object Answers {
    /** Far below what an answer may take, since everything goes out twice. */
    private const val MAX_LIST = 100_000

    fun reply(reply: ExternalDesk.Reply): ToolAnswer = ToolAnswer(
        buildJsonObject {
            put("conversation", reply.conversation)
            put("cursor", reply.cursor)
            if (reply.replying) put("replying", true)
            reply.note?.let { put("note", it) }
            put("text", reply.text)
        },
        listOfNotNull(
            // First, because it may say to stop working on this.
            reply.note,
            reply.text.ifBlank { if (reply.replying) null else "(nothing new)" },
            if (reply.replying) "(Ezer is still replying; follow with ezer_read.)" else null,
            "conversation: ${reply.conversation} · cursor: ${reply.cursor}",
        ).joinToString("\n\n"),
    )

    fun list(all: List<ExternalDesk.Line>): ToolAnswer {
        val tooLong = all.sumOf { it.title.length + it.active.orEmpty().length + it.via.orEmpty().length } > MAX_LIST
        val lines = if (tooLong) all.map(::shortened) else all
        val structured = buildJsonObject {
            putJsonArray("conversations") {
                lines.forEach { line ->
                    addJsonObject {
                        put("conversation", line.conversation)
                        put("title", line.title)
                        line.via?.let { put("via", it) }
                        line.updatedAt?.let { put("updated_at", it) }
                        line.active?.let { put("in_progress", it) }
                    }
                }
            }
        }
        val text = lines.joinToString("\n") { line ->
            "- ${line.conversation} · ${oneLine(line.title)} · " + (line.via?.let { "via ${oneLine(it)}" } ?: "in Ezer") +
                (line.active?.let { " · in progress: ${oneLine(it)}" } ?: "")
        }
        return ToolAnswer(structured, text.ifEmpty { "(no conversations yet)" })
    }

    /** The list is only for choosing. Everything about one chat comes when it is read. */
    private fun shortened(line: ExternalDesk.Line) =
        line.copy(title = short(line.title, 200), via = line.via?.let { short(it, 100) }, active = line.active?.let { short(it, 1_000) })

    private fun short(text: String, max: Int): String =
        if (text.length <= max) text else text.take(max).let { if (it.last().isHighSurrogate()) it.dropLast(1) else it } + "…"

    private fun oneLine(text: String) = text.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
}
