package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.jsonObjectOrNull
import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.PromptCaching
import com.shlok.ezer.core.model.Role
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Where a model wrote its thoughts, and where it wants them back. Written into [Part.Thinking.opaque]. */
internal class ThoughtPlace(val endpoint: String, val via: String) {
    fun write(): String = buildJsonObject { put("endpoint", endpoint); put("via", via) }.toString()

    companion object {
        const val CONTENT = "reasoning_content"
        const val PLAIN = "reasoning"
        const val CHUNKS = "thinking_chunks"

        /** Null for the private data of another adapter. */
        fun read(opaque: String): ThoughtPlace? = Json.jsonObjectOrNull(opaque)?.let { ThoughtPlace(it.str("endpoint") ?: return null, it.str("via") ?: return null) }
    }
}

/** The body of an OpenAI-style chat request. The same input always gives the same bytes, services cache by them. */
internal class ChatRequest(
    private val model: String, private val capabilities: Capabilities, private val effort: String?,
    private val endpoint: String, private val declaredField: String?,
) {
    // What this service has refused before.
    @Volatile var withMaxTokens = true
    @Volatile var withParallelField = true
    @Volatile var withStreamOptions = true

    fun body(talk: Talk, stream: Boolean): JsonObject = buildJsonObject {
        put("model", model)
        if (withMaxTokens) OutputLimit.known(capabilities)?.let { put("max_tokens", it) }
        effort?.let { put("reasoning_effort", it) }
        put("messages", messages(talk))
        if (talk.tools.isNotEmpty()) {
            putJsonArray("tools") {
                for (tool in talk.tools) addJsonObject {
                    put("type", "function")
                    putJsonObject("function") { put("name", tool.name); put("description", tool.description); put("parameters", tool.schema()) }
                }
            }
            if (talk.oneCall && withParallelField) put("parallel_tool_calls", false)
        }
        put("stream", stream)
        if (stream && withStreamOptions) putJsonObject("stream_options") { put("include_usage", true) }
    }

    private fun messages(talk: Talk): JsonArray {
        val all = ArrayList<JsonObject>()
        if (talk.system.isNotEmpty()) all += plain("system", talk.system)
        for (message in talk.messages.subList(0, talk.tail)) write(talk, message, all)
        if (capabilities.promptCaching == PromptCaching.Explicit) {
            val top = 0.takeIf { talk.system.isNotEmpty() }
            val last = all.indices.lastOrNull { all[it].str("role") != "assistant" && canMark(all[it]) }
            for (at in setOfNotNull(top, last)) all[at] = marked(all[at])
        }
        for (message in talk.messages.subList(talk.tail, talk.messages.size)) write(talk, message, all)
        return JsonArray(all)
    }

    private fun write(talk: Talk, message: Message, to: MutableList<JsonObject>) {
        when (message.role) {
            Role.System -> to += plain("system", message.plainText())
            Role.Assistant -> to += assistant(talk, message)
            Role.User, Role.Tool -> {
                for (result in message.results()) to += buildJsonObject { put("role", "tool"); put("tool_call_id", result.callId); put("content", result.content) }
                val content = talk.content(message)
                if (content.any { it is Part.Image }) to += buildJsonObject { put("role", "user"); put("content", JsonArray(content.map(::block))) }
                else if (message.parts.any { it is Part.Text || it is Part.Image }) to += plain("user", message.parts.filter { it is Part.Text || it is Part.Image }.joinToString("\n") { (it as? Part.Text)?.text ?: Talk.NO_IMAGE })
            }
        }
    }

    private fun plain(role: String, text: String) = buildJsonObject { put("role", role); put("content", text) }

    private fun block(part: Part): JsonObject = when (part) {
        is Part.Image -> buildJsonObject { put("type", "image_url"); putJsonObject("image_url") { put("url", "data:${part.mime};base64,${part.pngBase64}") } }
        else -> textBlock((part as Part.Text).text)
    }

    private fun textBlock(text: String) = buildJsonObject { put("type", "text"); put("text", text) }

    private fun assistant(talk: Talk, message: Message): JsonObject = buildJsonObject {
        val calls = message.calls()
        val text = message.plainText()
        // Services that think in turns need their thoughts back while a tool is in use, and refuse them elsewhere.
        val thoughts = if (talk.tools.isEmpty()) emptyMap() else message.thinking().filter { it.text.isNotEmpty() || it.opaque != null }.groupBy(::fieldFor).mapValues { (_, all) -> all.joinToString("\n") { it.text } }
        put("role", "assistant")
        val chunks = thoughts[ThoughtPlace.CHUNKS]
        val content: JsonElement = when {
            chunks != null -> buildJsonArray {
                addJsonObject { put("type", "thinking"); put("thinking", JsonArray(listOf(textBlock(chunks)))) }
                if (text.isNotEmpty()) add(textBlock(text))
            }
            text.isEmpty() && calls.isNotEmpty() -> JsonNull
            else -> JsonPrimitive(text)
        }
        put("content", content)
        for ((field, thought) in thoughts) if (field != null && field != ThoughtPlace.CHUNKS) put(field, thought)
        if (calls.isNotEmpty()) putJsonArray("tool_calls") {
            for (call in calls) addJsonObject {
                put("id", call.id); put("type", "function")
                putJsonObject("function") { put("name", call.name); put("arguments", call.argumentsText()) }
            }
        }
    }

    private fun fieldFor(thought: Part.Thinking): String? {
        val opaque = thought.opaque ?: return declaredField
        return ThoughtPlace.read(opaque)?.takeIf { it.endpoint == endpoint }?.via
    }

    private fun canMark(message: JsonObject): Boolean = when (val content = message["content"]) {
        is JsonArray -> content.isNotEmpty()
        is JsonPrimitive -> content.content.isNotEmpty()
        else -> false
    }

    private fun marked(message: JsonObject): JsonObject {
        val content = message.getValue("content")
        val blocks = content as? JsonArray ?: JsonArray(listOf(textBlock((content as JsonPrimitive).content)))
        return JsonObject(message + ("content" to JsonArray(blocks.dropLast(1) + withCacheMark(blocks.last() as JsonObject))))
    }
}

internal fun withCacheMark(block: JsonObject) = JsonObject(block + ("cache_control" to buildJsonObject { put("type", "ephemeral") }))
