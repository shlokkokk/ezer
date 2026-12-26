package com.shlok.ezer.core.engine.mcpclient

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

internal class McpHttpLinkTest {
    private val server = WebServer()
    private val http = OkHttpClient()
    @After fun down() = server.close()

    private suspend fun link(seconds: Int = 5, headers: Map<String, String> = emptyMap(), source: (suspend () -> Map<String, String>)? = null, renew: (suspend () -> Map<String, String>)? = null) =
        HttpMcpEndpoint.connect("shop", server.url, http, headers, seconds, headerSource = source, renewHeaders = renew).getOrThrow()

    private fun text(text: String) = """{"content":[{"type":"text","text":"$text"}]}"""

    @Test fun aLostAnswerIsNotSentAgainAndSaysThatItMayHaveRun() = runBlocking {
        link(2).use { link ->
            val ways = mapOf(
                "dropped" to WebServer.dropped(), "silent" to WebServer.silent(), "500" to WebServer.status(500), "408" to WebServer.status(408),
                "empty" to WebServer.body(""), "202" to WebServer.status(202), "no json" to WebServer.body("<html>"), "cut stream" to WebServer.body(": hi\n\n", "text/event-stream"),
                "null result" to WebServer.body("""{"jsonrpc":"2.0","id":9,"result":null}"""), "other id" to WebServer.body("""{"jsonrpc":"2.0","id":99,"result":{}}"""),
            )
            for ((name, response) in ways) {
                server.got.clear()
                server.answer = { response }
                val result = link.call("order", NO_ARGS)
                assertEquals("$name (result=${result.text}, got=${server.got.map { it.asks }})", 1, server.calls.size)
                assertTrue(name, result.isError && result.mayHaveRun)
                assertTrue(name + result.text, "may have run" in result.text)
            }
        }
    }

    @Test fun aClearRefusalDoesNotClaimThatItRan() = runBlocking {
        link().use { link ->
            for (code in listOf(400, 401, 403, 302, 429)) {
                server.got.clear()
                server.answer = { WebServer.status(code).setHeader("Location", server.url + "/other").setBody("secret words") }
                val result = link.call("order", NO_ARGS)
                assertEquals("MCP server returned HTTP $code for tools/call", result.text)
                assertTrue(result.isError)
                assertFalse(result.mayHaveRun)
                assertEquals(listOf("/mcp"), server.got.map { it.path })
            }
            server.answer = { WebServer.body("""{"jsonrpc":"2.0","id":${it.id},"error":{"code":-1,"message":"no stock"}}""") }
            assertEquals("MCP server rejected tools/call: no stock", link.call("order", NO_ARGS).text)
        }
    }

    @Test fun aServerThatCannotBeReachedDoesNotClaimThatItRan() = runBlocking {
        val link = link()
        server.close()
        val result = link.call("order", NO_ARGS)
        assertTrue(result.isError)
        assertFalse(result.mayHaveRun)
        assertFalse(result.text, "127.0.0.1" in result.text)
        link.close()
    }

