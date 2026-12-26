package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.screen.visual.Shots
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.EvidenceLog
import com.shlok.ezer.core.tool.ToolConfig
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.ToolIndex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import java.io.Closeable
import java.util.concurrent.CopyOnWriteArrayList

internal fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
internal val NO_ARGS = JsonObject(emptyMap())

internal fun toolContext(vision: Boolean = false) =
    ToolContext(ToolConfig(vision, null, false, null, false, false, null, null, null, null, null), EvidenceLog(), ToolIndex(emptyList()), null, Shots())

/** Everything of a tool that the model, the user or the approval rules see. */
internal fun face(t: AgentTool, args: JsonObject): String = listOf(
    t.name, t.description, t.def.spec().parametersJsonSchema, t.def.required, t.def.ownReason, t.verb, t.capability, t.label, t.offScreen, t.batchable,
    t.routable, t.concurrency, t.gateTarget, t.entry, t.risk, t.logged, t.promptFile, t.readOnly(args), t.approvalRisk(args), t.approvalRisk, t.askFirst(args),
    t.recipient(args), t.composite,
).joinToString("\n")

internal fun outcome(e: ToolExecution): String = listOf(
    e.content, e.images.map { it.size }, e.observations.map { listOf(it.kind, it.text, it.source, it.trust) }, e.record, e.changed, e.outcome, e.committed,
).joinToString("\n")

/** One message a server got. */
internal class Got(val method: String, val path: String, val headers: Map<String, String>, val body: String) {
    val rpc: JsonObject? = runCatching { json(body) }.getOrNull()
    val asks: String? get() = rpc?.get("method")?.jsonPrimitive?.content
    val id: String? get() = rpc?.get("id")?.toString()
}

internal const val HELLO = """{"protocolVersion":"2025-03-26","capabilities":{},"serverInfo":{"name":"shop"}}"""
internal const val ORDER = """{"tools":[{"name":"order","description":"Orders","inputSchema":{"type":"object"}}]}"""

/** An HTTP server that answers the handshake by itself and leaves the rest to [answer]. */
internal class WebServer(
    var hello: String = HELLO,
    var tools: String = ORDER,
    private val session: String? = "s1",
    var answer: (Got) -> MockResponse = { ok(it, """{"content":[{"type":"text","text":"done"}]}""") },
) : Closeable {
    val got = CopyOnWriteArrayList<Got>()
    var before: (Got) -> MockResponse? = { null }
    private val server = MockWebServer()
    val url: String get() = server.url("/mcp").toString()
    val calls: List<Got> get() = got.filter { it.asks == "tools/call" }

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val raw = request.body.readUtf8()
                val g = Got(request.method!!, request.path!!, request.headers.toMap().mapKeys { it.key.lowercase() }, raw)
                got += g
                System.err.println("[MCP-DBG] ${g.method} ${g.path} asks=${g.asks} id=${g.id} bodyLen=${raw.length}")
                return before(g) ?: when (g.asks) {
                    null -> MockResponse()
                    "initialize" -> ok(g, hello).apply { session?.let { setHeader("Mcp-Session-Id", it) } }
                    "tools/list" -> ok(g, tools)
                    else -> if (g.id == null) MockResponse().setResponseCode(202) else answer(g)
                }
            }
        }
        server.start()
    }

    override fun close() = server.shutdown()

    companion object {
        fun ok(g: Got, result: String): MockResponse = body("""{"jsonrpc":"2.0","id":${g.id},"result":$result}""")
        fun body(text: String, type: String = "application/json"): MockResponse = MockResponse().setHeader("Content-Type", type).setBody(text)
        fun dropped(): MockResponse = MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
        fun silent(): MockResponse = MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
        fun status(code: Int): MockResponse = MockResponse().setResponseCode(code)
    }
}

/** Waits for something another thread does. */
internal fun eventually(what: String, seconds: Int = 10, check: () -> Boolean) {
    val end = System.nanoTime() + seconds * 1_000_000_000L
    while (!check()) {
        if (System.nanoTime() > end) throw AssertionError("still not true: $what")
        Thread.sleep(10)
    }
}
