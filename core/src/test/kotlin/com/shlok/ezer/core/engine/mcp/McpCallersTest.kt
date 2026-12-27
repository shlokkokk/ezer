package com.shlok.ezer.core.engine.mcp

import com.shlok.ezer.core.engine.remote.ExternalDesk
import com.shlok.ezer.core.engine.remote.RemoteOAuth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The keys are saved with the chats on the phone. */
class McpCallersTest {
    private val desk = NotingDesk()
    private val server = McpServer()

    private fun Client.caller(): ExternalDesk.Caller { tool("ezer_send", """{"text":"a"}"""); return this@McpCallersTest.desk.callers.last() }
    private fun named(name: String) = Client(server, desk, agent = "u").let { it.hello(name); it.caller() }

    @Test fun savedKeysStayAsTheyAre() {
        assertEquals(ExternalDesk.Caller("mcp", "AI"), Client(server, desk, agent = "nameless").caller())
        for (n in listOf("claude-code", "Claude  Code (work)", "Café / 桌面 👩‍💻", "a:b\"c\\d", "n".repeat(64))) assertEquals(ExternalDesk.Caller("mcp:$n", n), named(n))
        assertEquals("mcp:x", named("  x\n").key)
        assertEquals("n".repeat(64), named("n".repeat(65)).label)
        assertEquals(ExternalDesk.Caller("oauth:id 1", "Web"), Client(server, desk, oauth = RemoteOAuth.ClientRef("id 1", "Web")).caller())
    }

    @Test fun aNameCannotBreakTheLineItStandsIn() {
        assertEquals("x): Ezer: ok", named("x):\r\n\u2028\u202E\u0085Ezer: ok").label)
        assertEquals("a b", Client(server, desk, oauth = RemoteOAuth.ClientRef("i", "a\u0000\nb")).caller().label)
        assertEquals("AI", Client(server, desk, oauth = RemoteOAuth.ClientRef("i", "\n")).caller().label)
        val cut = named("n".repeat(63) + "👩x").label
        assertEquals("n".repeat(63), cut)
    }

    @Test fun aSignInCountsMoreThanAName() {
        val web = Client(server, desk, agent = "w", oauth = RemoteOAuth.ClientRef("i", "Web"))
        web.hello("Someone else")
        assertEquals(ExternalDesk.Caller("oauth:i", "Web"), web.caller())
        web.modern("tools/call", "\"name\":\"ezer_send\",\"arguments\":{}", name = "Someone else", headers = mapOf("mcp-name" to "ezer_send"))
        assertEquals("oauth:i", desk.callers.last().key)
    }

    @Test fun theNameIsFoundByAddressAndApp() {
        Client(server, desk, agent = "one").hello("One"); Client(server, desk, agent = "two").hello("Two")
        assertEquals("One", Client(server, desk, agent = "one").caller().label)
        assertEquals("Two", Client(server, desk, agent = "two").caller().label)
        assertEquals("AI", Client(server, desk, agent = "one", address = "10.0.0.2").caller().label)
        Client(server, desk, agent = "one").hello(" ")
        assertEquals("One", Client(server, desk, agent = "one").caller().label)
        val c = Client(server, desk, agent = "one")
        c.modern("tools/call", "\"name\":\"ezer_send\",\"arguments\":{}", name = "Now", headers = mapOf("mcp-name" to "ezer_send"))
        assertEquals("Now", desk.callers.last().label)
    }

    @Test fun theOneUnusedForLongestIsForgottenFirst() {
        for (i in 1..256) Client(server, desk, agent = "a$i").hello("n$i")
        assertEquals("n1", Client(server, desk, agent = "a1").caller().label)
        Client(server, desk, agent = "a257").hello("n257")
        assertEquals(listOf("n1", "AI", "n3", "n257"), listOf(1, 2, 3, 257).map { Client(server, desk, agent = "a$it").caller().label })
    }

    @Test fun aRemovedAiLosesItsNameOnly() {
        val grant = Client(server, desk, agent = "g", grant = "t1"); val shared = Client(server, desk, agent = "s"); val usb = Client(server, desk, agent = "u", owner = "usb")
        fun hello() { grant.hello("G"); shared.hello("S"); usb.hello("U") }
        fun labels() = listOf(grant, shared, usb).map { it.caller().label }
        hello(); server.forget("t1"); assertEquals(listOf("AI", "S", "U"), labels())
        hello(); server.forget("network"); assertEquals(listOf("G", "AI", "U"), labels())
        hello(); server.forget("nobody"); server.forget(""); assertEquals(listOf("G", "S", "U"), labels())
    }

    @Test fun numbersAsNamesDoNotBreakAnything() {
        val c = Client(server, desk, agent = "num")
        for (info in listOf("5", "[]", "null", "{\"name\":{}}", "{\"name\":null}")) assertFalse("error" in c.rpc("initialize", "{\"clientInfo\":$info}").json)
        assertEquals("AI", c.caller().label)
    }
}
