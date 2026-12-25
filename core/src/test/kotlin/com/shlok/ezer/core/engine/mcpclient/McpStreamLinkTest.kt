package com.shlok.ezer.core.engine.mcpclient

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

/** One long GET for the answers, a POST for each request. */
internal class McpStreamLinkTest {
    /** A server of the older kind. [post] gives the status, answers go out with [say]. */
    private class Old(private val greeting: String = "event: endpoint\ndata: /post?s=#\n\n") {
        val got = CopyOnWriteArrayList<Got>()
        val streams = CopyOnWriteArrayList<Stream>()
        @Volatile var login: String? = null
        @Volatile var post: (Got) -> Int = { answer(it); 202 }
        private val threads = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
        private val http = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 50)
        val url get() = "http://127.0.0.1:${http.address.port}/sse"
        val calls get() = got.filter { it.asks == "tools/call" }

        class Stream(val out: OutputStream) {
            val over = CountDownLatch(1)
            @Synchronized fun write(text: String) { out.write(text.toByteArray()); out.flush() }
        }

        init {
            http.executor = threads
            http.createContext("/") { x ->
                val g = Got(x.requestMethod, x.requestURI.toString(), x.requestHeaders.entries.associate { it.key.lowercase() to it.value.first() }, x.requestBody.readBytes().decodeToString())
                got += g
                try { if (g.method == "GET") stream(x, g) else { x.sendResponseHeaders(post(g), -1); x.close() } } catch (e: IOException) { x.close() }
            }
            http.start()
        }

        private fun stream(x: HttpExchange, g: Got) {
            if (login != null && g.headers["authorization"] != login) { x.sendResponseHeaders(401, -1); return x.close() }
            x.responseHeaders["Content-Type"] = "text/event-stream"
            x.sendResponseHeaders(200, 0)
            val s = Stream(x.responseBody)
            streams += s
            s.write(greeting.replace("#", "${streams.indexOf(s)}"))
            s.over.await()
            x.close()
        }

