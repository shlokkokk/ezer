package com.shlok.ezer.core.net

import com.shlok.ezer.core.cap.discord.DiscordApi
import com.shlok.ezer.core.cap.mcp.HttpMcpEndpoint
import com.shlok.ezer.core.cap.slack.SlackApi
import com.shlok.ezer.core.cap.telegram.TelegramApi
import com.shlok.ezer.core.engine.model.GeminiImageModel
import com.shlok.ezer.core.model.ImageCapabilities
import com.shlok.ezer.core.model.ImageDialect
import com.shlok.ezer.core.model.ImageModel
import com.shlok.ezer.core.model.ImageRequest
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.engine.model.OpenAiImagesModel
import com.shlok.ezer.core.engine.model.VendorImageModel
import com.shlok.ezer.core.run.SendOutcome
import com.shlok.ezer.core.run.sendOutcomeOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import com.shlok.ezer.core.engine.channels.DiscordApi as NewDiscord
import com.shlok.ezer.core.engine.channels.SlackApi as NewSlack
import com.shlok.ezer.core.engine.channels.TelegramApi as NewTelegram
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger

/** A request that changes something reaches the server at most once, and a dead idle connection does not make it fail. */
class SentAtMostOnceTest {
    private enum class Mode { DropEveryChange, DropOnReusedConnection }

    private lateinit var server: MockWebServer
    private val changes = AtomicInteger()
    private var http = OkHttpClient()
    private val base get() = server.url("/").toString().trimEnd('/')
    private val png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
    private val token = "xoxb-1234567890-1234567890-abcdefghij"

    @Before fun setUp() { server = MockWebServer() }
    @After fun tearDown() { server.shutdown() }

