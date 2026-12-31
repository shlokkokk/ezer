package com.shlok.ezer.core.engine.net

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress

class SendOnceTest {
    private lateinit var server: MockWebServer
    private val http = OkHttpClient()

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    private fun send(client: OkHttpClient = http, url: String = "${server.url("/")}"): Result<Int> = runCatching {
        client.newCallSentOnce(Request.Builder().url(url).post("order".toRequestBody()).build()).execute().use { it.code }
    }

    @Test(timeout = 30_000) fun whatTheServerMayHaveDoneIsNotAskedAgain() {
        val lost = MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
        for (answer in listOf(MockResponse().setResponseCode(408), MockResponse().setResponseCode(503).setHeader("Retry-After", "0"), lost)) {
            val before = server.requestCount
            server.enqueue(answer)
            send()
            assertEquals(1, server.requestCount - before)
        }
    }

    @Test(timeout = 30_000) fun whatTheServerDidNotDoMayGoOutAgainButOnlyThen() {
        for (status in listOf(307, 308)) {
            server.enqueue(MockResponse().setResponseCode(status).setHeader("Location", "/there"))
            server.enqueue(MockResponse())
            assertEquals(200, send().getOrThrow())
            repeat(2) { assertEquals("order", server.takeRequest().body.readUtf8()) }
        }
        val before = server.requestCount
        server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", "/there"))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        assertTrue(send().isFailure)
        assertEquals("the second place may have acted on it", 2, server.requestCount - before)
    }

    @Test(timeout = 30_000) fun anIdleConnectionIsNotUsed() {
        server.enqueue(MockResponse())
        http.newCall(Request.Builder().url(server.url("/")).build()).execute().close()
        repeat(2) { server.enqueue(MockResponse()); send().getOrThrow() }
        assertEquals(listOf(0, 0, 0), List(3) { server.takeRequest().sequenceNumber })
    }

    @Test(timeout = 30_000) fun theNextAddressIsTriedWhenOneCannotBeReached() {
        val two = http.newBuilder().dns(object : Dns {
            override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.2"), InetAddress.getByName(server.hostName))
        }).build()
        server.enqueue(MockResponse())
        assertEquals(200, send(two, "http://two.example.test:${server.port}/").getOrThrow())
        assertEquals(1, server.requestCount)
    }
}
