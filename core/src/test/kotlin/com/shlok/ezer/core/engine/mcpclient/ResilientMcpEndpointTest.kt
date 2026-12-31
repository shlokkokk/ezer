package com.shlok.ezer.core.engine.mcpclient

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

internal class ResilientMcpEndpointTest {
    private class Link(@Volatile override var alive: Boolean = true, tools: String = "order", val answer: suspend (Link) -> String = { "ok" }) : McpRpcEndpoint {
        val closes = AtomicInteger()
        val runs = AtomicInteger()
        private val list = listOf(McpToolDescriptor(tools, "", NO_ARGS))
        override val serverId = "shop"
        override fun tools() = list
        override suspend fun call(name: String, arguments: JsonObject) = error("goes through rpc")
        override suspend fun rpc(method: String, params: JsonObject): JsonObject {
            runs.incrementAndGet()
            return json("""{"content":[{"type":"text","text":"${answer(this)}"}]}""")
        }
        override fun close() { alive = false; closes.incrementAndGet() }
    }

    @Test fun aRequestThatWasNotProcessedIsRepeatedExactlyOnce() = runBlocking {
        val gone = Link { throw McpSessionLostException("404") }
        val fresh = Link()
        val both = ResilientMcpEndpoint(gone) { fresh }
        assertEquals("ok", both.call("order", NO_ARGS).text)
        assertEquals(listOf(1, 1, 1, 0), listOf(gone.runs, fresh.runs, gone.closes, fresh.closes).map { it.get() })

        val starts = AtomicInteger()
        val never = ResilientMcpEndpoint(Link { throw McpSessionLostException("404") }) { starts.incrementAndGet(); Link { throw McpSessionLostException("404 again") } }
        assertEquals("404 again", never.call("order", NO_ARGS).text)
        assertEquals(1, starts.get())
    }

    @Test fun aLostAnswerIsNeverRepeated() = runBlocking {
        for (error in listOf(McpAnswerLostException("lost"), McpClientException("refused"), java.io.IOException("reset"))) {
            val link = Link { it.alive = false; throw error }
            val starts = AtomicInteger()
            val both = ResilientMcpEndpoint(link) { starts.incrementAndGet(); Link() }
            assertTrue(both.call("order", NO_ARGS).isError)
            assertEquals(1, link.runs.get())
            assertEquals(0, starts.get())
            assertEquals("the next call gets a new link", "ok", both.call("order", NO_ARGS).text)
            assertEquals(1, starts.get())
            assertEquals(1, link.closes.get())
        }
    }

    @Test fun callersThatFindTheSameDeadLinkShareOneNewOne() = runBlocking {
        val starts = AtomicInteger()
        val fresh = Link()
        val both = ResilientMcpEndpoint(Link(alive = false)) { starts.incrementAndGet(); delay(50); fresh }
        assertTrue(List(20) { async(Dispatchers.IO) { both.call("order", NO_ARGS).text } }.awaitAll().all { it == "ok" })
        assertEquals(1, starts.get())
        assertEquals(20, fresh.runs.get())
    }

    @Test fun aFailedReconnectIsToldAndTriedAgainByTheNextCall() = runBlocking {
        val starts = AtomicInteger()
        val both = ResilientMcpEndpoint(Link(alive = false)) { if (starts.incrementAndGet() == 1) throw McpClientException("no network") else Link() }
        val first = both.call("order", NO_ARGS)
        assertEquals("MCP server reconnect failed: no network", first.text)
        assertFalse(first.mayHaveRun)
        assertEquals("ok", both.call("order", NO_ARGS).text)
    }

    @Test(timeout = 10_000) fun aCloseDuringAReconnectClosesTheNewLinkToo() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val go = CompletableDeferred<Unit>()
        val old = Link(alive = false)
        val fresh = Link()
        val both = ResilientMcpEndpoint(old) { started.complete(Unit); go.await(); fresh }
        val call = async(Dispatchers.IO) { both.call("order", NO_ARGS) }
        started.await()
        both.close()
        go.complete(Unit)
        assertTrue(call.await().isError)
        assertEquals(1, fresh.closes.get())
        assertEquals(0, fresh.runs.get())
        assertFalse(both.alive)
        both.close()
        assertEquals(1, old.closes.get())
        assertTrue(both.call("order", NO_ARGS).isError)
    }

    @Test(timeout = 10_000) fun aCancelledReconnectIsACancelAndDoesNotHoldUpOthers() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val starts = AtomicInteger()
        val both = ResilientMcpEndpoint(Link(alive = false)) { if (starts.incrementAndGet() == 1) { started.complete(Unit); delay(60_000) }; Link() }
        var seen: Throwable? = null
        val job = launch(Dispatchers.IO) { try { both.call("order", NO_ARGS) } catch (e: Throwable) { seen = e; throw e } }
        started.await()
        job.cancelAndJoin()
        assertTrue("$seen", seen is CancellationException)
        assertEquals("ok", both.call("order", NO_ARGS).text)
    }

    @Test fun aTimeLimitInsideTheReconnectIsAFailureAndNoCancel() = runBlocking {
        val both = ResilientMcpEndpoint(Link(alive = false)) { withTimeout(20) { delay(5_000); Link() } }
        assertTrue(both.call("order", NO_ARGS).text.startsWith("MCP server reconnect failed: "))
    }

    @Test fun theToolsStayTheSameAfterAReconnect() = runBlocking {
        val both = ResilientMcpEndpoint(Link(alive = false)) { Link(tools = "changed") }
        both.call("order", NO_ARGS)
        assertEquals(listOf("order"), both.tools().map { it.name })
        assertEquals("unknown MCP tool: changed", both.call("changed", NO_ARGS).text)
    }

    @Test fun overHttpAnExpiredSessionGivesOneRunAndADroppedCallToo() = runBlocking {
        WebServer().use { server ->
            suspend fun connect() = HttpMcpEndpoint.connect("shop", server.url).getOrThrow()
            var expired = true
            server.answer = { g -> if (expired) WebServer.status(404).also { expired = false } else WebServer.ok(g, """{"content":[{"type":"text","text":"ran"}]}""") }
            ResilientMcpEndpoint(connect()) { connect() }.use { both ->
                assertEquals("ran", both.call("order", NO_ARGS).text)
                assertEquals(2, server.calls.size)
                server.got.clear()
                server.answer = { WebServer.dropped() }
                assertTrue(both.call("order", NO_ARGS).mayHaveRun)
                assertEquals(1, server.calls.size)
            }
        }
    }
}