    /** Reads answer normally. A change is read in full and then dropped, or served when its connection is new. */
    private fun serve(mode: Mode) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "GET") return MockResponse().setBody("""{"ok":true,"id":"1","username":"bot","result":{"id":1}}""")
                val body = request.body.readUtf8()
                val rpc = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()?.takeIf { "jsonrpc" in it }
                if (rpc != null && rpc["method"]?.jsonPrimitive?.content != "tools/call") return mcpSetup(rpc)
                if (mode == Mode.DropOnReusedConnection && request.sequenceNumber == 0) {
                    changes.incrementAndGet()
                    return MockResponse().setBody(
                        if (rpc != null) """{"jsonrpc":"2.0","id":${rpc["id"]},"result":{"content":[{"type":"text","text":"done"}]}}"""
                        else """{"ok":true,"id":"1","ts":"1.0","result":{"message_id":5,"chat":{"id":1,"type":"private"}},"data":[{"b64_json":"$png"}],"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"image/png","data":"$png"}}]}}]}""",
                    )
                }
                if (mode == Mode.DropEveryChange) changes.incrementAndGet()
                return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
            }
        }
        if (runCatching { server.port }.isFailure) server.start()
    }

    private fun mcpSetup(rpc: JsonObject): MockResponse {
        val id = rpc["id"] ?: return MockResponse().setResponseCode(202)
        val result = when (rpc.getValue("method").jsonPrimitive.content) {
            "initialize" -> """{"protocolVersion":"2025-03-26","capabilities":{"tools":{}}}"""
            "tools/list" -> """{"tools":[{"name":"order","description":"","inputSchema":{"type":"object"}}]}"""
            else -> """{"resources":[],"prompts":[]}"""
        }
        return MockResponse().setBody("""{"jsonrpc":"2.0","id":$id,"result":$result}""")
    }

    /** Leaves an idle connection behind, as normal use does. */
    private fun warmUp() {
        http.newCall(Request.Builder().url(server.url("/warm")).build()).execute().use { it.body!!.string() }
    }

    private val sends: Map<String, suspend () -> Unit> = mapOf(
        "telegram text" to { TelegramApi(http, base).sendMessage("1:a", 1, "hi") },
        "telegram photo" to { TelegramApi(http, base).sendPhoto("1:a", 1, byteArrayOf(1), "a.png") },
        "discord text" to { DiscordApi(http, base).sendMessage("t", "c", "hi") },
        "discord photo" to { DiscordApi(http, base).sendPhoto("t", "c", byteArrayOf(1), "a.png") },
        "slack text" to { SlackApi(http, base).postMessage(token, "c", "hi") },
        "new telegram text" to { NewTelegram(http, base).sendMessage("1:a", 1, "hi") },
        "new telegram photo" to { NewTelegram(http, base).sendPhoto("1:a", 1, byteArrayOf(1), "a.png") },
        "new discord text" to { NewDiscord(http, base).sendMessage("t", "c", "hi") },
        "new discord photo" to { NewDiscord(http, base).sendPhoto("t", "c", byteArrayOf(1), "a.png") },
        "new slack text" to { NewSlack(http, base).postMessage(token, "c", "hi") },
    )

    private fun pictures(): Map<String, ImageModel> = ImageCapabilities(supportsEdit = false).let { caps ->
        mapOf(
            "openai" to OpenAiImagesModel(base, "k", "m", caps, http),
            "gemini" to GeminiImageModel(base, "k", "m", caps, http),
            "vendor" to VendorImageModel(ImageDialect.Zhipu, base, "k", "m", caps, http),
        )
    }

    @Test(timeout = 30_000) fun aDroppedMessageArrivesOnceAndItsOutcomeIsUnknown() = runBlocking {
        serve(Mode.DropEveryChange)
        sends.forEach { (name, send) ->
            changes.set(0)
            warmUp()
            val error = runCatching { send() }.exceptionOrNull()
            assertEquals(name, 1, changes.get())
            assertEquals(name, SendOutcome.Uncertain, sendOutcomeOf(error!!))
        }
    }

    @Test(timeout = 30_000) fun aMessageDoesNotFailBecauseAnIdleConnectionDied() = runBlocking {
        serve(Mode.DropOnReusedConnection)
        sends.forEach { (name, send) ->
            changes.set(0)
            warmUp()
            send()
            send()
            assertEquals(name, 2, changes.get())
        }
    }

    @Test(timeout = 30_000) fun aDroppedToolCallRunsOnceAndSaysThatItMayHaveRun() = runBlocking {
        serve(Mode.DropEveryChange)
        HttpMcpEndpoint.connect("shop", server.url("/mcp").toString(), http, timeoutSec = 5).getOrThrow().use { endpoint ->
            val result = endpoint.call("order", JsonObject(emptyMap()))
            assertEquals(1, changes.get())
            assertTrue(result.isError)
            assertTrue(result.text, "may have run" in result.text)
        }
    }

    @Test(timeout = 30_000) fun aToolCallDoesNotFailBecauseAnIdleConnectionDied() = runBlocking {
        serve(Mode.DropOnReusedConnection)
        HttpMcpEndpoint.connect("shop", server.url("/mcp").toString(), http, timeoutSec = 5).getOrThrow().use { endpoint ->
            repeat(2) { assertEquals("done", endpoint.call("order", JsonObject(emptyMap())).text) }
            assertEquals(2, changes.get())
        }
    }

    @Test(timeout = 30_000) fun aToolCallThatNeverLeftDoesNotClaimThatItMayHaveRun() = runBlocking {
        serve(Mode.DropOnReusedConnection)
        HttpMcpEndpoint.connect("shop", server.url("/mcp").toString(), http, timeoutSec = 5).getOrThrow().use { endpoint ->
            server.shutdown()
            http.connectionPool.evictAll()
            val result = endpoint.call("order", JsonObject(emptyMap()))
            assertTrue(result.isError)
            assertFalse(result.text, "may have run" in result.text)
        }
    }

    @Test(timeout = 30_000) fun aDroppedPictureRequestIsPaidOnce() = runBlocking {
        serve(Mode.DropEveryChange)
        pictures().forEach { (name, model) ->
            changes.set(0)
            warmUp()
            val error = runCatching { model.generate(ImageRequest("cat")) }.exceptionOrNull()
            assertEquals(name, 1, changes.get())
            assertTrue(name, error is ModelError.Network)
        }
    }

    @Test(timeout = 30_000) fun aPictureRequestDoesNotFailBecauseAnIdleConnectionDied() = runBlocking {
        serve(Mode.DropOnReusedConnection)
        pictures().forEach { (name, model) ->
            warmUp()
            assertEquals(name, 1, model.generate(ImageRequest("cat")).images.size)
        }
        assertEquals(3, changes.get())
    }

    @Test(timeout = 30_000) fun aMessageStillTriesTheNextAddressWhenOneIsUnreachable() = runBlocking {
        serve(Mode.DropOnReusedConnection)
        http = OkHttpClient.Builder().dns(object : Dns {
            override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.2")) + InetAddress.getByName(server.hostName)
        }).build()
        DiscordApi(http, "http://two-addresses.test:${server.port}").sendMessage("t", "c", "hi")
        assertEquals(1, changes.get())
    }

    @Test(timeout = 30_000) fun aDroppedMessageArrivesOnceOverHttp2() = runBlocking {
        server.protocols = listOf(Protocol.H2_PRIOR_KNOWLEDGE)
        http = OkHttpClient.Builder().protocols(listOf(Protocol.H2_PRIOR_KNOWLEDGE)).build()
        serve(Mode.DropEveryChange)
        warmUp()
        runCatching { DiscordApi(http, base).sendMessage("t", "c", "hi") }
        assertEquals(1, changes.get())
    }

    /** Until [ready] says so, a change is answered with [answer]. The server has said that it did not act on it. */
    private fun serveAfter(answer: MockResponse, ready: (RecordedRequest) -> Boolean): java.net.InetSocketAddress {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val rpc = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                if (!ready(request)) return answer
                if (rpc["method"]?.jsonPrimitive?.content != "tools/call") return mcpSetup(rpc)
                changes.incrementAndGet()
                return MockResponse().setBody("""{"jsonrpc":"2.0","id":${rpc["id"]},"result":{"content":[{"type":"text","text":"done"}]}}""")
            }
        }
        server.start()
        return java.net.InetSocketAddress("127.0.0.1", server.port)
    }

    @Test(timeout = 30_000) fun aRequestFollowsTheServerToAnotherAddress() = runBlocking {
        for (code in listOf(307, 308)) for (name in sends.keys + listOf("openai", "gemini", "vendor")) {
            server = MockWebServer()
            serve(Mode.DropOnReusedConnection)
            val answers = server.dispatcher
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    if (request.path!!.startsWith("/moved")) answers.dispatch(request) else MockResponse().setResponseCode(code).setHeader("Location", "/moved").setHeader("Connection", "close")
            }
            changes.set(0)
            sends[name]?.invoke() ?: pictures().getValue(name).generate(ImageRequest("cat"))
            assertEquals("$name $code", 1, changes.get())
            server.shutdown()
        }
    }

    @Test(timeout = 30_000) fun aToolCallGoesThroughAProxyThatAsksForThePassword() = runBlocking {
        val proxy = serveAfter(MockResponse().setResponseCode(407)) { it.getHeader("Proxy-Authorization") == "yes" }
        http = OkHttpClient.Builder().proxy(java.net.Proxy(java.net.Proxy.Type.HTTP, proxy))
            .proxyAuthenticator { _, response -> if (response.request.header("Proxy-Authorization") != null) null else response.request.newBuilder().header("Proxy-Authorization", "yes").build() }
            .build()
        HttpMcpEndpoint.connect("shop", "http://tools.example.com/mcp", http, timeoutSec = 5).getOrThrow().use { endpoint ->
            assertEquals("done", endpoint.call("order", JsonObject(emptyMap())).text)
            assertEquals(1, changes.get())
        }
    }

    @Test(timeout = 30_000) fun aMessageThatIsDroppedAfterARedirectIsNotSentAgain() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.path!!.startsWith("/moved")) return MockResponse().setResponseCode(307).setHeader("Location", "/moved")
                changes.incrementAndGet()
                return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
            }
        }
        server.start()
        assertTrue(runCatching { DiscordApi(http, base).sendMessage("t", "c", "hi") }.isFailure)
        assertEquals(1, changes.get())
    }

    @Test(timeout = 30_000) fun anAnswerThatLeavesTheOutcomeOpenIsNoReasonToSendAgain() = runBlocking {
        for (code in listOf(408, 503)) {
            changes.set(0)
            server = MockWebServer().also { it.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    MockResponse().setResponseCode(code).setHeader("Retry-After", "0").also { changes.incrementAndGet() }
            } }
            server.start()
            runCatching { OpenAiImagesModel(base, "k", "m", ImageCapabilities(supportsEdit = false), http).generate(ImageRequest("cat")) }
            assertEquals("$code", 1, changes.get())
            server.shutdown()
        }
    }
}
