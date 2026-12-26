package com.shlok.ezer.core.engine.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class RemoteRelayAndTailscaleTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun relayGatewayRejectsNonHttpsAndNeverFollowsRedirects() {
        assertNull(runCatching { RelayGateway.parse("http://example.com") }.getOrNull())
        assertNotNull(RelayGateway.parse("https://example.com"))
        assertNotNull(RelayGateway.parse("http://127.0.0.1:8080", allowLoopbackHttp = true))
        assertNull(runCatching { RelayGateway.parse("https://user:pass@example.com") }.getOrNull())
        assertNull(runCatching { RelayGateway.parse("https://example.com/sub") }.getOrNull())

        val client = RelayGateway.http()
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
    }

    @Test
    fun tailscaleIngressSecretAndCallerSanitizationAndBug14() {
        val scope = CoroutineScope(SupervisorJob())
        try {
            var seenReq: HttpRequest? = null
            val node = TailscaleNode(
                binary = File(tmp.root, "nonexistent"),
                stateDir = tmp.newFolder("ts"),
                scope = scope,
                handler = { req ->
                    seenReq = req
                    HttpResponse.json(200, """{"ok":true}""")
                },
            )
            val lo = InetAddress.getByName("127.0.0.1")
            // Missing secret -> empty 403
            val bad1 = node.ingress(HttpRequest("GET", "/mcp", emptyMap(), ByteArray(0), lo))
            assertEquals(403, bad1.status)
            assertEquals(0, bad1.body.size)

            // Wrong secret -> empty 403
            val bad2 = node.ingress(HttpRequest("GET", "/mcp", mapOf("x-ezer-tailscale" to "wrong"), ByteArray(0), lo))
            assertEquals(403, bad2.status)

            // Valid secret with malformed caller -> sanitized to "?" and headers stripped
            val ok = node.ingress(HttpRequest(
                "GET", "/mcp",
                mapOf("x-ezer-tailscale" to node.secretForTest(), "x-ezer-caller" to "evil caller!"),
                ByteArray(0), lo,
            ))
            assertEquals(200, ok.status)
            assertNotNull(seenReq)
            assertTrue(seenReq!!.remote.isAnyLocalAddress)
            assertFalse(seenReq!!.remote.isLoopbackAddress)
            assertEquals("relay|?", seenReq!!.source)
            assertNull(seenReq!!.header("x-ezer-tailscale"))
            assertNull(seenReq!!.header("x-ezer-caller"))

            // Bug 14: formatNetworkLine validates JSON object
            assertNull(TailscaleNode.formatNetworkLine("not-json"))
            assertNull(TailscaleNode.formatNetworkLine("123"))
            assertEquals("""{"net":{"up":true}}""", TailscaleNode.formatNetworkLine("""{"up":true}"""))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun relayClientDuplicateIdNeverRunsTwiceAndHandlesHashQuery() {
        val runs = AtomicInteger(0)
        val capturedReq = AtomicReference<HttpRequest?>()
        val serverWsRef = AtomicReference<WebSocket?>()
        val opened = CountDownLatch(1)
        val closedCode = AtomicInteger(-1)
        val closed = CountDownLatch(1)
        val responses = LinkedBlockingQueue<RelayFrame>()
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        serverWsRef.set(webSocket)
                        opened.countDown()
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        responses.put(json.decodeFromString<RelayFrame>(text))
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        closedCode.set(code)
                        webSocket.close(code, reason)
                        closed.countDown()
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        if (closedCode.get() == -1) closedCode.set(code)
                        closed.countDown()
                    }
                })
                .setHeader("Sec-WebSocket-Protocol", RelayClient.PROTOCOL),
        )
        server.start(InetAddress.getByName("127.0.0.1"), 0)

        val scope = CoroutineScope(SupervisorJob())
        val relay = RelayClient(
            scope = scope,
            handle = { req ->
                runs.incrementAndGet()
                capturedReq.set(req)
                HttpResponse.json(200, """{"ok":true}""")
            },
            allowLoopbackHttp = true,
            reconnectDelay = { kotlinx.coroutines.delay(50) },
        )
        try {
            relay.start(RelayPairing("http://127.0.0.1:${server.port}", "a".repeat(43)))
            assertTrue("Expected WebSocket to open", opened.await(5, TimeUnit.SECONDS))
            val ws = serverWsRef.get()!!

            // 1. Query containing '#' returns 400 invalid_query without running handler or closing socket.
            val hashFrame = RelayFrame(
                type = "request",
                id = "hash-query-req-0001",
                method = "GET",
                path = "/api/v1",
                query = "a=1#frag",
                client = "10.0.0.2",
            )
            assertTrue(ws.send(json.encodeToString(hashFrame)))
            val hashResp = responses.poll(5, TimeUnit.SECONDS)
            assertNotNull("Expected 400 response for '#' query", hashResp)
            assertEquals("hash-query-req-0001", hashResp!!.id)
            assertEquals(400, hashResp.status)
            val hashBody = Base64.getDecoder().decode(hashResp.body).toString(StandardCharsets.UTF_8)
            assertTrue(hashBody.contains("invalid_query"))
            assertEquals(0, runs.get())
            assertEquals(1L, closed.count)

            // 2. Valid request runs once with ANY_LOCAL (non-loopback) remote address and relay source.
            val dupFrame = RelayFrame(
                type = "request",
                id = "duplicate-req-00001",
                method = "GET",
                path = "/api/v1",
                query = "limit=1",
                client = "10.0.0.2",
            )
            assertTrue(ws.send(json.encodeToString(dupFrame)))
            val firstResp = responses.poll(5, TimeUnit.SECONDS)
            assertNotNull("Expected 200 response for first request", firstResp)
            assertEquals("duplicate-req-00001", firstResp!!.id)
            assertEquals(200, firstResp.status)
            assertEquals(1, runs.get())
            val req = capturedReq.get()
            assertNotNull(req)
            assertTrue(req!!.remote.isAnyLocalAddress)
            assertFalse(req.remote.isLoopbackAddress)
            assertEquals("relay|10.0.0.2", req.source)

            // 3. Duplicate request ID never executes twice and closes socket with 1008.
            assertTrue(ws.send(json.encodeToString(dupFrame)))
            assertTrue("Expected WebSocket close on duplicate ID", closed.await(5, TimeUnit.SECONDS))
            assertEquals(1008, closedCode.get())
            assertEquals(1, runs.get())

            val deadline = System.currentTimeMillis() + 3_000L
            while (System.currentTimeMillis() < deadline && relay.state.value != RelayState.Unauthorized) {
                Thread.sleep(20)
            }
            assertEquals(RelayState.Unauthorized, relay.state.value)
        } finally {
            relay.stop()
            scope.cancel()
            server.shutdown()
        }
    }

    @Test
    fun relayClientInvokesInjectedReconnectDelay() = kotlinx.coroutines.runBlocking {
        val delays = mutableListOf<Long>()
        val scope = CoroutineScope(SupervisorJob())
        val shortHttp = OkHttpClient.Builder()
            .connectTimeout(500, java.util.concurrent.TimeUnit.MILLISECONDS)
            .readTimeout(500, java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()
        val relay = RelayClient(
            scope = scope,
            handle = { HttpResponse.empty(200) },
            http = shortHttp,
            allowLoopbackHttp = true,
            reconnectDelay = { ms ->
                synchronized(delays) { delays.add(ms) }
                kotlinx.coroutines.delay(50)
            },
        )
        try {
            // Unreachable loopback port triggers reconnect backoff using injected reconnectDelay.
            val ss = java.net.ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
            val deadPort = ss.localPort
            ss.close()
            relay.start(RelayPairing("http://127.0.0.1:$deadPort", "a".repeat(43)))
            val deadline = System.currentTimeMillis() + 6_000L
            while (System.currentTimeMillis() < deadline && synchronized(delays) { delays.isEmpty() }) {
                kotlinx.coroutines.delay(25)
            }
            assertTrue("Expected reconnectDelay to be invoked", synchronized(delays) { delays.isNotEmpty() })
        } finally {
            relay.stop()
            scope.cancel()
        }
    }
}
