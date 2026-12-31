package com.shlok.ezer.core.mcp

import com.shlok.ezer.core.engine.remote.ClientHolds
import com.shlok.ezer.core.engine.remote.ConnectionWatch
import com.shlok.ezer.core.engine.remote.ExternalDesk
import com.shlok.ezer.core.engine.remote.HttpRequest
import com.shlok.ezer.core.engine.remote.HttpResponse
import com.shlok.ezer.core.engine.remote.RemoteOAuth
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.util.Base64

class McpDeskToolsTest {
    private val desk = FakeDesk()

    private fun rpc(oauth: RemoteOAuth.ClientRef? = null) = McpRpc(McpDeskTools(desk, oauth), "0.1.test")

    private fun call(name: String, args: String, client: String? = "claude-ai", oauth: RemoteOAuth.ClientRef? = null): JsonObject {
        val meta = client?.let { """"_meta":{"io.modelcontextprotocol/protocolVersion":"${McpRpc.MODERN}","io.modelcontextprotocol/clientInfo":{"name":"$it","version":"1"},"io.modelcontextprotocol/clientCapabilities":{}},""" }.orEmpty()
        val headers = if (client != null) mapOf("mcp-protocol-version" to McpRpc.MODERN, "mcp-method" to "tools/call", "mcp-name" to name) else emptyMap()
        val r: HttpResponse = rpc(oauth).handle(HttpRequest("POST", "/mcp",
            mapOf("content-type" to "application/json", "accept" to "application/json") + headers,
            """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{$meta"name":"$name","arguments":$args}}""".toByteArray(),
            InetAddress.getLoopbackAddress()))
        return Json.parseToJsonElement(r.body.toString(Charsets.UTF_8)).jsonObject["result"]!!.jsonObject
    }

    private fun JsonObject.text() = this["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content

    @Test fun onlyFourToolsAndInstructionsThatHandOverWhatNotHow() {
        val tools = McpDeskTools(desk)
        assertEquals(listOf("ezer_send", "ezer_read", "ezer_file", "ezer_take_over"), tools.definitions().map { it.jsonObject["name"]!!.jsonPrimitive.content })
        assertEquals(McpDeskTools.INSTRUCTIONS, tools.instructions)
        assertTrue(tools.instructions.contains("without expanding it"))
        assertTrue(tools.instructions.contains("Do not add anything the user did not say"))
        assertTrue(tools.instructions.contains("Do not shorten or reword"))
        assertFalse(tools.instructions.contains("phone_"))
        assertFalse(tools.instructions.contains("Payments"))
    }

    @Test fun sendPassesTheWordsAndShowsTheConversationAsText() {
        val r = call("ezer_send", """{"text":"Compare three robot vacuums for me"}""")
        assertFalse(r["isError"]!!.jsonPrimitive.boolean)
        val (caller, text, conversation, new, attachments, waitMs) = desk.sent.single().let { Six(it) }
        assertEquals(ExternalDesk.Caller("mcp:claude-ai", "claude-ai"), caller)
        assertEquals("Compare three robot vacuums for me", text)
        assertEquals(null, conversation)
        assertEquals(false, new)
        assertEquals(emptyList<String>(), attachments)
        assertEquals(ClientHolds.START_MS, waitMs)
        assertTrue(r.text().startsWith("User (via claude-ai): Compare three robot vacuums for me\nEzer: OK, I will look into it."))
        assertTrue(r.text().endsWith("conversation: c1 · cursor: cur1"))
        assertEquals("cur1", r["structuredContent"]!!.jsonObject["cursor"]!!.jsonPrimitive.content)
    }

    @Test fun anAuthorizedClientIsKnownByItsGrantNotItsName() {
        call("ezer_send", """{"text":"hi","new":true}""", oauth = RemoteOAuth.ClientRef("abc", "Claude"))
        val sent = desk.sent.single()
        assertEquals(ExternalDesk.Caller("oauth:abc", "Claude"), sent[0])
        assertEquals(true, sent[3])
    }

    @Test fun readFollowsOneConversationOrListsThemAll() {
        val r = call("ezer_read", """{"conversation":"c1","cursor":"cur1"}""")
        assertEquals(listOf(ExternalDesk.Caller("mcp:claude-ai", "claude-ai"), "c1", "cur1", ClientHolds.START_MS), desk.reads.single())
        assertTrue(r.text().startsWith("(nothing new)"))
        val list = call("ezer_read", "{}").text()
        assertEquals("- c1 · Compare robot vacuums · via Claude · in progress: - task_id t1 · Compare · running\n- c2 · Morning alarm · in Ezer", list)
    }

    @Test fun aChatIsTakenOverAndHandedBack() {
        assertTrue(call("ezer_take_over", "{}").text().startsWith("yours"))
        assertEquals(listOf<Any?>("claude-ai", null), desk.taken.single())
        assertTrue(call("ezer_take_over", """{"done":"Booked it"}""")["isError"]!!.jsonPrimitive.boolean)
        call("ezer_take_over", """{"conversation":"c1","done":"Booked it"}""")
        assertEquals(listOf("claude-ai", "c1", "Booked it"), desk.givenBack.single())
    }

    @Test fun imagesComeBackAsImagesOtherFilesAsChunks() {
        val img = call("ezer_file", """{"conversation":"c1","file_id":"img"}""")
        val content = img["content"]!!.jsonArray
        assertEquals("image", content[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3)), content[1].jsonObject["data"]!!.jsonPrimitive.content)
        val doc = call("ezer_file", """{"conversation":"c1","file_id":"doc","offset":0}""")["structuredContent"]!!.jsonObject
        assertEquals("hello", String(Base64.getDecoder().decode(doc["data"]!!.jsonPrimitive.content)))
        assertEquals(5L, doc["next_offset"]!!.jsonPrimitive.content.toLong())
    }

