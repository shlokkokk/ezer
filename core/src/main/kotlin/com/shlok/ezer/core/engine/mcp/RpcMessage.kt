package com.shlok.ezer.core.engine.mcp

import com.shlok.ezer.core.engine.remote.HttpRequest
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One JSON-RPC message out of one HTTP request. */
internal sealed interface RpcMessage {
    /** The client answers something. We never ask, so there is nothing to do. */
    data object Reply : RpcMessage
    class Notification(val method: String, val params: JsonObject?) : RpcMessage
    class Request(val id: JsonPrimitive, val method: String, val params: JsonElement?) : RpcMessage

    companion object {
        /** An id comes back in the answer, so it must not eat up the room for it. */
        private const val MAX_ID = 4096

        fun read(req: HttpRequest): RpcMessage {
            checkHttp(req)
            val root = parse(String(req.body, Charsets.UTF_8))
            if (root is JsonArray) throw invalid("Batches are not supported")
            if (root !is JsonObject || root["jsonrpc"].text() != "2.0") throw invalid("Not a JSON-RPC 2.0 message")
            val method = root["method"].text()
                ?: if ("result" in root || "error" in root) return Reply else throw invalid("Missing method")
            val id = root["id"] ?: return Notification(method, root["params"] as? JsonObject)
            if (id !is JsonPrimitive || !(id.isString || id.isNumber()) || id.content.length > MAX_ID)
                throw invalid("id must be a string or a number")
            return Request(id, method, root["params"])
        }

        private fun checkHttp(req: HttpRequest) {
            if (req.method != "POST")
                throw RpcProblem(405, Protocol.INVALID_REQUEST, "Only POST is supported on this endpoint", headers = mapOf("Allow" to "POST"))
            if (req.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase() != "application/json")
                throw RpcProblem(415, Protocol.INVALID_REQUEST, "Content-Type must be application/json")
            val accept = req.header("Accept")?.lowercase() ?: return
            if (ACCEPTED.none { it in accept })
                throw RpcProblem(406, Protocol.INVALID_REQUEST, "Accept must allow application/json")
        }

        private val ACCEPTED = listOf("application/json", "*/*", "application/*", "text/event-stream")

        private fun parse(body: String): JsonElement = try {
            Json.parseToJsonElement(body)
        } catch (_: SerializationException) {
            throw RpcProblem(400, Protocol.PARSE_ERROR, "Parse error")
        } catch (_: StackOverflowError) {
            throw RpcProblem(400, Protocol.PARSE_ERROR, "Parse error")
        }

        private fun invalid(message: String) = RpcProblem(400, Protocol.INVALID_REQUEST, message)
    }
}

private val JSON_NUMBER = Regex("""-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?""")

/** The parser also takes words like `NaN` or `1f` for numbers. JSON does not. */
internal fun JsonPrimitive.isNumber() = !isString && JSON_NUMBER.matches(content)

/** The text of a JSON string, null for anything else. */
internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** Missing and null are the same for us. */
internal fun JsonObject.given(key: String): JsonElement? = this[key].takeUnless { it == null || it is JsonNull }

/** Text of the other side inside our own messages. */
internal fun quoted(text: String): String = if (text.length <= 200) text else text.take(200) + "…"
