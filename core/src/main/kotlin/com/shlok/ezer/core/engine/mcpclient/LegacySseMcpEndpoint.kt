package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.engine.net.awaitBody
import com.shlok.ezer.core.engine.net.newCallSentOnce
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Legacy HTTP + SSE MCP endpoint ("2024-11-05").
 * Validates endpoint URL (same host, http/https, no https->http downgrade, no userinfo),
 * registers waiter before POST, and uses send-once for POST requests.
 */
class LegacySseMcpEndpoint private constructor(
    override val serverId: String,
    private val sseUrl: HttpUrl,
    http: OkHttpClient,
    private val staticHeaders: Map<String, String>,
    private val headerSource: (suspend () -> Map<String, String>)?,
    private val timeoutSec: Int,
) : McpRpcEndpoint {

    private val streamHttp = http.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .build()

    private val postHttp = http.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
        .readTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
        .writeTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
        .build()

    private val nextId = AtomicLong(1L)
    private val closed = AtomicBoolean(false)
    private val endpointDeferred = CompletableDeferred<String>()
    private val waiters = ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>()
    @Volatile private var streamCall: Call? = null
    @Volatile private var postUrl: String? = null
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

    private suspend fun startStream() {
        val headers = resolveHeaders()
        val reqBuilder = Request.Builder().url(sseUrl).header("Accept", "text/event-stream").get()
        for ((k, v) in headers) {
            if (k.lowercase() == "accept") continue
            reqBuilder.header(k, v)
        }
        val call = streamHttp.newCall(reqBuilder.build())
        streamCall = call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                failAll(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use { resp ->
                        if (!resp.isSuccessful) {
                            failAll(McpClientException("MCP SSE HTTP ${resp.code}"))
                            return
                        }
                        val reader = BufferedReader(InputStreamReader(resp.body!!.byteStream(), StandardCharsets.UTF_8))
                        var eventName = ""
                        val dataBuf = StringBuilder()
                        while (!closed.get()) {
                            val line = McpRpcSupport.readLineLimited(reader, McpRpcSupport.MAX_STDIO_LINE_CHARS) ?: break
                            if (line.isEmpty()) {
                                if (dataBuf.isNotEmpty()) {
                                    handleEvent(eventName, dataBuf.toString().trim())
                                    dataBuf.setLength(0)
                                    eventName = ""
                                }
                                continue
                            }
                            if (line.startsWith(":")) continue
                            when {
                                line.startsWith("event:") -> eventName = line.substring(6).trim()
                                line.startsWith("data:") -> {
                                    if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                                    dataBuf.append(line.substring(5).trimStart())
                                }
                            }
                        }
                    }
                } catch (e: Throwable) {
                    failAll(e)
                } finally {
                    failAll(McpSessionLostException("MCP SSE stream closed"))
                }
            }
        })
        val waitMs = minOf(timeoutSec, 15) * 1000L
        val resolved = withTimeoutOrNull(waitMs) { endpointDeferred.await() }
            ?: throw McpClientException("Timed out waiting for MCP SSE endpoint event")
        postUrl = resolved
    }

    private fun handleEvent(eventName: String, data: String) {
        if (eventName == "endpoint") {
            if (!endpointDeferred.isCompleted) {
                val target = validateEndpointUrl(sseUrl, data)
                if (target != null) endpointDeferred.complete(target.toString())
            }
            return
        }
        val obj = runCatching { McpRpcSupport.json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return
        for ((id, waiter) in waiters) {
            if (McpRpcSupport.matchesId(obj, id)) {
                waiters.remove(id)?.complete(obj)
                break
            }
        }
    }

    override suspend fun call(name: String, arguments: JsonObject): McpResult {
        if (toolList.none { it.name == name }) return McpResult("unknown MCP tool: $name", isError = true)
        return try {
            McpRpcSupport.parseToolResult(rpc("tools/call", buildJsonObject {
                put("name", name)
                put("arguments", arguments)
            }))
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            McpResult(e.message ?: "MCP tools/call failed", isError = true)
        }
    }

    override suspend fun readResource(uri: String): McpResult = try {
        McpRpcSupport.parseToolResult(rpc("resources/read", buildJsonObject { put("uri", uri) }))
    } catch (c: CancellationException) {
        throw c
    } catch (e: Exception) {
        McpResult(e.message ?: "MCP resource read failed", isError = true)
    }

    override suspend fun getPrompt(name: String, arguments: JsonObject): McpResult = try {
        McpRpcSupport.parseToolResult(rpc("prompts/get", buildJsonObject {
            put("name", name)
            put("arguments", arguments)
        }))
    } catch (c: CancellationException) {
        throw c
    } catch (e: Exception) {
        McpResult(e.message ?: "MCP prompt failed", isError = true)
    }

    override suspend fun rpc(method: String, params: JsonObject): JsonObject = withContext(Dispatchers.IO) {
        if (closed.get()) throw McpSessionLostException("MCP SSE endpoint closed")
        val target = postUrl ?: throw McpSessionLostException("MCP SSE endpoint not initialized")
        val id = nextId.getAndIncrement()
        val waiter = CompletableDeferred<JsonObject>()
        // Register waiter BEFORE sending POST so fast SSE responses are never missed.
        waiters[id] = waiter
        try {
            val payload = McpRpcSupport.buildRequest(id, method, params).toString()
            val headers = resolveHeaders()
            val reqBuilder = Request.Builder()
                .url(target)
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .header("Content-Type", "application/json")
            for ((k, v) in headers) {
                if (k.lowercase() == "content-type") continue
                reqBuilder.header(k, v)
            }
            postHttp.newCallSentOnce(reqBuilder.build()).awaitBody(timeoutSec) { resp ->
                if (resp.code == 404) throw McpSessionLostException("MCP SSE POST returned 404")
                if (resp.code !in 200..299) throw McpClientException("MCP SSE POST HTTP ${resp.code}")
                resp.body?.close()
            }
            val respObj = withTimeoutOrNull(timeoutSec * 1000L) { waiter.await() }
                ?: throw IOException("MCP SSE timeout waiting for $method; action may have run")
            McpRpcSupport.unwrapResponse(respObj, method)
        } finally {
            waiters.remove(id)
        }
    }

    private suspend fun sendNotification(method: String) {
        val target = postUrl ?: return
        val payload = McpRpcSupport.buildRequest(null, method).toString()
        val headers = resolveHeaders()
        val reqBuilder = Request.Builder()
            .url(target)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")
        for ((k, v) in headers) {
            if (k.lowercase() == "content-type") continue
            reqBuilder.header(k, v)
        }
        try {
            postHttp.newCallSentOnce(reqBuilder.build()).awaitBody(timeoutSec) { it.body?.close() }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
        }
    }

    private suspend fun resolveHeaders(): Map<String, String> =
        if (headerSource != null) staticHeaders + headerSource.invoke() else staticHeaders

    private suspend fun initialize(clientName: String, clientVersion: String, protocolVersion: String) {
        val initRes = rpc(
            "initialize",
            buildJsonObject {
                put("protocolVersion", protocolVersion)
                put("capabilities", buildJsonObject {})
                put("clientInfo", buildJsonObject { put("name", clientName); put("version", clientVersion) })
            },
        )
        serverNameValue = (initRes["serverInfo"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull
        instructionsValue = initRes["instructions"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val caps = initRes["capabilities"] as? JsonObject
        sendNotification("notifications/initialized")
        toolList = McpRpcSupport.fetchAllPages(::rpc, "tools/list", "tools").mapNotNull { McpRpcSupport.parseTool(it) }
        if (caps?.containsKey("resources") == true) {
            resourceList = try {
                McpRpcSupport.fetchAllPages(::rpc, "resources/list", "resources").mapNotNull { McpRpcSupport.parseResource(it) }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                emptyList()
            }
        }
        if (caps?.containsKey("prompts") == true) {
            promptList = try {
                McpRpcSupport.fetchAllPages(::rpc, "prompts/list", "prompts").mapNotNull { McpRpcSupport.parsePrompt(it) }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    private fun failAll(t: Throwable) {
        closed.set(true)
        if (!endpointDeferred.isCompleted) endpointDeferred.completeExceptionally(t)
        val err = if (t is McpSessionLostException) t else McpSessionLostException(t.message ?: "MCP SSE failed")
        val iter = waiters.entries.iterator()
        while (iter.hasNext()) {
            val e = iter.next()
            iter.remove()
            e.value.completeExceptionally(err)
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            streamCall?.cancel()
            failAll(McpSessionLostException("MCP SSE closed"))
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        internal fun validateEndpointUrl(base: HttpUrl, raw: String): HttpUrl? {
            val resolved = base.resolve(raw.trim()) ?: return null
            if (resolved.scheme != "http" && resolved.scheme != "https") return null
            if (base.scheme == "https" && resolved.scheme != "https") return null
            if (!resolved.host.equals(base.host, ignoreCase = true)) return null
            if (resolved.username.isNotEmpty() || resolved.password.isNotEmpty()) return null
            return resolved
        }

        suspend fun connect(
            serverId: String,
            url: String,
            http: OkHttpClient = OkHttpClient(),
            headers: Map<String, String> = emptyMap(),
            timeoutSec: Int = 60,
            clientName: String = "Ezer",
            clientVersion: String = "1",
            protocolVersion: String = "2024-11-05",
            headerSource: (suspend () -> Map<String, String>)? = null,
        ): Result<LegacySseMcpEndpoint> {
            if (timeoutSec !in 1..600) {
                return Result.failure(IllegalArgumentException("timeoutSec must be between 1 and 600"))
            }
            val parsed = url.toHttpUrlOrNull()
                ?: return Result.failure(IllegalArgumentException("Invalid MCP SSE URL"))
            val ep = LegacySseMcpEndpoint(serverId, parsed, http, headers, headerSource, timeoutSec)
            return try {
                ep.startStream()
                ep.initialize(clientName, clientVersion, protocolVersion)
                Result.success(ep)
            } catch (c: CancellationException) {
                ep.close()
                throw c
            } catch (e: Exception) {
                ep.close()
                Result.failure(e)
            }
        }
    }
}
