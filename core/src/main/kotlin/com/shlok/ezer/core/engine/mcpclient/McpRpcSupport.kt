package com.shlok.ezer.core.engine.mcpclient

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean

internal object McpRpcSupport {
    const val MAX_HTTP_BODY_BYTES = 16L * 1024L * 1024L
    const val MAX_OAUTH_BODY_BYTES = 1L * 1024L * 1024L
    const val MAX_STDIO_LINE_CHARS = 4 * 1024 * 1024
    const val MAX_PAGES = 20

    val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun buildRequest(id: Long?, method: String, params: JsonObject = buildJsonObject {}): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        if (id != null) put("id", id)
        put("method", method)
        put("params", params)
    }

    fun matchesId(obj: JsonObject, expectedId: Long): Boolean {
        val el = obj["id"] as? JsonPrimitive ?: return false
        val matches = el.longOrNull == expectedId || el.contentOrNull == expectedId.toString()
        if (!matches) return false
        if (obj.containsKey("method")) return false
        return obj.containsKey("result") || obj.containsKey("error")
    }

    fun unwrapResponse(obj: JsonObject, method: String): JsonObject {
        val err = obj["error"]
        if (err != null) {
            val msg = (err as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull
                ?: err.toString().take(300)
            val code = (err as? JsonObject)?.get("code")?.jsonPrimitive?.intOrNull
            throw McpClientException("MCP error on $method${code?.let { " ($it)" }.orEmpty()}: $msg")
        }
        return (obj["result"] as? JsonObject) ?: buildJsonObject {}
    }

    fun readBytesLimited(input: InputStream, maxBytes: Long, label: String): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) {
                throw IOException("$label exceeds max size ($maxBytes bytes)")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /**
     * Reads an SSE response stream event by event and returns immediately when a JSON-RPC
     * response matching [expectedId] arrives, even if the server keeps the stream open.
     */
    fun readSseForId(input: InputStream, expectedId: Long, maxBytes: Long = MAX_HTTP_BODY_BYTES): JsonObject {
        val reader = BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8))
        val dataBuf = StringBuilder()
        var bytesRead = 0L
        while (true) {
            val line = readLineLimited(reader, MAX_STDIO_LINE_CHARS) ?: break
            bytesRead += line.length + 1
            if (bytesRead > maxBytes) {
                throw IOException("MCP SSE response exceeds max size ($maxBytes bytes)")
            }
            if (line.isEmpty()) {
                if (dataBuf.isNotEmpty()) {
                    val payload = dataBuf.toString().trim()
                    dataBuf.setLength(0)
                    val obj = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull()
                    if (obj != null && matchesId(obj, expectedId)) return obj
                }
                continue
            }
            if (line.startsWith(":")) continue
            if (line.startsWith("data:")) {
                if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                dataBuf.append(line.substring(5).trimStart())
            }
        }
        if (dataBuf.isNotEmpty()) {
            val obj = runCatching { json.parseToJsonElement(dataBuf.toString().trim()).jsonObject }.getOrNull()
            if (obj != null && matchesId(obj, expectedId)) return obj
        }
        throw McpSessionLostException("MCP SSE stream ended before response for id $expectedId")
    }

    fun readLineLimited(reader: BufferedReader, maxChars: Int): String? {
        val sb = StringBuilder()
        while (true) {
            val ch = reader.read()
            if (ch < 0) return if (sb.isEmpty()) null else sb.toString()
            if (ch == '\n'.code) {
                if (sb.isNotEmpty() && sb[sb.length - 1] == '\r') sb.setLength(sb.length - 1)
                return sb.toString()
            }
            if (sb.length >= maxChars) {
                throw IOException("MCP line exceeds max length ($maxChars chars)")
            }
            sb.append(ch.toChar())
        }
    }

    suspend fun fetchAllPages(
        rpc: suspend (String, JsonObject) -> JsonObject,
        method: String,
        listKey: String,
    ): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        var cursor: String? = null
        val seenCursors = mutableSetOf<String>()
        repeat(MAX_PAGES) {
            val params = if (cursor == null) buildJsonObject {} else buildJsonObject { put("cursor", cursor) }
            val result = rpc(method, params)
            val arr = result[listKey] as? JsonArray ?: return out
            for (el in arr) {
                if (el is JsonObject) out += el
            }
            val next = result["nextCursor"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            if (next == null || !seenCursors.add(next)) return out
            cursor = next
        }
        return out
    }

    fun parseTool(obj: JsonObject): McpToolDescriptor? {
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val desc = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val schema = (obj["inputSchema"] as? JsonObject) ?: buildJsonObject { put("type", "object") }
        val annObj = obj["annotations"] as? JsonObject
        val ann = if (annObj != null) {
            McpAnnotations(
                readOnlyHint = annObj["readOnlyHint"]?.jsonPrimitive?.booleanOrNull,
                destructiveHint = annObj["destructiveHint"]?.jsonPrimitive?.booleanOrNull,
                openWorldHint = annObj["openWorldHint"]?.jsonPrimitive?.booleanOrNull,
            )
        } else {
            McpAnnotations()
        }
        val cost = obj["estimatedCostUnits"]?.jsonPrimitive?.longOrNull ?: 0L
        return McpToolDescriptor(name, desc, schema, ann, cost)
    }

    fun parseResource(obj: JsonObject): McpResourceDescriptor? {
        val uri = obj["uri"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: uri
        val desc = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val mime = obj["mimeType"]?.jsonPrimitive?.contentOrNull
        return McpResourceDescriptor(uri, name, desc, mime)
    }

    fun parsePrompt(obj: JsonObject): McpPromptDescriptor? {
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val desc = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val args = (obj["arguments"] as? JsonArray)?.mapNotNull { el ->
            val ao = el as? JsonObject ?: return@mapNotNull null
            val an = ao["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            McpPromptArgument(
                name = an,
                description = ao["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                required = ao["required"]?.jsonPrimitive?.booleanOrNull == true,
            )
        }.orEmpty()
        return McpPromptDescriptor(name, desc, args)
    }

    fun parseToolResult(result: JsonObject): McpResult {
        val isError = result["isError"]?.jsonPrimitive?.booleanOrNull == true
        val costUnits = (result["_meta"] as? JsonObject)?.get("costUnits")?.jsonPrimitive?.longOrNull
            ?: result["costUnits"]?.jsonPrimitive?.longOrNull ?: 0L
        val parts = mutableListOf<String>()
        val attachments = mutableListOf<McpAttachment>()
        val contentArr = result["content"] as? JsonArray
        if (contentArr != null) {
            for (el in contentArr) {
                val item = el as? JsonObject ?: continue
                when (val type = item["type"]?.jsonPrimitive?.contentOrNull) {
                    "text" -> item["text"]?.jsonPrimitive?.contentOrNull?.let { parts += it }
                    "image", "audio" -> {
                        val mime = item["mimeType"]?.jsonPrimitive?.contentOrNull ?: "application/octet-stream"
                        val data = item["data"]?.jsonPrimitive?.contentOrNull
                        val decoded = data?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }
                        if (decoded != null) {
                            attachments += McpAttachment(type, mime, decoded)
                            parts += "[$type: $mime, attachment ${attachments.size}]"
                        } else {
                            parts += "[$type: $mime, invalid base64]"
                        }
                    }
                    "resource_link" -> {
                        val uri = item["uri"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        parts += "[resource_link: $uri]"
                    }
                    "resource" -> {
                        val res = item["resource"] as? JsonObject
                        res?.get("text")?.jsonPrimitive?.contentOrNull?.let { parts += it }
                    }
                }
            }
        }
        val text = if (parts.isNotEmpty()) {
            parts.joinToString("\n")
        } else {
            val structured: JsonElement? = result["structuredContent"]
            structured?.toString().orEmpty()
        }
        return McpResult(text = text, isError = isError, costUnits = costUnits, attachments = attachments)
    }
}

/**
 * Reconnecting wrapper around [McpRpcEndpoint].
 * Retries once ONLY when the server surely did not process the request (known-dead link before sending or 404 session lost).
 * Closes a newly opened endpoint if [close] was called during reconnect.
 */
class ResilientMcpEndpoint(
    first: McpRpcEndpoint,
    private val reconnect: suspend () -> McpRpcEndpoint,
) : McpRpcEndpoint {

    private val lock = Mutex()
    private val closed = AtomicBoolean(false)
    @Volatile private var current: McpRpcEndpoint = first

    private val fixedTools = first.tools()
    private val fixedResources = first.resources()
    private val fixedPrompts = first.prompts()
    override val serverId: String = first.serverId
    override val instructions: String? = first.instructions
    override val serverName: String? = first.serverName
    override val alive: Boolean get() = !closed.get() && current.alive

    override fun tools(): List<McpToolDescriptor> = fixedTools
    override fun resources(): List<McpResourceDescriptor> = fixedResources
    override fun prompts(): List<McpPromptDescriptor> = fixedPrompts

    override suspend fun call(name: String, arguments: JsonObject): McpResult {
        if (fixedTools.none { it.name == name }) {
            return McpResult("unknown MCP tool: $name", isError = true)
        }
        return try {
            val res = rpc("tools/call", buildJsonObject {
                put("name", name)
                put("arguments", arguments)
            })
            McpRpcSupport.parseToolResult(res)
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            McpResult(e.message ?: "MCP call failed", isError = true)
        }
    }

    override suspend fun readResource(uri: String): McpResult {
        return try {
            val res = rpc("resources/read", buildJsonObject { put("uri", uri) })
            McpRpcSupport.parseToolResult(res)
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            McpResult(e.message ?: "MCP resource read failed", isError = true)
        }
    }

    override suspend fun getPrompt(name: String, arguments: JsonObject): McpResult {
        return try {
            val res = rpc("prompts/get", buildJsonObject {
                put("name", name)
                put("arguments", arguments)
            })
            McpRpcSupport.parseToolResult(res)
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            McpResult(e.message ?: "MCP prompt failed", isError = true)
        }
    }

    override suspend fun rpc(method: String, params: JsonObject): JsonObject {
        if (closed.get()) throw McpSessionLostException("MCP endpoint closed")
        val ep = ensureAlive(current)
        return try {
            ep.rpc(method, params)
        } catch (c: CancellationException) {
            throw c
        } catch (e: McpSessionLostException) {
            // Reconnect and retry once ONLY when server returned 404 / session not processed.
            val fresh = replaceEndpoint(ep)
            fresh.rpc(method, params)
        }
    }

    private suspend fun ensureAlive(observed: McpRpcEndpoint): McpRpcEndpoint {
        if (observed.alive) return observed
        return replaceEndpoint(observed)
    }

    private suspend fun replaceEndpoint(stale: McpRpcEndpoint): McpRpcEndpoint = lock.withLock {
        if (closed.get()) throw McpSessionLostException("MCP endpoint closed")
        if (current !== stale && current.alive) return current
        val next = try {
            reconnect()
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            throw McpClientException("MCP server reconnect failed: ${e.message}", e)
        }
        if (closed.get()) {
            try { next.close() } catch (_: Exception) {}
            throw McpSessionLostException("MCP endpoint closed during reconnect")
        }
        try { stale.close() } catch (_: Exception) {}
        current = next
        next
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            try { current.close() } catch (_: Exception) {}
        }
    }
}
