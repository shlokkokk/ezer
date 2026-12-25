package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.jsonObjectOrNull
import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Signed thoughts. Only the service that signed them can read them. Written into [Part.Thinking.opaque]. */
internal object SignedThought {
    fun signature(endpoint: String, value: String) = write(endpoint, "signature", value)
    fun redacted(endpoint: String, data: String) = write(endpoint, "redacted", data)

    private fun write(endpoint: String, kind: String, value: String) = buildJsonObject { put("endpoint", endpoint); put(kind, value) }.toString()

    /** The block to send back, or null when these thoughts come from somewhere else. */
    fun block(thought: Part.Thinking, endpoint: String): JsonObject? {
        val own = thought.opaque?.let { Json.jsonObjectOrNull(it) }?.takeIf { it.str("endpoint") == endpoint } ?: return null
        own.str("redacted")?.let { return buildJsonObject { put("type", "redacted_thinking"); put("data", it) } }
        return own.str("signature")?.let { buildJsonObject { put("type", "thinking"); put("thinking", thought.text); put("signature", it) } }
    }
}

/** The body of a request to the Messages API. */
internal class AnthropicRequest(
    private val model: String, private val capabilities: Capabilities, private val maxTokens: Int?, private val effort: String?,
    private val thinkingTypes: List<String>?, private val endpoint: String,
) {
    // What this service has refused before.
    @Volatile var withSingleCallField = true
    @Volatile var withThoughts = true
    private val thinkingOff = effort == "none" && thinkingTypes != null && "disabled" in thinkingTypes

    private fun offers(type: String) = thinkingTypes == null || type in thinkingTypes

    fun body(talk: Talk, stream: Boolean): JsonObject = buildJsonObject {
        put("model", model)
        put("max_tokens", maxTokens ?: ReplyRoom.of(capabilities))
        if (stream) put("stream", true)
        talk.systemText().takeIf { it.isNotEmpty() }?.let { put("system", JsonArray(listOf(withCacheMark(text(it))))) }
        if (talk.tools.isNotEmpty()) {
            val tools = talk.tools.map { tool -> buildJsonObject { put("name", tool.name); put("description", tool.description); put("input_schema", tool.schema()) } }
            put("tools", JsonArray(tools.dropLast(1) + withCacheMark(tools.last())))
            if (talk.oneCall && withSingleCallField) putJsonObject("tool_choice") { put("type", "auto"); put("disable_parallel_tool_use", true) }
        }
        put("messages", messages(talk))
        if (thinkingOff) putJsonObject("thinking") { put("type", "disabled") }
        if (effort != null && effort != "none" && offers("adaptive")) {
            putJsonObject("thinking") { put("type", "adaptive"); put("display", "summarized") }
            putJsonObject("output_config") { put("effort", effort) }
        }
    }

    private class Turn(val role: String, val blocks: MutableList<JsonObject> = ArrayList())

    /** The service wants the two sides to take turns, so neighbours of one side become one message. */
    private fun messages(talk: Talk): JsonArray {
        val turns = ArrayList<Turn>()
        var mark: Pair<Turn, Int>? = null
        for ((index, message) in talk.messages.withIndex()) {
            if (message.role == Role.System) continue
            val role = if (message.role == Role.Assistant) "assistant" else "user"
            val blocks = if (message.role == Role.Assistant) assistant(message) else user(talk, message)
            if (blocks.isEmpty()) continue
            val turn = turns.lastOrNull()?.takeIf { it.role == role } ?: Turn(role).also { turns += it }
            turn.blocks += blocks
            if (role == "user" && index < talk.tail) mark = turn to turn.blocks.lastIndex
        }
        mark?.let { (turn, at) -> turn.blocks[at] = withCacheMark(turn.blocks[at]) }
        return JsonArray(turns.map { buildJsonObject { put("role", it.role); put("content", JsonArray(it.blocks)) } })
    }

    private fun user(talk: Talk, message: Message): List<JsonObject> = message.results().map {
        buildJsonObject { put("type", "tool_result"); put("tool_use_id", it.callId); put("content", it.content); put("is_error", it.isError) }
    } + talk.content(message).mapNotNull { part ->
        when (part) {
            is Part.Image -> buildJsonObject {
                put("type", "image")
                putJsonObject("source") { put("type", "base64"); put("media_type", part.mime); put("data", part.pngBase64) }
            }
            is Part.Text -> textOrNull(part.text)
            else -> null
        }
    }

    private fun assistant(message: Message): List<JsonObject> {
        val thoughts = if (withThoughts && !thinkingOff) message.thinking().mapNotNull { SignedThought.block(it, endpoint) } else emptyList()
        return thoughts + message.parts.mapNotNull { part ->
            when (part) {
                is Part.Text -> textOrNull(part.text)
                is Part.ToolCall -> buildJsonObject { put("type", "tool_use"); put("id", part.id); put("name", part.name); put("input", part.arguments()) }
                else -> null
            }
        }
    }

    /** The service refuses a request with a blank text in it. */
    private fun textOrNull(text: String) = if (text.isBlank()) null else text(text)
    private fun text(text: String) = buildJsonObject { put("type", "text"); put("text", text) }

    fun sendsThoughts(body: JsonObject): Boolean = body.objects("messages").any { message -> message.objects("content").any { it.str("type") in THOUGHTS } }

    private companion object {
        val THOUGHTS = setOf("thinking", "redacted_thinking")
    }
}
