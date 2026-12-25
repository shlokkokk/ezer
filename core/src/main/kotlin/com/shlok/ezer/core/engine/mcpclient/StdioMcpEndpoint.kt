package com.shlok.ezer.core.engine.mcpclient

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
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * Stdio JSON-RPC MCP endpoint (one UTF-8 JSON message per line).
 * Discards non-JSON log lines, drains stderr so child processes never block,
 * caps lines at 4 MiB, and fails all waiting calls promptly on close.
 */
class StdioMcpEndpoint private constructor(
    override val serverId: String,
    private val process: McpStdioProcess,
    private val timeoutSec: Int,
) : McpRpcEndpoint {

    private val closed = AtomicBoolean(false)
    private val nextId = AtomicLong(1L)
    private val writeLock = Any()
    private val waiters = ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>()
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

    init {
        thread(start = true, isDaemon = true, name = "mcp-stdio-stdout-$serverId") {
            try {
                val reader = BufferedReader(InputStreamReader(process.stdout, StandardCharsets.UTF_8))
                while (!closed.get()) {
                    val line = McpRpcSupport.readLineLimited(reader, McpRpcSupport.MAX_STDIO_LINE_CHARS) ?: break
                    if (line.isBlank()) continue
                    val obj = runCatching { McpRpcSupport.json.parseToJsonElement(line).jsonObject }.getOrNull() ?: continue
                    for ((id, waiter) in waiters) {
                        if (McpRpcSupport.matchesId(obj, id)) {
                            waiters.remove(id)?.complete(obj)
                            break
                        }
                    }
                }
            } catch (t: Throwable) {
                failAll(t)
            } finally {
                failAll(McpSessionLostException("MCP stdio stdout closed"))
            }
        }
        thread(start = true, isDaemon = true, name = "mcp-stdio-stderr-$serverId") {
            try {
                val buf = ByteArray(8192)
                while (!closed.get()) {
                    val n = process.stderr.read(buf)
                    if (n < 0) break
                }
            } catch (_: Throwable) {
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
        if (closed.get()) throw McpSessionLostException("MCP stdio endpoint closed")
        val id = nextId.getAndIncrement()
        val waiter = CompletableDeferred<JsonObject>()
        waiters[id] = waiter
        try {
            val line = McpRpcSupport.buildRequest(id, method, params).toString() + "\n"
            synchronized(writeLock) {
                if (closed.get()) throw McpSessionLostException("MCP stdio endpoint closed")
                process.stdin.write(line.toByteArray(StandardCharsets.UTF_8))
                process.stdin.flush()
            }
            val resp = withTimeoutOrNull(timeoutSec * 1000L) { waiter.await() }
                ?: throw IOException("MCP stdio timeout waiting for $method; action may have run")
            McpRpcSupport.unwrapResponse(resp, method)
        } finally {
            waiters.remove(id)
        }
    }

    private suspend fun sendNotification(method: String) = withContext(Dispatchers.IO) {
        val line = McpRpcSupport.buildRequest(null, method).toString() + "\n"
        try {
            synchronized(writeLock) {
                if (!closed.get()) {
                    process.stdin.write(line.toByteArray(StandardCharsets.UTF_8))
                    process.stdin.flush()
                }
            }
        } catch (_: IOException) {
        }
    }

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
        val err = if (t is McpSessionLostException) t else McpSessionLostException(t.message ?: "MCP stdio failed")
        val iter = waiters.entries.iterator()
        while (iter.hasNext()) {
            val e = iter.next()
            iter.remove()
            e.value.completeExceptionally(err)
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            try { process.close() } catch (_: Exception) {}
            failAll(McpSessionLostException("MCP stdio closed"))
        }
    }

    companion object {
        suspend fun connect(
            serverId: String,
            command: List<String>,
            launcher: McpStdioLauncher,
            workspace: String,
            environment: Map<String, String> = emptyMap(),
            timeoutSec: Int = 60,
            clientName: String = "Ezer",
            clientVersion: String = "1",
            protocolVersion: String = "2025-03-26",
        ): Result<StdioMcpEndpoint> {
            require(timeoutSec in 1..3600) { "timeoutSec must be between 1 and 3600" }
            if (command.isEmpty()) return Result.failure(IllegalArgumentException("Stdio command must not be empty"))
            val process = try {
                launcher.launch(workspace, command, environment)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                return Result.failure(e)
            }
            val ep = StdioMcpEndpoint(serverId, process, timeoutSec)
            return try {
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