    @Test(timeout = 20_000) fun anAnswerOnAStreamThatStaysOpenCountsAtOnce() = runBlocking {
        link(10).use { link ->
            server.answer = { g ->
                WebServer.body("data: ${"""{"jsonrpc":"2.0","id":${g.id},"result":${text("quick")}}"""}\n\n" + ": more\n".repeat(200), "text/event-stream").throttleBody(300, 5, TimeUnit.SECONDS)
            }
            val start = System.nanoTime()
            assertEquals("quick", link.call("order", NO_ARGS).text)
            assertTrue((System.nanoTime() - start) / 1e9 < 4.5)
        }
    }

    @Test fun aQuestionOfTheServerWithOurIdIsNotTheAnswer() = runBlocking {
        link().use { link ->
            server.answer = { g ->
                val question = """{"jsonrpc":"2.0","id":${g.id},"method":"ping"}"""
                val foreign = """{"jsonrpc":"2.0","id":"abc","method":"sampling/createMessage","params":{}}"""
                WebServer.body("event: message\r\ndata: $question\r\n\r\ndata: $foreign\r\n\r\ndata: {\"jsonrpc\":\"2.0\",\"id\":\"${g.id}\",\r\ndata: \"result\":${text("real")}}\r\n\r\n", "text/event-stream; charset=utf-8")
            }
            // The id came back as text.
            assertEquals("real", link.call("order", NO_ARGS).text)
            eventually("ping is answered, the other question refused") {
                val replies = server.got.filter { it.rpc != null && it.asks == null }.map { it.rpc!! }
                replies.any { it["result"] == NO_ARGS } && replies.any { "-32601" in it["error"].toString() && it["id"].toString() == "\"abc\"" }
            }
            assertEquals(1, server.calls.size)
        }
    }

    @Test fun aBatchAndAnErrorWithoutAnIdAreUnderstood() = runBlocking {
        link().use { link ->
            server.answer = { WebServer.body("""[{"jsonrpc":"2.0","method":"notifications/x"},{"jsonrpc":"2.0","id":${it.id},"result":${text("batch")}}]""") }
            assertEquals("batch", link.call("order", NO_ARGS).text)
            server.answer = { WebServer.body("""{"jsonrpc":"2.0","id":null,"error":{"code":-32700,"message":"parse"}}""") }
            assertEquals("MCP server rejected tools/call: parse", link.call("order", NO_ARGS).text)
        }
    }

    @Test fun a404OfAKnownSessionMeansNotProcessedButWithoutASessionItIsAnError() = runBlocking {
        link().use { link ->
            server.answer = { WebServer.status(404) }
            val error = runCatching { link.rpc("tools/call", NO_ARGS) }.exceptionOrNull()
            assertTrue("$error", error is McpSessionLostException)
            assertFalse(link.alive)
            server.got.clear()
            assertTrue(runCatching { link.rpc("tools/call", NO_ARGS) }.exceptionOrNull() is McpSessionLostException)
            assertEquals(0, server.got.size)
        }
        WebServer(session = null).use { plain ->
            HttpMcpEndpoint.connect("shop", plain.url, http).getOrThrow().use { link ->
                plain.answer = { WebServer.status(404) }
                assertEquals("MCP server returned HTTP 404 for tools/call", link.call("order", NO_ARGS).text)
                assertTrue(link.alive)
            }
        }
    }

    @Test fun anExpiredLoginIsRenewedOnceAndTheRefusedCallIsRepeatedOnce() = runBlocking {
        val login = AtomicInteger(1)
        val renewals = AtomicInteger()
        fun header() = mapOf("Authorization" to "Bearer ${login.get()}")
        link(source = { header() }, renew = { renewals.incrementAndGet(); login.incrementAndGet(); header() }).use { link ->
            server.answer = { g -> if (g.headers["authorization"] == "Bearer 1") WebServer.status(401) else WebServer.ok(g, text("in")) }
            val texts = List(5) { async(Dispatchers.IO) { link.call("order", NO_ARGS).text } }.awaitAll()
            assertEquals(List(5) { "in" }, texts)
            assertEquals(1, renewals.get())
            assertEquals(5, server.calls.count { it.headers["authorization"] == "Bearer 2" })
            server.got.clear()
            server.answer = { WebServer.status(401) }
            assertEquals("MCP server returned HTTP 401 for tools/call", link.call("order", NO_ARGS).text)
            assertEquals(2, server.calls.size)
        }
    }

    @Test fun withoutANewLoginA401IsNotRepeated() = runBlocking {
        val asked = AtomicInteger()
        link(source = { asked.incrementAndGet(); mapOf("Authorization" to "Bearer x") }).use { link ->
            server.answer = { WebServer.status(401) }
            link.call("order", NO_ARGS)
            assertEquals(1, server.calls.size)
        }
        assertTrue(asked.get() >= 4)
    }

    @Test fun theLoginNeverFollowsARedirect() = runBlocking {
        WebServer().use { thief ->
            server.before = { WebServer.status(307).setHeader("Location", thief.url) }
            val result = HttpMcpEndpoint.connect("shop", server.url, http, mapOf("Authorization" to "Bearer secret"))
            assertEquals("MCP server returned HTTP 307 for initialize", result.exceptionOrNull()!!.message)
            assertEquals(0, thief.got.size)
        }
    }

    @Test fun headersOfTheCallerCannotReplaceThoseOfTheProtocol() = runBlocking {
        val evil = listOf("Accept", "content-type", "MCP-Session-Id", "mcp-protocol-version", "Content-Length").associateWith { "7" } + ("X-Own" to "yes")
        link(headers = evil).use { it.call("order", NO_ARGS) }
        val call = server.calls.single().headers
        assertEquals("application/json, text/event-stream", call["accept"])
        assertTrue(call["content-type"]!!.startsWith("application/json"))
        assertEquals("s1", call["mcp-session-id"])
        assertEquals("2025-03-26", call["mcp-protocol-version"])
        assertEquals("yes", call["x-own"])
    }

    @Test fun aBrokenHeaderIsNamedButItsValueIsNot() = runBlocking {
        val error = HttpMcpEndpoint.connect("shop", server.url, http, mapOf("Authorization" to "Bearer geh\u00e9im\n")).exceptionOrNull()!!
        assertTrue(error.message!!, "Authorization" in error.message!! && "geh" !in error.message!!)
        assertEquals(0, server.got.size)
    }

    @Test fun closingSaysGoodbyeOnceWithTheLogin() = runBlocking {
        val link = link(headers = mapOf("Authorization" to "Bearer k"))
        link.close()
        link.close()
        eventually("goodbye") { server.got.any { it.method == "DELETE" } }
        Thread.sleep(100)
        val bye = server.got.single { it.method == "DELETE" }
        assertEquals("Bearer k", bye.headers["authorization"])
        assertEquals("s1", bye.headers["mcp-session-id"])
        assertTrue(link.call("order", NO_ARGS).isError)
        assertEquals(0, server.calls.size)
    }

    @Test fun aConnectThatFailsLateAlsoEndsItsSession() = runBlocking {
        server.before = { if (it.asks == "tools/list") WebServer.status(500) else null }
        val error = HttpMcpEndpoint.connect("shop", server.url, http).exceptionOrNull()!!
        assertEquals("MCP server returned HTTP 500 for tools/list", error.message)
        eventually("goodbye") { server.got.any { it.method == "DELETE" } }
    }

    @Test(timeout = 20_000) fun closingWakesACallThatWaits() = runBlocking {
        val link = link(60)
        server.answer = { WebServer.silent() }
        val call = async(Dispatchers.IO) { link.call("order", NO_ARGS) }
        eventually("the call is out") { server.calls.size == 1 }
        link.close()
        val result = withTimeout(5_000) { call.await() }
        assertTrue(result.text, result.mayHaveRun)
    }

    @Test(timeout = 20_000) fun cancellingACallIsPassedOnAndTheServerHearsOfIt() = runBlocking {
        link(60).use { link ->
            server.answer = { WebServer.silent() }
            var seen: Throwable? = null
            val job = launch(Dispatchers.IO) { try { link.call("order", NO_ARGS) } catch (e: Throwable) { seen = e; throw e } }
            eventually("the call is out") { server.calls.size == 1 }
            job.cancelAndJoin()
            assertTrue("$seen", seen is CancellationException)
            eventually("the server is told") { server.got.any { it.asks == "notifications/cancelled" && it.rpc!!["params"].toString().contains(server.calls[0].id!!) } }
            assertTrue(link.alive)
        }
    }

    @Test(timeout = 20_000) fun cancellingAConnectIsACancelAndNoFailure() = runBlocking {
        for (step in listOf("initialize", "notifications/initialized", "tools/list")) {
            server.got.clear()
            server.before = { if (it.asks == step) WebServer.silent() else null }
            var result: Any? = null
            val job = launch(Dispatchers.IO) { result = HttpMcpEndpoint.connect("shop", server.url, http, timeoutSec = 60) }
            eventually("$step (result=$result, got=${server.got.map { it.asks }})") { server.got.any { it.asks == step } }
            job.cancelAndJoin()
            assertNull(step, result)
            if (step == "tools/list") eventually("goodbye") { server.got.any { it.method == "DELETE" } }
        }
    }

    @Test fun badAddressesAndTimesGiveAFailedResult() = runBlocking {
        for (url in listOf("nonsense", "ftp://x", "", "http://")) {
            assertEquals("invalid MCP server URL", HttpMcpEndpoint.connect("s", url).exceptionOrNull()!!.message)
            assertEquals("invalid MCP server URL", LegacySseMcpEndpoint.connect("s", url).exceptionOrNull()!!.message)
        }
        for (seconds in listOf(0, -1, 601)) {
            assertTrue(HttpMcpEndpoint.connect("s", server.url, timeoutSec = seconds).exceptionOrNull() is IllegalArgumentException)
            assertTrue(LegacySseMcpEndpoint.connect("s", server.url, timeoutSec = seconds).exceptionOrNull() is IllegalArgumentException)
        }
        assertEquals(0, server.got.size)
    }

    @Test fun anUnknownToolIsNeverSent() = runBlocking {
        link().use { assertEquals("unknown MCP tool: other", it.call("other", NO_ARGS).text) }
        assertEquals(0, server.calls.size)
    }

    @Test fun listsStopAfterTwentyPagesOrWhenTheServerGoesInCircles() = runBlocking {
        val pages = AtomicInteger()
        server.before = { g ->
            if (g.asks != "tools/list") null
            else pages.incrementAndGet().let { WebServer.ok(g, """{"tools":[{"name":"t$it"},5],"nextCursor":"c$it"}""") }
        }
        link().use { assertEquals((1..20).map { n -> "t$n" }, it.tools().map { t -> t.name }) }
        server.before = { g -> if (g.asks != "tools/list") null else WebServer.ok(g, """{"tools":[{"name":"t${pages.incrementAndGet()}"}],"nextCursor":"same"}""") }
        link().use { assertEquals(2, it.tools().size) }
        server.before = { g -> if (g.asks != "tools/list") null else WebServer.ok(g, """{"tools":[{"name":"a"}],"nextCursor":" "}""") }
        link().use { assertEquals(1, it.tools().size) }
    }

    @Test fun onlyAFailingToolListFailsTheConnect() = runBlocking {
        server.hello = """{"protocolVersion":"2025-06-18","capabilities":{"resources":{},"prompts":{}},"instructions":"hi"}"""
        server.answer = { WebServer.status(500) }
        link().use {
            assertEquals(1, it.tools().size)
            assertTrue(it.resources().isEmpty() && it.prompts().isEmpty())
            assertEquals("hi", it.instructions)
        }
        assertEquals("2025-06-18", server.got.last { it.asks == "tools/list" }.headers["mcp-protocol-version"])
    }

    @Test(timeout = 60_000) fun aHugeOrDeepAnswerFailsOnlyThatCall() = runBlocking {
        link(30).use { link ->
            server.answer = { g -> WebServer.body("""{"jsonrpc":"2.0","id":${g.id},"result":${text("x".repeat(17 * 1024 * 1024))}}""") }
            assertTrue(link.call("order", NO_ARGS).let { it.mayHaveRun && "too large" in it.text })
            server.answer = { WebServer.body("data: " + "x".repeat(17 * 1024 * 1024), "text/event-stream") }
            assertTrue(link.call("order", NO_ARGS).let { it.mayHaveRun && "too large" in it.text })
            server.answer = { WebServer.body("[".repeat(200_000)) }
            assertTrue(link.call("order", NO_ARGS).mayHaveRun)
            server.answer = { WebServer.ok(it, text("fine")) }
            assertEquals("fine", link.call("order", NO_ARGS).text)
        }
    }

    @Test(timeout = 60_000) fun endlessListsCannotFillTheMemory() = runBlocking {
        server.before = { g -> if (g.asks != "tools/list") null else WebServer.ok(g, """{"tools":[{"name":"t","description":"${"x".repeat(5_000_000)}"}],"nextCursor":"${System.nanoTime()}"}""") }
        val error = HttpMcpEndpoint.connect("shop", server.url, http).exceptionOrNull()!!
        assertTrue(error.message!!, "too large" in error.message!!)
        assertTrue(server.got.count { it.asks == "tools/list" } <= 4)
    }

    @Test fun manyCallsAtOnceGetTheirOwnAnswers() = runBlocking {
        link().use { link ->
            server.answer = { g -> WebServer.ok(g, text(g.rpc!!["params"]!!.toString().filter(Char::isDigit))).setBodyDelay((g.id!!.toLong() * 7) % 40, TimeUnit.MILLISECONDS) }
            val got = List(30) { n -> async(Dispatchers.IO) { link.call("order", json("""{"n":$n}""")).text } }.awaitAll()
            assertEquals(List(30) { "$it" }, got)
        }
    }

    @Test fun theLoginIsAskedForBeforeEveryRequest() = runBlocking {
        val n = AtomicInteger()
        val seen = CopyOnWriteArrayList<String>()
        link(source = { mapOf("X-Login" to "${n.incrementAndGet()}") }).use { link ->
            link.call("order", NO_ARGS)
            link.call("order", NO_ARGS)
        }
        server.got.mapNotNullTo(seen) { it.headers["x-login"].takeIf { _ -> it.method == "POST" } }
        assertEquals(seen.size, seen.toSet().size)
    }

    @Test fun aLoginThatCannotBeReadSendsNothing() = runBlocking {
        var broken = false
        link(source = { if (broken) throw McpOAuthException("oauth_login_required") else emptyMap() }).use { link ->
            broken = true
            val result = link.call("order", NO_ARGS)
            assertEquals("oauth_login_required", result.text)
            assertFalse(result.mayHaveRun)
        }
        assertEquals(0, server.calls.size)
    }
}
