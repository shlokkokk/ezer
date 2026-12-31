package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.engine.net.scalar
import com.shlok.ezer.core.engine.net.str
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The JSON-RPC messages that go over a link. */
internal object RpcMessages {
    val NOTHING = JsonObject(emptyMap())
    private const val MAX_NESTING = 256
    private const val MAX_ERROR_CHARS = 4_000
    private const val METHOD_NOT_FOUND = -32601

    fun request(id: Long, method: String, params: JsonObject): String = message {
        put("id", JsonPrimitive(id)); put("method", JsonPrimitive(method)); put("params", params)
    }

    fun notice(method: String, params: JsonObject = NOTHING): String = message {
        put("method", JsonPrimitive(method)); put("params", params)
    }

    /** What a question of the server gets: `ping` is answered, everything else is something this client cannot do. */
    fun replyTo(question: JsonObject): String? {
        val id = (question["id"] as? JsonPrimitive)?.takeIf { it !is JsonNull } ?: return null
        return message {
            put("id", id)
            if (question.str("method") == "ping") put("result", NOTHING)
            else put("error", buildJsonObject { put("code", METHOD_NOT_FOUND); put("message", "Method not found") })
        }
    }

    private fun message(fill: MutableMap<String, JsonElement>.() -> Unit): String =
        JsonObject(linkedMapOf<String, JsonElement>("jsonrpc" to JsonPrimitive("2.0")).apply(fill)).toString()

    /** One message or a batch. Anything else gives an empty list. */
    fun read(text: String): List<JsonObject> {
        if (tooDeep(text)) return emptyList()
        return when (val json = try { Json.parseToJsonElement(text) } catch (e: SerializationException) { null }) {
            is JsonObject -> listOf(json)
            is JsonArray -> json.filterIsInstance<JsonObject>()
            else -> emptyList()
        }
    }

    /** Deep nesting makes every later walk through the message run out of stack. */
    private fun tooDeep(text: String): Boolean {
        var depth = 0
        var quoted = false
        var at = 0
        while (at < text.length) {
            when (text[at]) {
                '\\' -> if (quoted) at++
                '"' -> quoted = !quoted
                '{', '[' -> if (!quoted && ++depth > MAX_NESTING) return true
                '}', ']' -> if (!quoted) depth--
            }
            at++
        }
        return false
    }

    fun isQuestion(message: JsonObject): Boolean = "method" in message

    fun answers(message: JsonObject, id: Long): Boolean = answeredId(message) == id.toString()

    /** Null for whatever is no answer. A server may send questions of its own with an id that we use too. */
    fun answeredId(message: JsonObject): String? =
        if (isQuestion(message) || ("result" !in message && "error" !in message)) null else message.scalar("id")

    fun result(message: JsonObject, method: String): JsonObject {
        val error = message["error"]?.takeIf { it !is JsonNull }
        if (error != null) {
            val said = (error as? JsonObject)?.scalar("message")?.take(MAX_ERROR_CHARS) ?: "JSON-RPC error"
            throw McpClientException("MCP server rejected $method: $said")
        }
        return message["result"] as? JsonObject ?: throw McpAnswerLostException("MCP server returned no result for $method")
    }
}
