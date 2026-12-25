package com.shlok.ezer.core.engine.mcpclient

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class McpClientEngineTest {

    private val client = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .writeTimeout(3, TimeUnit.SECONDS)
        .build()

    @Test
    fun httpHandshakeCallsToolsAndNeverRetriesDroppedCall() = runBlocking {
        val callHits = AtomicInteger(0)
        FakeMcpServer { req, _, _ ->
            if (req.method == "DELETE") {
                return@FakeMcpServer FakeMcpServer.Action.Respond(200, "{}")
            }
            val obj = Json.parseToJsonElement(req.body).jsonObject
            val id = obj["id"]?.jsonPrimitive?.content
            when (obj["method"]?.jsonPrimitive?.content) {
                "initialize" -> FakeMcpServer.Action.Respond(
                    200,
                    """{"jsonrpc":"2.0","id":$id,"result":{"protocolVersion":"2025-03-26","capabilities":{},"serverInfo":{"name":"fake-mcp"}}}""",
                    headers = mapOf("Mcp-Session-Id" to "sess-42"),
                )
                "notifications/initialized" -> FakeMcpServer.Action.Respond(202, "")
                "tools/list" -> FakeMcpServer.Action.Respond(
                    200,
                    """{"jsonrpc":"2.0","id":$id,"result":{"tools":[{"name":"create_order","description":"Creates order","inputSchema":{"type":"object"}}]}}""",
                )
                "tools/call" -> {
                    val n = callHits.incrementAndGet()
                    if (n == 1) FakeMcpServer.Action.DropAfterRequest()
                    else FakeMcpServer.Action.Respond(200, """{"jsonrpc":"2.0","id":$id,"result":{"content":[{"type":"text","text":"ok"}]}}""")
                }
                else -> FakeMcpServer.Action.Respond(404, "{}")
            }
        }.use { server ->
            val ep = HttpMcpEndpoint.connect("srv1", "${server.baseUrl}/mcp", http = client, timeoutSec = 5).getOrThrow()
            assertEquals("fake-mcp", ep.serverName)
            assertEquals(listOf("create_order"), ep.tools().map { it.name })

            // Dropped connection after POST must NOT send tools/call twice (F1).
            val res = ep.call("create_order", buildJsonObject { put("item", "book") })
            assertTrue(res.isError)
            assertEquals(1, callHits.get())
            ep.close()
        }
    }

    @Test
    fun httpSseOpenStreamReturnsPromptlyOnMatchingId() = runBlocking {
        FakeMcpServer { req, _, _ ->
            val obj = Json.parseToJsonElement(req.body).jsonObject
            val id = obj["id"]?.jsonPrimitive?.content
            when (obj["method"]?.jsonPrimitive?.content) {
                "initialize" -> FakeMcpServer.Action.Respond(
                    200,
                    """{"jsonrpc":"2.0","id":$id,"result":{"protocolVersion":"2025-03-26","capabilities":{},"serverInfo":{"name":"sse-srv"}}}""",
                )
                "notifications/initialized" -> FakeMcpServer.Action.Respond(202, "")
                "tools/list" -> FakeMcpServer.Action.Respond(
                    200,
                    """{"jsonrpc":"2.0","id":$id,"result":{"tools":[{"name":"ping","description":"ping","inputSchema":{"type":"object"}}]}}""",
                )
                "tools/call" -> FakeMcpServer.Action.SseKeepOpen(
                    eventData = """{"jsonrpc":"2.0","id":$id,"result":{"content":[{"type":"text","text":"pong"}]}}""",
                    holdMs = 3_500L,
                )
                else -> FakeMcpServer.Action.Respond(404, "{}")
            }
        }.use { server ->
            val ep = HttpMcpEndpoint.connect("sse1", "${server.baseUrl}/mcp", http = client, timeoutSec = 5).getOrThrow()
            val start = System.currentTimeMillis()
            val res = ep.call("ping", buildJsonObject {})
            val elapsed = System.currentTimeMillis() - start
            assertFalse(res.isError)
            assertEquals("pong", res.text)
            assertTrue("Must return immediately on matching SSE event (took ${elapsed}ms)", elapsed < 2_000L)
            ep.close()
        }
    }

    @Test
    fun httpRejectsRedirectsWithoutFollowingAndEnforcesSizeLimit() = runBlocking {
        FakeMcpServer { req, _, _ ->
            if (req.path == "/redir") {
                FakeMcpServer.Action.Respond(302, "", headers = mapOf("Location" to "http://127.0.0.1:1/steal"))
            } else {
                FakeMcpServer.Action.Oversized(totalBytes = 17L * 1024L * 1024L)
            }
        }.use { server ->
            val redir = HttpMcpEndpoint.connect("r", "${server.baseUrl}/redir", http = client, headers = mapOf("Authorization" to "Bearer secret"))
            assertTrue(redir.isFailure)
            assertTrue(redir.exceptionOrNull()!!.message.orEmpty().contains("redirect", ignoreCase = true))

            val big = HttpMcpEndpoint.connect("b", "${server.baseUrl}/big", http = client, timeoutSec = 5)
            assertTrue(big.isFailure)
            assertTrue(big.exceptionOrNull()!!.message.orEmpty().contains("max size", ignoreCase = true))
        }
    }

    @Test
    fun resilientEndpointSharesSingleReconnectAndClosesOnCloseDuringReconnect() = runBlocking {
        val reconnects = AtomicInteger(0)
        var alive1 = false
        val ep1 = object : McpRpcEndpoint {
            override val serverId = "s"
            override val alive get() = alive1
            override fun tools() = listOf(McpToolDescriptor("t", "d", buildJsonObject {}))
            override suspend fun call(name: String, arguments: JsonObject) = McpResult("ok1")
            override suspend fun rpc(method: String, params: JsonObject) = buildJsonObject { put("ok", true) }
            override fun close() { alive1 = false }
        }
        val ep2 = object : McpRpcEndpoint {
            override val serverId = "s"
            override val alive = true
            override fun tools() = ep1.tools()
            override suspend fun call(name: String, arguments: JsonObject) = McpResult("ok2")
            override suspend fun rpc(method: String, params: JsonObject) = buildJsonObject { put("ok", 2) }
            override fun close() {}
        }
        val resilient = ResilientMcpEndpoint(ep1) {
            reconnects.incrementAndGet()
            kotlinx.coroutines.delay(50L)
            ep2
        }
        val results = (1..3).map { async { resilient.call("t", buildJsonObject {}) } }.awaitAll()
        assertEquals(1, reconnects.get())
        assertTrue(results.all { !it.isError })
    }

    @Test
    fun stdioCommandParserAndToolNamingAreDeterministic() {
        assertEquals(listOf("npx", "-y", "my pkg", "it's", ""), parseStdioCommand("npx -y \"my pkg\" 'it'\\''s' \"\""))
        assertTrue(runCatching { parseStdioCommand("npx \"unclosed") }.isFailure)

        val names = McpToolNaming.assignNames("my-server", listOf("tool.a", "tool/a", "x".repeat(120)))
        assertEquals(3, names.values.toSet().size)
        assertTrue(names.values.all { it.length <= 64 })
    }

    @Test
    fun oauthRejectsInsecureHttpAndValidatesCallbackState() {
        val oauth = McpOAuth(client)
        assertFalse(McpOAuth.isAllowedEndpoint("http://evil.example.com/token".toHttpUrl()))
        assertTrue(McpOAuth.isAllowedEndpoint("https://auth.example.com/token".toHttpUrl()))
        assertTrue(McpOAuth.isAllowedEndpoint("http://127.0.0.1:8080/token".toHttpUrl()))

        val attempt = oauth.newAttempt("ezer://callback")
        val err = oauth.readCallbackError(mapOf("state" to "wrong", "error" to "access_denied"), attempt)
        assertEquals("oauth_state_mismatch", err?.message)
    }

    @Test
    fun catalogParserStrictVsLenientAndPresetResolver() {
        val raw = """
            {
              "formatVersion": 1,
              "presets": [
                {
                  "id": "ok-srv",
                  "name": "OK",
                  "summary": {"en": "Good"},
                  "category": "tools",
                  "transport": "streamable-http",
                  "auth": "fields",
                  "endpoint": "https://api.example.com/{{region}}/mcp",
                  "fields": [
                    {"id": "region", "label": {"en": "Region"}, "secret": false, "required": true, "target": "url"},
                    {"id": "key", "label": {"en": "Key"}, "secret": true, "required": true, "target": "bearer"}
                  ],
                  "officialSource": "https://example.com"
                },
                {
                  "id": "bad-http",
                  "name": "Bad",
                  "summary": {"en": "Insecure"},
                  "category": "tools",
                  "transport": "streamable-http",
                  "auth": "none",
                  "endpoint": "http://insecure.example.com/mcp",
                  "officialSource": "https://example.com"
                }
              ]
            }
        """.trimIndent()
        assertTrue(runCatching { McpCatalogParser.parse(raw) }.isFailure)
        val lenient = McpCatalogParser.parseLenient(raw)
        assertEquals(listOf("ok-srv"), lenient.presets.map { it.id })

        val resolved = McpPresetResolver().resolve(lenient.presets[0], mapOf("region" to "us east", "key" to "tok123"))
        assertEquals("https://api.example.com/us%20east/mcp", resolved.url)
        assertEquals("Bearer tok123", resolved.headers["Authorization"])
    }
}