    @Test fun sendingAFileStartsAnUpload() {
        val r = call("ezer_file", """{"name":"a.pdf","size":10}""")
        assertEquals("u1", r["structuredContent"]!!.jsonObject["upload_id"]!!.jsonPrimitive.content)
        assertEquals(listOf("a.pdf" to 10L), desk.created)
        val next = call("ezer_file", """{"upload_id":"u1","offset":0,"data":"${Base64.getEncoder().encodeToString(ByteArray(4))}"}""")
        assertEquals(4L, next["structuredContent"]!!.jsonObject["next_offset"]!!.jsonPrimitive.content.toLong())
    }

    @Test fun aRefusalIsOneSentenceForTheUser() {
        desk.refuse = "Ezer has no model set up yet; open Ezer settings on the phone."
        val r = call("ezer_send", """{"text":"hi"}""")
        assertTrue(r["isError"]!!.jsonPrimitive.boolean)
        assertEquals("Ezer has no model set up yet; open Ezer settings on the phone.", r.text())
    }

    @Test fun theCallerCannotSetTheWait() {
        val schemas = McpDeskTools(desk).definitions().map { it.jsonObject["inputSchema"]!!.jsonObject["properties"]!!.jsonObject.keys }
        assertTrue(schemas.none { "wait_s" in it })
    }

    @Test fun aClientThatGivesUpIsLetGoAndRemembered() = kotlinx.coroutines.runBlocking {
        val slow = object : ExternalDesk by desk {
            var gaveUp: Long? = null
            override fun holdMs(caller: ExternalDesk.Caller) = 60_000L
            override fun gaveUp(caller: ExternalDesk.Caller, afterMs: Long) { gaveUp = afterMs }
            override suspend fun read(caller: ExternalDesk.Caller, conversation: String, cursor: String?, waitMs: Long): ExternalDesk.Reply {
                kotlinx.coroutines.delay(waitMs)
                return desk.read(caller, conversation, cursor, waitMs)
            }
        }
        val watch = ConnectionWatch { w -> Thread { Thread.sleep(50); w.markGone() }.start() }
        val started = System.nanoTime()
        val failed = runCatching { McpDeskTools(slow, watch = watch).call("ezer_read", Json.parseToJsonElement("""{"conversation":"c1"}""").jsonObject, "x") }
        assertTrue(failed.isFailure)
        assertTrue((System.nanoTime() - started) / 1_000_000 < 5_000)
        assertTrue(slow.gaveUp!! in 40L..5_000L)
    }

