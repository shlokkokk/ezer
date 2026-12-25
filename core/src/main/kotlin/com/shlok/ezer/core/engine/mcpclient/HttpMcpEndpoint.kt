package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.engine.net.awaitBody
import com.shlok.ezer.core.engine.net.newCallSentOnce
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * Streamable HTTP MCP endpoint ("2025-03-26").
 * Fixes F1 (send-once mutations, no OkHttp retries), F7 (16 MiB body cap),
 * reads SSE streams event-by-event, never follows redirects, and fetches fresh headers per request.
 */
class HttpMcpEndpoint private constructor(
    override val serverId: String,
    private val url: String,
    http: OkHttpClient,
    private val staticHeaders: Map<String, String>,
    private val headerSource: (suspend () -> Map<String, String>)?,
    private val timeoutSec: Int,
) : McpRpcEndpoint {

    private val sendOnceHttp = http.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
        .readTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
        .writeTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
        .build()

    private val nextId = AtomicLong(1L)
    private val closed = AtomicBoolean(false)
    @Volatile private var protocolVersion: String? = null
    @Volatile private var sessionId: String? = null
    @Volatile private var lastHeaders: Map<String, String> = staticHeaders
    @Volatile private var serverNameValue: String? = null
    @Volatile private var instructionsValue: String? = null
    @Volatile private var toolList: List<McpToolDescriptor> = emptyList()
    @Volatile private var resourceList: List<McpResourceDescriptor> = emptyList()
    @Volatile private var promptList: List<McpPromptDescriptor> = emptyList()

    override val alive: Boolean get() = !closed.get()
    override val serverName: String? get() = serverNameValue
    override val instructions: String? get() = instructionsValue

    override fun tools(): List<McpToolDescriptor> = toolList
    override fun resources(): List<McpResourceDescriptor> = resourceList
    override fun prompts(): List<McpPromptDescriptor> = promptList

    override suspend fun call(name: String, arguments: JsonObject): McpResult {
        if (toolList.none { it.name == name }) {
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
        } catch (e: InterruptedIOException) {
            McpResult("MCP tools/call timed out; the action may have run on the server, check first", isError = true)
        } catch (e: Exception) {
            McpResult(e.message ?: "MCP tools/call failed", isError = true)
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

    override suspend fun rpc(method: String, params: JsonObject): JsonObject = withContext(Dispatchers.IO) {
        if (closed.get()) throw McpSessionLostException("MCP endpoint closed")
        val id = nextId.getAndIncrement()
        val payload = McpRpcSupport.buildRequest(id, method, params).toString()
        val headers = resolveHeaders()
        val reqBuilder = Request.Builder()
            .url(url)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
        for ((k, v) in headers) {
            val lower = k.lowercase()
            if (lower in PROTECTED_HEADERS) continue
            reqBuilder.header(k, v)
        }
        protocolVersion?.let { reqBuilder.header("MCP-Protocol-Version", it) }
        sessionId?.let { reqBuilder.header("MCP-Session-Id", it) }

        val responseObj = sendOnceHttp.newCallSentOnce(reqBuilder.build()).awaitBody(timeoutSec) { resp ->
            val code = resp.code
            if (code in 300..399) {
                throw McpClientException("MCP server redirected (HTTP $code); redirects are not followed")
            }
            if (code == 404 && sessionId != null) {
                throw McpSessionLostException("MCP session expired (HTTP 404)")
            }
            if (code !in 200..299) {
                val snippet = resp.body?.byteStream()?.let {
                    runCatching { String(McpRpcSupport.readBytesLimited(it, 4096, "MCP error"), Charsets.UTF_8) }.getOrNull()
                }.orEmpty()
                throw McpClientException("MCP HTTP $code: ${snippet.take(200)}")
            }
            resp.header("Mcp-Session-Id")?.takeIf { it.isNotBlank() }?.let { sessionId = it }
            val ct = resp.header("Content-Type")?.lowercase().orEmpty()
            val bodyStream = resp.body?.byteStream() ?: throw IOException("Empty MCP response body")
            if (ct.contains("text/event-stream")) {
                McpRpcSupport.readSseForId(bodyStream, id)
            } else {
                val bytes = McpRpcSupport.readBytesLimited(bodyStream, McpRpcSupport.MAX_HTTP_BODY_BYTES, "MCP response")
                McpRpcSupport.json.parseToJsonElement(String(bytes, Charsets.UTF_8)).jsonObject
            }
        }
        McpRpcSupport.unwrapResponse(responseObj, method)
    }

    private suspend fun sendNotification(method: String) = withContext(Dispatchers.IO) {
        val payload = McpRpcSupport.buildRequest(null, method).toString()
        val headers = resolveHeaders()
        val reqBuilder = Request.Builder()
            .url(url)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
        for ((k, v) in headers) {
            if (k.lowercase() in PROTECTED_HEADERS) continue
            reqBuilder.header(k, v)
        }
        protocolVersion?.let { reqBuilder.header("MCP-Protocol-Version", it) }
        sessionId?.let { reqBuilder.header("MCP-Session-Id", it) }
        try {
            sendOnceHttp.newCallSentOnce(reqBuilder.build()).awaitBody(timeoutSec) { resp ->
                resp.body?.close()
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
        }
    }

    private suspend fun resolveHeaders(): Map<String, String> {
        val fresh = if (headerSource != null) {
            staticHeaders + headerSource.invoke()
        } else {
            staticHeaders
        }
        lastHeaders = fresh
        return fresh
    }

    private suspend fun initialize(clientName: String, clientVersion: String, reqProtocolVersion: String) {
        val initRes = rpc(
            "initialize",
            buildJsonObject {
                put("protocolVersion", reqProtocolVersion)
                put("capabilities", buildJsonObject {})
                put(
                    "clientInfo",
                    buildJsonObject {
                        put("name", clientName)
                        put("version", clientVersion)
                    },
                )
            },
        )
        protocolVersion = initRes["protocolVersion"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: reqProtocolVersion
        serverNameValue = (initRes["serverInfo"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull
        instructionsValue = initRes["instructions"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val caps = initRes["capabilities"] as? JsonObject

        sendNotification("notifications/initialized")

        toolList = McpRpcSupport.fetchAllPages(::rpc, "tools/list", "tools")
            .mapNotNull { McpRpcSupport.parseTool(it) }

        if (caps?.containsKey("resources") == true) {
            resourceList = try {
                McpRpcSupport.fetchAllPages(::rpc, "resources/list", "resources")
                    .mapNotNull { McpRpcSupport.parseResource(it) }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                emptyList()
            }
        }
        if (caps?.containsKey("prompts") == true) {
            promptList = try {
                McpRpcSupport.fetchAllPages(::rpc, "prompts/list", "prompts")
                    .mapNotNull { McpRpcSupport.parsePrompt(it) }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val sid = sessionId ?: return
        val headers = lastHeaders
        val pv = protocolVersion
        thread(start = true, isDaemon = true, name = "mcp-http-close") {
            val reqBuilder = Request.Builder().url(url).delete().header("MCP-Session-Id", sid)
            for ((k, v) in headers) {
                if (k.lowercase() in PROTECTED_HEADERS) continue
                reqBuilder.header(k, v)
            }
            pv?.let { reqBuilder.header("MCP-Protocol-Version", it) }
            try {
                sendOnceHttp.newCall(reqBuilder.build()).execute().close()
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val PROTECTED_HEADERS = setOf("content-type", "accept", "mcp-session-id", "mcp-protocol-version")

        suspend fun connect(
            serverId: String,
            url: String,
            http: OkHttpClient = OkHttpClient(),
            headers: Map<String, String> = emptyMap(),
            timeoutSec: Int = 60,
            clientName: String = "Ezer",
            clientVersion: String = "1",
            protocolVersion: String = "2025-03-26",
            headerSource: (suspend () -> Map<String, String>)? = null,
        ): Result<HttpMcpEndpoint> {
            if (timeoutSec !in 1..600) {
                return Result.failure(IllegalArgumentException("timeoutSec must be between 1 and 600"))
            }
            return try {
                val ep = HttpMcpEndpoint(serverId, url, http, headers, headerSource, timeoutSec)
                ep.initialize(clientName, clientVersion, protocolVersion)
                Result.success(ep)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
}
