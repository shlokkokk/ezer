package com.shlok.ezer.core.engine.mcp

import com.shlok.ezer.core.engine.remote.HttpResponse
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Builds the answers: one JSON object each, never an event stream. */
internal class Replies(private val serverVersion: String, private val maxBytes: Int) {

    fun result(req: Checked, content: JsonObjectBuilder.() -> Unit): HttpResponse = send(200, req.id) {
        putJsonObject("result") {
            content()
            if (req.modern) {
                put("resultType", "complete")
                if (req.method in Protocol.CACHEABLE) { put("ttlMs", Protocol.CACHE_MS); put("cacheScope", "private") }
                putJsonObject("_meta") { put(Protocol.META_SERVER, serverInfo()) }
            }
        }
    }

    /** Too large for the way through the relay: first without the second copy of the same content, then not at all. */
    fun tool(req: Checked, answer: ToolAnswer): HttpResponse =
        tool(req, answer, answer.structured).takeIf(::fits)
            ?: tool(req, answer, null).takeIf(::fits)
            ?: toolError(req, "The answer is too large to send. Ezer has done its part; ask the user to look at it on the phone.")

    fun toolError(req: Checked, message: String): HttpResponse = result(req) {
        putJsonArray("content") { addJsonObject { put("type", "text"); put("text", message) } }
        put("isError", true)
    }

    private fun tool(req: Checked, answer: ToolAnswer, structured: JsonObject?) = result(req) {
        putJsonArray("content") {
            addJsonObject { put("type", "text"); put("text", answer.text) }
            answer.picture?.let { addJsonObject { put("type", "image"); put("mimeType", it.mime); put("data", it.base64) } }
        }
        structured?.let { put("structuredContent", it) }
        put("isError", false)
    }

    private fun fits(response: HttpResponse) = response.body.size <= maxBytes

    fun serverInfo() = buildJsonObject { put("name", "ezer"); put("title", "Ezer"); put("version", serverVersion) }

    companion object {
        fun problem(p: RpcProblem, id: JsonPrimitive?): HttpResponse = send(p.status, id, p.headers) {
            putJsonObject("error") {
                put("code", p.code)
                put("message", p.message)
                p.data?.let { put("data", it) }
            }
        }

        private fun send(status: Int, id: JsonPrimitive?, headers: Map<String, String> = emptyMap(), content: JsonObjectBuilder.() -> Unit) =
            HttpResponse(status, headers + ("Content-Type" to "application/json"), buildJsonObject {
                put("jsonrpc", "2.0")
                id?.let { put("id", it) }
                content()
            }.toString().toByteArray(Charsets.UTF_8))
    }
}