    @Test fun holdsAreLearnedPerClientAndKept() {
        val f = java.io.File.createTempFile("holds", ".json").also { it.delete() }
        val holds = ClientHolds(f)
        assertEquals(ClientHolds.START_MS, holds.holdMs("oauth:today"))
        holds.gaveUp("oauth:today", 10_000)
        assertEquals(7_500L, holds.holdMs("oauth:today"))
        holds.gaveUp("oauth:slow", 120_000)
        assertEquals(ClientHolds.START_MS, holds.holdMs("oauth:slow"))
        assertEquals(ClientHolds.START_MS, holds.holdMs("oauth:other"))
        assertEquals(7_500L, ClientHolds(f).holdMs("oauth:today"))
        f.delete()
    }

    @Test fun aStoppedCallDoesNotShortenTheWaitForGood() {
        val holds = ClientHolds()
        holds.gaveUp("mcp:a", 400)
        assertEquals(300L, holds.holdMs("mcp:a"))
        holds.waited("mcp:a", 100)
        assertEquals("An early answer says nothing about longer ones", 300L, holds.holdMs("mcp:a"))
        var waits = 0
        while (holds.holdMs("mcp:a") < ClientHolds.START_MS) { holds.waited("mcp:a", holds.holdMs("mcp:a")); waits++ }
        assertTrue("$waits", waits <= 12)
    }

    @Test fun aClientThatReallyGivesUpEarlyIsSeldomTested() {
        val holds = ClientHolds()
        var cut = 0
        repeat(200) {
            val hold = holds.holdMs("mcp:a")
            if (hold >= 10_000) { cut++; holds.gaveUp("mcp:a", 10_000) } else holds.waited("mcp:a", hold)
        }
        assertTrue("$cut", cut <= 6)
        assertEquals(ClientHolds.START_MS, holds.holdMs("mcp:b"))
    }

    @Test fun theDeskHearsWhenAClientWaitedItOut() = kotlinx.coroutines.runBlocking {
        var waited = -1L
        val told = object : ExternalDesk by desk { override fun waited(caller: ExternalDesk.Caller, ms: Long) { waited = ms } }
        McpDeskTools(told, watch = ConnectionWatch {}).call("ezer_read", Json.parseToJsonElement("""{"conversation":"c1"}""").jsonObject, "x")
        assertTrue(waited >= 0)
    }

    @Test fun throughTheDoorTheGrantedClientReachesTheDesk() {
        val endpoints = com.shlok.ezer.core.engine.remote.RemoteEndpoints(FakeRemoteTasks(), "0.1.test", protocol = McpEndpoint, desk = desk)
        val body = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"ezer_send","arguments":{"text":"Are you there"}}}"""
        val req = HttpRequest("POST", "/mcp", mapOf("content-type" to "application/json", "accept" to "application/json"), body.toByteArray(),
            InetAddress.getLoopbackAddress()).ownedBy(com.shlok.ezer.core.engine.remote.RemoteOwnership.NETWORK, RemoteOAuth.ClientRef("abc", "Claude"))
        val r = Json.parseToJsonElement(endpoints.handle(req).body.toString(Charsets.UTF_8)).jsonObject["result"]!!.jsonObject
        assertFalse(r["isError"]!!.jsonPrimitive.boolean)
        assertEquals(ExternalDesk.Caller("oauth:abc", "Claude"), desk.sent.single()[0])
    }

    private class Six(l: List<Any?>) {
        val a = l[0]; val b = l[1]; val c = l[2]; val d = l[3]; val e = l[4]; val f = l[5]
        operator fun component1() = a
        operator fun component2() = b
        operator fun component3() = c
        operator fun component4() = d
        operator fun component5() = e
        operator fun component6() = f
    }
}
