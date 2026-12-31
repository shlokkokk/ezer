package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** The body of a generateContent request. */
internal class GeminiRequest(private val capabilities: Capabilities, private val maxOutputTokens: Int?, private val effort: String?) {
    fun body(talk: Talk): JsonObject = buildJsonObject {
        talk.systemText().takeIf { it.isNotEmpty() }?.let { put("systemInstruction", buildJsonObject { put("parts", JsonArray(listOf(text(it)))) }) }
        if (talk.tools.isNotEmpty()) putJsonArray("tools") {
            addJsonObject {
                putJsonArray("functionDeclarations") {
                    for (tool in talk.tools) addJsonObject {
                        put("name", tool.name)
                        put("description", tool.description)
                        GeminiSchema.parameters(tool.schema())?.let { put("parameters", it) }
                    }
                }
            }
        }
        put("contents", contents(talk))
        val config = buildJsonObject {
            (maxOutputTokens ?: OutputLimit.known(capabilities))?.let { put("maxOutputTokens", it) }
            when (effort) {
                null -> Unit
                "none" -> putJsonObject("thinkingConfig") { put("thinkingBudget", 0) }
                else -> putJsonObject("thinkingConfig") { put("includeThoughts", true); put("thinkingLevel", effort.uppercase()) }
            }
        }
        if (config.isNotEmpty()) put("generationConfig", config)
    }

    private fun contents(talk: Talk): JsonArray {
        val names = talk.messages.flatMap { it.calls() }.associate { it.id to it.name }
        val turns = ArrayList<Pair<String, MutableList<JsonObject>>>()
        for (message in talk.messages) {
            val role = when (message.role) {
                Role.System -> continue
                Role.Assistant -> "model"
                else -> "user"
            }
            val parts = if (role == "model") said(message) else results(message, names) + talk.content(message).map(::part)
            if (parts.isEmpty()) continue
            if (turns.lastOrNull()?.first == role) turns.last().second += parts else turns += role to parts.toMutableList()
        }
        return JsonArray(turns.map { (role, parts) -> buildJsonObject { put("role", role); put("parts", JsonArray(parts)) } })
    }

    private fun results(message: Message, names: Map<String, String>) = message.results().map { result ->
        buildJsonObject {
            putJsonObject("functionResponse") {
                put("name", names[result.callId] ?: result.callId)
                putJsonObject("response") { put("content", result.content); if (result.isError) put("is_error", true) }
            }
        }
    }

    private fun said(message: Message): List<JsonObject> {
        var first = true
        return message.parts.mapNotNull { part ->
            when (part) {
                is Part.Text -> part.text.takeIf { it.isNotEmpty() }?.let(::text)
                is Part.ToolCall -> buildJsonObject {
                    // The first call needs a signature. Calls that another model made have none, and this word is accepted instead.
                    (ownSignature(part.opaque) ?: UNSIGNED.takeIf { first })?.let { put("thoughtSignature", it) }
                    first = false
                    putJsonObject("functionCall") { put("name", part.name); put("args", part.arguments()) }
                }
                else -> null
            }
        }
    }

    private fun part(part: Part): JsonObject = when (part) {
        is Part.Image -> buildJsonObject { putJsonObject("inlineData") { put("mimeType", part.mime); put("data", part.pngBase64) } }
        else -> text((part as Part.Text).text)
    }

    private fun text(text: String) = buildJsonObject { put("text", text) }

    /** A signature is Base64. JSON is the private data of another adapter. */
    private fun ownSignature(opaque: String?): String? = opaque?.takeIf { it.isNotEmpty() && it[0] != '[' && it[0] != '{' }

    private companion object {
        const val UNSIGNED = "skip_thought_signature_validator"
    }
}