        fun say(text: String) = streams.last().write(text)
        fun answer(g: Got, result: String = result(g)) { if (g.id != null) streams[g.path.substringAfter("s=").toInt()].write("event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":${g.id},\"result\":$result}\n\n") }
        private fun result(g: Got) = when (g.asks) { "initialize" -> HELLO; "tools/list" -> ORDER; else -> """{"content":[{"type":"text","text":"done"}]}""" }
        /** Whether the phone hung up: writing then fails. */
        fun hungUp(s: Stream) = runCatching { s.write(": hello\n\n") }.isFailure
        fun stop() { streams.forEach { it.over.countDown() }; http.stop(0); threads.shutdownNow() }
    }

    private var server = Old()
    private val http = OkHttpClient()
    @After fun down() = server.stop()
    private suspend fun link(seconds: Int = 5) = LegacySseMcpEndpoint.connect("shop", server.url, http, timeoutSec = seconds).getOrThrow()

    @Test(timeout = 20_000) fun anAnswerBeforeTheEndOfThePostCounts() = runBlocking {
        link(10).use { link ->
            val hold = CountDownLatch(1)
            server.post = { server.answer(it); if (it.asks == "tools/call") hold.await(); 202 }
            val start = System.nanoTime()
            assertEquals("done", link.call("order", NO_ARGS).text)
            assertTrue((System.nanoTime() - start) / 1e9 < 5)
            hold.countDown()
        }
    }

    @Test(timeout = 20_000) fun aStreamThatEndsDuringACallEndsTheLinkAndSaysThatItMayHaveRun() = runBlocking {
        val link = link(60)
        server.post = { if (it.asks == "tools/call") server.streams.last().over.countDown(); 202 }
        val results = List(3) { async(Dispatchers.IO) { link.call("order", NO_ARGS) } }.awaitAll()
        // One that came after the end was never sent, all others may have run.
        assertTrue(results.all { it.isError })
        assertTrue(server.calls.size in 1..results.count { it.mayHaveRun })
        assertFalse(link.alive)
        link.close()
    }

    @Test(timeout = 30_000) fun aStreamThatDiedSilentlyIsGivenUpAfterOneCall() = runBlocking {
        val link = link(1)
        server.post = { 202 }
        assertTrue(link.call("order", NO_ARGS).mayHaveRun)
        assertFalse(link.alive)
        eventually("the stream is closed") { server.hungUp(server.streams[0]) }
        assertEquals(1, server.calls.size)
    }

    @Test(timeout = 30_000) fun aSlowToolOnALivingStreamDoesNotEndTheLink() = runBlocking {
        link(1).use { link ->
            server.post = { g -> if (g.asks == "tools/call") server.say(": still here\n\n") else server.answer(g); 202 }
            assertTrue(link.call("order", NO_ARGS).mayHaveRun)
            assertTrue(link.alive)
            eventually("the server is told") { server.got.any { it.asks == "notifications/cancelled" } }
        }
    }

    @Test fun a404OnThePostMeansNotProcessedAndEndsTheLink() = runBlocking {
        val link = link()
        server.post = { 404 }
        assertTrue(runCatching { link.rpc("tools/call", NO_ARGS) }.exceptionOrNull() is McpSessionLostException)
        assertFalse(link.alive)
        eventually("the stream is closed") { server.hungUp(server.streams[0]) }
    }

    @Test fun aRefusedPostTellsTheStatus() = runBlocking {
        link().use { link ->
            server.post = { 403 }
            assertEquals("MCP server returned HTTP 403 for tools/call", link.call("order", NO_ARGS).text)
            server.post = { 500 }
            assertTrue(link.call("order", NO_ARGS).mayHaveRun)
        }
    }

    @Test(timeout = 20_000) fun answersInReverseOrderReachTheRightCalls() = runBlocking {
        link(10).use { link ->
            val waiting = CopyOnWriteArrayList<Got>()
            server.post = { g -> if (g.asks == "tools/call") waiting += g; 202 }
            val calls = List(12) { n -> async(Dispatchers.IO) { link.call("order", json("""{"n":$n}""")).text } }
            eventually("all are out") { waiting.size == 12 }
            waiting.reversed().forEach { g -> server.answer(g, """{"content":[{"type":"text","text":"${g.rpc!!["params"].toString().filter(Char::isDigit)}"}]}""") }
            assertEquals(List(12) { "$it" }, calls.awaitAll())
        }
    }

    @Test(timeout = 20_000) fun commentsUnknownEventsAndQuestionsAreNoAnswers() = runBlocking {
        link(10).use { link ->
            server.post = { g ->
                if (g.asks == "tools/call") {
                    server.say(": x\n\nevent: other\ndata: {\"jsonrpc\":\"2.0\",\"id\":${g.id},\"result\":{}}\n\nevent: endpoint\ndata: /elsewhere\n\n")
                    server.say("data: {\"jsonrpc\":\"2.0\",\"id\":${g.id},\"method\":\"ping\"}\n\ndata: broken\n\n")
                }
                server.answer(g)
                202
            }
            assertEquals("done", link.call("order", NO_ARGS).text)
            assertEquals("done", link.call("order", NO_ARGS).text)
            assertTrue(server.calls.all { it.path == "/post?s=0" })
            eventually("ping is answered") { server.got.any { it.rpc?.get("result") == NO_ARGS } }
        }
    }

    @Test fun theLoginIsNeverSentToAnotherHost() {
        val base = "https://a.example/x/sse".toHttpUrl()
        fun box(s: String) = LegacySseMcpEndpoint.mailboxOf(base, s)?.toString()
        assertEquals("https://a.example/post", box("/post"))
        assertEquals("https://a.example/x/m?s=1", box(" m?s=1 "))
        assertEquals("https://a.example/m", box("https://a.example/m"))
        for (bad in listOf("http://a.example/m", "https://b.example/m", "//b.example/m", "https://u:p@a.example/m", "https://u@a.example/m", "ftp://a.example/m", "https://a.example.b.example/")) assertNull(bad, box(bad))
        assertEquals("https://a.example/m", LegacySseMcpEndpoint.mailboxOf("http://a.example/".toHttpUrl(), "https://a.example/m").toString())
    }

    @Test(timeout = 20_000) fun aServerWithoutAnAddressFailsAndLeavesNoStream() = runBlocking {
        server.stop()
        for (greeting in listOf(": hi\n\n", "event: endpoint\ndata: https://other.example/m\n\n")) {
            server = Old(greeting)
            assertTrue(LegacySseMcpEndpoint.connect("s", server.url, http, timeoutSec = 1).isFailure)
            eventually("the stream is closed") { server.hungUp(server.streams[0]) }
            assertEquals(1, server.got.size)
            server.stop()
        }
        server = Old()
    }

    @Test(timeout = 20_000) fun aFailedOrCancelledHandshakeLeavesNoStream() = runBlocking {
        server.post = { 500 }
        assertTrue(LegacySseMcpEndpoint.connect("s", server.url, http).isFailure)
        eventually("the stream is closed") { server.hungUp(server.streams[0]) }
        server.post = { 202 }
        var result: Any? = null
        val job = launch(Dispatchers.IO) { result = LegacySseMcpEndpoint.connect("s", server.url, http, timeoutSec = 60) }
        eventually("it greets") { server.got.count { it.asks == "initialize" } == 2 }
        job.cancelAndJoin()
        assertNull("a cancel is no failure", result)
        eventually("the stream is closed") { server.hungUp(server.streams[1]) }
    }

    @Test(timeout = 20_000) fun closingWakesTheCallsAndHangsUp() = runBlocking {
        val link = link(60)
        server.post = { 202 }
        val calls = List(3) { async(Dispatchers.IO) { link.call("order", NO_ARGS) } }
        eventually("all are out") { server.calls.size == 3 }
        link.close()
        assertTrue(withTimeout(5_000) { calls.awaitAll() }.all { it.mayHaveRun })
        eventually("the stream is closed") { server.hungUp(server.streams[0]) }
        val late = link.call("order", NO_ARGS)
        assertTrue(late.isError && !late.mayHaveRun)
        assertEquals(3, server.calls.size)
    }

    @Test fun aRefusedLoginOnTheStreamIsRenewedOnce() = runBlocking {
        server.login = "Bearer 2"
        LegacySseMcpEndpoint.connect("s", server.url, http, headerSource = { mapOf("Authorization" to "Bearer 1") }, renewHeaders = { mapOf("Authorization" to "Bearer 2") }).getOrThrow().close()
        assertEquals(2, server.got.count { it.method == "GET" })
        val refused = LegacySseMcpEndpoint.connect("s", server.url, http, mapOf("Authorization" to "Bearer 1"))
        assertEquals("MCP server returned HTTP 401 for the event stream", refused.exceptionOrNull()!!.message)
    }

    @Test(timeout = 60_000) fun sixStreamsToOneHostDoNotBlockTheRequests() = runBlocking {
        val links = List(6) { link(20) }
        assertEquals(List(6) { "done" }, links.map { async(Dispatchers.IO) { it.call("order", NO_ARGS).text } }.awaitAll())
        links.forEach { it.close() }
    }
}
