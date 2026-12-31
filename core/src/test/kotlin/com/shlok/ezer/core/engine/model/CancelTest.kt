package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.KeyLedger
import com.shlok.ezer.core.model.ModelProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class CancelTest {
    /** Sends [answer], then says nothing. Counts down when the other side hangs up. */
    private class Silent(answer: String) : AutoCloseable {
        private val socket = ServerSocket(0)
        val address = "http://127.0.0.1:${socket.localPort}/v1"
        val reached = CountDownLatch(1)
        val left = CountDownLatch(1)
        @Volatile var connections = 0
        private val thread = Thread {
            runCatching {
                while (true) socket.accept().use { line ->
                    connections++
                    val input = line.getInputStream()
                    var end = 0
                    while (end < 4) { val c = input.read(); end = if (c == '\r'.code || c == '\n'.code) end + 1 else 0 }
                    line.getOutputStream().apply { write(answer.toByteArray()); flush() }
                    reached.countDown()
                    try { while (input.read() >= 0) Unit } catch (e: java.io.IOException) { }
                    left.countDown()
                }
            }
        }.apply { isDaemon = true; start() }
        override fun close() { socket.close(); thread.join(1_000) }
    }

    @Test fun `8_4 5_6 cancelling closes the line at once and is no error, wherever the request stands`() {
        val chunked = "Transfer-Encoding: chunked\r\n\r\n"
        for (service in Service.entries) {
            val event = "data: ${service.said("half")[0]}\n\n"
            val places = mapOf(
                "before the answer" to "",
                "in the stream" to "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n$chunked${Integer.toHexString(event.length)}\r\n$event\r\n",
                "in a whole answer" to "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n${chunked}1\r\n{\r\n",
                "in an error text" to "HTTP/1.1 429 Slow\r\n${chunked}1\r\n{\r\n",
            )
            for ((place, answer) in places) Silent(answer).use { server ->
                val ledger = object : KeyLedger {
                    override fun rejected(key: String, retryAfterMs: Long?, status: Int) = throw AssertionError("A key was marked")
                    override fun accepted(key: String) = Unit
                }
                val model = service.model(server.address, Options(more = { "key-12345678" }, ledger = ledger))
                var seen: Throwable? = null
                var ended = 0L
                runBlocking {
                    val task = launch(Dispatchers.Default) {
                        try { withBackups(listOf(1, 2), { "$it" }, null) { model.completeStreaming("", hello, emptyList()) {} } } catch (e: Throwable) { seen = e; throw e } finally { ended = System.nanoTime() }
                    }
                    withContext(Dispatchers.IO) { server.reached.await(3, TimeUnit.SECONDS) }
                    delay(20)
                    val start = System.nanoTime()
                    task.cancel()
                    task.join()
                    assertTrue("$service $place", ended - start < 500_000_000)
                }
                assertTrue("$service $place $seen", seen is CancellationException)
                assertTrue("$service $place", server.left.await(500, TimeUnit.MILLISECONDS))
                assertEquals("$service $place", 1, server.connections)
            }
        }
    }

    private class Log : RequestWatch() {
        val lines: MutableList<String> = Collections.synchronizedList(ArrayList())
        override fun sending(attempt: Int, protocol: ModelProtocol, host: String, body: JsonObject) { lines += "send $attempt $protocol" }
        override fun answered(status: Int) { lines += "$status" }
        override fun refused(text: String) { lines += text }
        @Volatile var moves = 0
        override fun moved() { moves++ }
    }

    @Test fun `7_52 the watch sees every request, also the second after a refused field, and no key`() = with(Service.Chat) {
        answers(json("max_tokens key-12345678", 400), events(service.said("a")))
        val log = Log()
        runBlocking { withContext(log) { model.completeStreaming("", hello, emptyList()) {} } }
        assertEquals(listOf("send 1 ChatCompletions", "400", "max_tokens ***", "send 2 ChatCompletions", "200"), log.lines)
        assertTrue(log.moves > 0)
    }

    @Test fun `the watch can forbid a request`() = everyService {
        val no = object : RequestWatch() { override fun sending(attempt: Int, protocol: ModelProtocol, host: String, body: JsonObject): Unit = throw IllegalStateException("limit") }
        val seen = runCatching { runBlocking { withContext(no) { model.complete("", hello, emptyList()) } } }.exceptionOrNull()
        assertEquals("limit", seen?.message)
        assertEquals(0, server.requestCount)
    }

    @Test fun `9_2_16 nothing is sent twice by itself`() = everyService {
        for (status in listOf(408, 503)) {
            answers(json("{}", status).setHeader("Retry-After", "0"))
            fails()
        }
        assertEquals(2, server.requestCount)
    }
}
