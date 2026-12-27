package com.shlok.ezer.core.engine.mcp

import com.shlok.ezer.core.engine.remote.ExternalDesk
import com.shlok.ezer.core.engine.remote.RemoteEndpoints
import com.shlok.ezer.core.engine.remote.RemoteHost
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The new part behind the real listener and the real gate. */
class McpOverHttpTest {
    private val desk = NotingDesk()
    private val server = McpServer()
    private val host = RemoteHost(untouchedTasks, { TOKEN }, 0, allowAllInterfaces = false, serverVersion = "1", protocol = server,
        endpoints = RemoteEndpoints(scoped, "1", protocol = server, desk = desk))

    @Before fun start() = host.start()
    @After fun stop() = host.stop()

    private fun open(body: String, token: String = TOKEN, more: String = "") = Socket(InetAddress.getLoopbackAddress(), host.boundPort).apply {
        soTimeout = 5_000
        val bytes = body.toByteArray()
        getOutputStream().write(("POST /mcp HTTP/1.1\r\nHost: x\r\nUser-Agent: test\r\nConnection: close\r\nAuthorization: Bearer $token\r\n" +
            "Content-Type: application/json\r\n${more}Content-Length: ${bytes.size}\r\n\r\n").toByteArray() + bytes)
    }
    private fun ask(body: String, token: String = TOKEN, more: String = "") = open(body, token, more).use { it.getInputStream().readBytes().decodeToString() }
    private fun call(tool: String, args: String) = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$tool","arguments":$args}}"""

    @Test fun aNameSaidOnOneConnectionCountsOnTheNext() {
        ask("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"clientInfo":{"name":"Desk App"}}}""")
        assertTrue("\"isError\":false" in ask(call("ezer_send", """{"text":"a"}""")))
        assertEquals(ExternalDesk.Caller("mcp:Desk App", "Desk App"), desk.callers.single())
    }

    @Test fun theGateRefusesInTheFormOfTheProtocol() {
        val wrong = ask(call("ezer_send", "{}"), token = "wrong")
        assertTrue(wrong, wrong.startsWith("HTTP/1.1 401") && "WWW-Authenticate: Bearer" in wrong && "\"code\":-32600" in wrong)
        assertTrue(ask(call("ezer_send", "{}"), more = "Origin: https://x\r\n").startsWith("HTTP/1.1 403"))
        assertEquals(emptyList<String>(), desk.calls)
    }

    @Test fun closingTheSocketEndsTheDeskCallAndFreesTheListener() {
        repeat(20) {
            val waiting = CountDownLatch(1); val ended = CountDownLatch(1)
            desk.answer = { try { waiting.countDown(); awaitCancellation() } finally { ended.countDown() } }
            open(call("ezer_take_over", "{}")).use { assertTrue(waiting.await(5, TimeUnit.SECONDS)) }
            assertTrue(ended.await(5, TimeUnit.SECONDS))
        }
        // The listener has 16 places, so 20 kept ones would refuse this.
        assertFalse(ask("""{"jsonrpc":"2.0","id":1,"method":"ping"}""").startsWith("HTTP/1.1 503"))
        repeat(100) { if (desk.gaveUp.size < 20) Thread.sleep(20) }
        assertEquals(20, desk.gaveUp.size)
    }

    private companion object {
        const val TOKEN = "0123456789012345678901234567890123456789"

        /** The router asks for a scope before it knows which protocol it is. Nothing else may be used. */
        val scoped = object : com.shlok.ezer.core.engine.remote.RemoteTasks by untouchedTasks {
            override fun scope(owner: String) = untouchedTasks
        }
    }
}
