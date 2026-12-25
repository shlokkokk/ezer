package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.OpenAiServiceTier
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Encrypted thoughts. They travel with the first tool call of a reply, in [Part.ToolCall.opaque]. */
internal object EncryptedThoughts {
    fun write(items: List<JsonObject>): String = JsonArray(items.map { JsonObject(it - "id" - "status") }).toString()

    /** Nothing when the private data comes from another adapter. */
    fun read(opaque: String?): List<JsonObject> {
        if (opaque == null || !opaque.startsWith("[")) return emptyList()
        val items = try { Json.parseToJsonElement(opaque) as? JsonArray } catch (e: IllegalArgumentException) { null }
        return items.orEmpty().filterIsInstance<JsonObject>().filter(::isOne)
    }

    fun isOne(item: JsonObject) = item.str("type") == "reasoning" && item.str("encrypted_content") != null
}

/** The body of a request to the Responses API. */
internal class ResponsesRequest(
    private val model: String, private val capabilities: Capabilities, private val effort: String?, private val tier: OpenAiServiceTier?, private val chatGptPlan: Boolean,
) {
    // What this service has refused before.
    @Volatile var withInclude = true
    @Volatile var withParallelField = true

    fun body(talk: Talk): JsonObject = buildJsonObject {
        put("model", model)
        if (talk.system.isNotEmpty()) put("instructions", talk.system)
        put("input", JsonArray(talk.messages.flatMap { items(talk, it) }))
        if (talk.tools.isNotEmpty()) {
            putJsonArray("tools") {
                for (tool in talk.tools) addJsonObject {
                    put("type", "function"); put("name", tool.name); put("description", tool.description); put("parameters", tool.schema()); put("strict", false)
                }
            }
            if (talk.oneCall && withParallelField) put("parallel_tool_calls", false)
        }
        // Nothing of the conversation stays on the server.
        put("store", false)
        put("stream", true)
        if (!chatGptPlan) OutputLimit.known(capabilities)?.let { put("max_output_tokens", it) }
        effort?.let { putJsonObject("reasoning") { put("effort", it) } }
        tier?.let { put("service_tier", it.requestValue) }
        if (withInclude) put("include", JsonArray(listOf(JsonPrimitive("reasoning.encrypted_content"))))
    }

    private fun items(talk: Talk, message: Message): List<JsonObject> = when (message.role) {
        Role.System -> message("developer", talk.content(message).filterIsInstance<Part.Text>().map(::part))
        Role.Assistant -> message.calls().flatMap { EncryptedThoughts.read(it.opaque) } +
            message("assistant", listOf(message.plainText()).filter { it.isNotEmpty() }.map { text("output_text", it) }) +
            message.calls().map { buildJsonObject { put("type", "function_call"); put("call_id", it.id); put("name", it.name); put("arguments", it.argumentsText()) } }
        Role.User, Role.Tool ->
            message.results().map { buildJsonObject { put("type", "function_call_output"); put("call_id", it.callId); put("output", it.content) } } +
                message("user", talk.content(message).map(::part))
    }

    private fun message(role: String, content: List<JsonObject>): List<JsonObject> =
        if (content.isEmpty()) emptyList() else listOf(buildJsonObject { put("type", "message"); put("role", role); put("content", JsonArray(content)) })

    private fun part(part: Part): JsonObject = when (part) {
        is Part.Image -> buildJsonObject { put("type", "input_image"); put("image_url", "data:${part.mime};base64,${part.pngBase64}") }
        else -> text("input_text", (part as Part.Text).text)
    }

    private fun text(type: String, text: String) = buildJsonObject { put("type", type); put("text", text) }
}
