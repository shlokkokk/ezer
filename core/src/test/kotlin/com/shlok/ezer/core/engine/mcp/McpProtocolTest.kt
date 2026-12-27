package com.shlok.ezer.core.engine.mcp

import com.shlok.ezer.core.engine.mcp.Client.Companion.MISSING
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class McpProtocolTest {
    private val desk = NotingDesk()
    private val client = Client(McpServer(), desk)
    private val ping = """{"jsonrpc":"2.0","id":1,"method":"ping"}"""

    @Test fun onlyPostIsTakenAndClientsAreToldSo() {
        for (m in listOf("GET", "DELETE", "PUT", "HEAD")) {
            val r = client.raw(ByteArray(0), method = m)
            assertEquals(405, r.status)
            assertEquals("POST", r.http.headers["Allow"])
            assertNull(r.json["id"])
        }
    }

    @Test fun contentTypeAndAcceptAreCheckedBeforeTheBody() {
        for (t in listOf("application/json; charset=utf-8", "APPLICATION/JSON", " application/json ;x")) assertEquals(200, client.post(ping, mapOf("Content-Type" to t)).status)
        for (t in listOf(MISSING, "", "text/plain", "application/jsonp")) assertEquals(415, client.post("broken", mapOf("Content-Type" to t)).status)
        for (a in listOf("application/json", "*/*", "application/*", "TEXT/event-stream", "text/html, */*;q=0.1")) assertEquals(200, client.post(ping, mapOf("Accept" to a)).status)
        for (a in listOf("", "text/html")) assertEquals(406, client.post("broken", mapOf("Accept" to a)).status)
        assertEquals(415, client.post(ping, mapOf("Accept" to "text/html", "Content-Type" to "text/plain")).status)
    }

    @Test fun theAnswerIsAlwaysOneJsonObjectWithoutASession() {
        val r = client.post(ping, mapOf("Accept" to "text/event-stream"))
        assertEquals(mapOf("Content-Type" to "application/json"), r.http.headers)
        assertEquals("""{"jsonrpc":"2.0","id":1,"result":{}}""", r.text)
    }

    @Test fun brokenMessagesAreRefusedAndNeverCrash() {
        for (b in listOf("", "{", "}", "[".repeat(200_000), """{"a":""".repeat(100_000))) assertEquals(Protocol.PARSE_ERROR, client.post(b).code)
        val deep = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"ezer_send","arguments":{"text":${"[".repeat(50_000)}${"]".repeat(50_000)}}}}"""
        assertTrue(client.post(deep).status in listOf(200, 400))
        for (b in listOf("[]", "[$ping]", "5", "null", "\"x\"", "{}", """{"jsonrpc":2.0,"id":1,"method":"ping"}""", """{"jsonrpc":"1.0","id":1,"method":"ping"}""",
            """{"jsonrpc":"2.0","id":1}""", """{"jsonrpc":"2.0","id":1,"method":7}""")) {
            val r = client.post(b)
            assertEquals(b, 400 to Protocol.INVALID_REQUEST, r.status to r.code)
        }
        assertEquals(emptyList<String>(), desk.calls)
        assertEquals(emptyList<String?>(), client.seen)
    }

    @Test fun theIdComesBackAsItWas() {
        for (id in listOf("1", "-7", "1.5", "0", "1e3", "123456789012345678901234567890", "\"a\"", "\"\"", "\"é\\\"\\n\"")) {
            assertEquals(client.post("""{"id":$id}""").status, 400)
            val r = client.rpc("ping", id = id)
            assertTrue(r.text, r.text.contains("\"id\":$id,"))
        }
        for (id in listOf("null", "true", "{}", "[1]", "NaN", "1f", "0x1p3", "01", "+1", "Infinity", "\"${"x".repeat(5_000)}\"")) {
            val r = client.rpc("ping", id = id)
            assertEquals(id, 400 to Protocol.INVALID_REQUEST, r.status to r.code)
            assertNull(r.json["id"])
        }
    }

    @Test fun notificationsAndRepliesRunNothing() {
        for (m in listOf("notifications/initialized", "notifications/cancelled", "nope", "tools/call", "initialize")) {
            val r = client.post("""{"jsonrpc":"2.0","method":"$m","params":{"name":"ezer_send","arguments":{"text":"a"}}}""")
            assertEquals(202 to 0, r.status to r.http.body.size)
        }
        assertEquals(List<String?>(5) { null }, client.seen)
        for (b in listOf("result", "error")) assertEquals(202, client.post("""{"jsonrpc":"2.0","id":1,"$b":{}}""").status)
        assertEquals(5, client.seen.size)
        assertEquals(emptyList<String>(), desk.calls)
    }

    @Test fun initializeAgreesOnAnOlderVersion() {
        fun asked(v: String) = client.rpc("initialize", """{"protocolVersion":$v}""", headers = mapOf("MCP-Protocol-Version" to "nonsense")).result
        for (v in Protocol.OLDER) assertEquals(v, asked("\"$v\"")["protocolVersion"]!!.jsonPrimitive.content)
        for (v in listOf("\"2024-01-01\"", "\"$MODERN\"", "null", "5", "{}")) assertEquals(V, asked(v)["protocolVersion"]!!.jsonPrimitive.content)
        val r = asked("\"$V\"")
        assertEquals("""{"tools":{"listChanged":false}}""", r["capabilities"].toString())
        assertEquals("""{"name":"ezer","title":"Ezer","version":"9.9"}""", r["serverInfo"].toString())
        assertEquals(ToolCatalog.INSTRUCTIONS, r["instructions"]!!.jsonPrimitive.content)
    }

    @Test fun olderClientsNeedNoVersionHeaderButAWrongOneIsRefused() {
        assertEquals(200, client.rpc("tools/list").status)
        for (v in Protocol.OLDER) assertEquals(200, client.rpc("tools/list", headers = mapOf("MCP-Protocol-Version" to v)).status)
        val r = client.rpc("tools/list", headers = mapOf("MCP-Protocol-Version" to "2024-11-05"))
        assertEquals(400 to Protocol.UNSUPPORTED_VERSION, r.status to r.code)
        val data = r.json["error"]!!.jsonObject["data"]!!.jsonObject
        assertEquals(Protocol.SUPPORTED, data["supported"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("2024-11-05", data["requested"]!!.jsonPrimitive.content)
        val modern = client.rpc("tools/list", headers = mapOf("MCP-Protocol-Version" to MODERN))
        assertEquals(400 to Protocol.INVALID_PARAMS, modern.status to modern.code)
    }

    @Test fun everyVersionThatIsOfferedAlsoWorksInMeta() {
        for (v in Protocol.SUPPORTED) assertEquals(v, 200, client.modern("tools/list", version = v).status)
        assertEquals(Protocol.UNSUPPORTED_VERSION, client.modern("ping", version = "2099-01-01").code)
        assertEquals(Protocol.HEADER_MISMATCH, client.modern("ping", version = V, headers = mapOf("mcp-protocol-version" to MODERN)).code)
    }

    @Test fun modernHeadersMustMatchTheMessage() {
        val call = "\"name\":\"ezer_send\",\"arguments\":{\"text\":\"a\"}"
        fun code(vararg h: Pair<String, String>) = client.modern("tools/call", call, headers = mapOf("mcp-name" to "ezer_send") + h).let { it.status to it.code }
        val wrong = 400 to Protocol.HEADER_MISMATCH
        for (h in listOf("mcp-protocol-version", "mcp-method", "mcp-name")) for (v in listOf(MISSING, "", "other")) assertEquals(h, wrong, code(h to v))
        for (v in listOf("=?base64?***?=", "=?base64??=", "=?base64?=")) assertEquals(wrong, code("mcp-name" to v))
        assertEquals(emptyList<String>(), desk.calls)
        assertEquals(200 to null, code("mcp-name" to "=?base64?${Base64.getEncoder().encodeToString("ezer_send".toByteArray())}?="))
        assertEquals(1, desk.calls.size)
        val bare = """{"_meta":{"${Protocol.META_VERSION}":"$MODERN"}}"""
        assertEquals(Protocol.INVALID_PARAMS, client.rpc("ping", bare, headers = mapOf("mcp-protocol-version" to MODERN, "mcp-method" to "ping")).code)
    }

    @Test fun modernResultsSayWhoAnswersAndOnlyListsMayBeKept() {
        for (m in listOf("server/discover", "tools/list", "ping", "tools/call")) {
            val r = client.modern(m, if (m == "tools/call") "\"name\":\"ezer_read\"" else "", headers = mapOf("mcp-name" to "ezer_read")).result
            assertEquals("complete", r["resultType"]!!.jsonPrimitive.content)
            assertEquals("ezer", r["_meta"]!!.jsonObject[Protocol.META_SERVER]!!.jsonObject["name"]!!.jsonPrimitive.content)
            assertEquals(m, m in Protocol.CACHEABLE, "ttlMs" in r && "cacheScope" in r)
        }
        assertEquals(Protocol.SUPPORTED, client.modern("server/discover").result["supportedVersions"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertFalse("ttlMs" in client.rpc("tools/list").result)
    }

    @Test fun unknownMethodsAndToolsAreProtocolErrorsOfEachKind() {
        assertEquals(200 to Protocol.METHOD_NOT_FOUND, client.rpc("nope").let { it.status to it.code })
        assertEquals(200 to Protocol.METHOD_NOT_FOUND, client.rpc("server/discover").let { it.status to it.code })
        assertEquals(404 to Protocol.METHOD_NOT_FOUND, client.modern("nope").let { it.status to it.code })
        for (p in listOf("{}", """{"name":7}""", """{"name":"x"}""", """{"name":"ezer_send","arguments":[1]}""", """{"name":"ezer_send","arguments":"a"}"""))
            assertEquals(200 to Protocol.INVALID_PARAMS, client.rpc("tools/call", p).let { it.status to it.code })
        assertEquals(400 to Protocol.INVALID_PARAMS, client.modern("tools/call", "\"name\":\"x\"", headers = mapOf("mcp-name" to "x")).let { it.status to it.code })
        for (p in listOf("[]", "5", "\"a\"")) assertEquals(400 to Protocol.INVALID_PARAMS, client.rpc("ping", p).let { it.status to it.code })
        assertEquals(200, client.rpc("ping", "null").status)
        val long = client.rpc("n".repeat(200_000))
        assertTrue(long.http.body.size < 1_000)
    }

    @Test fun activityCountsNamedAndNamelessRequests() {
        client.hello("a"); client.rpc("ping"); client.rpc("nope"); client.modern("nope", name = "b"); client.modern("ping", name = null)
        client.rpc("tools/list", headers = mapOf("MCP-Protocol-Version" to "x"))
        assertEquals(listOf("a", null, "b", null), client.seen)
    }

    @Test fun withoutADeskTheUserIsAskedToOpenEzer() {
        client.desk = null
        assertTrue("open Ezer on the phone" in client.hello("a").result["instructions"]!!.jsonPrimitive.content)
        assertEquals(JsonArray(emptyList()), client.rpc("tools/list").result["tools"])
        assertEquals(Protocol.INVALID_PARAMS, client.tool("ezer_send", """{"text":"a"}""").code)
    }

    @Test fun refusalsKeepTheirStatusAndHeaders() {
        val h = mapOf("WWW-Authenticate" to "Bearer resource_metadata=\"https://x\"", "Retry-After" to "3")
        val r = Answered(McpServer().rejected(401, "Missing or wrong access token", h))
        assertEquals(401 to Protocol.INVALID_REQUEST, r.status to r.code)
        assertEquals(h + ("Content-Type" to "application/json"), r.http.headers)
        assertNull(r.json["id"])
    }

    @Test fun aFailingCounterDoesNotBreakTheConnection() {
        val problems = ArrayList<Throwable>()
        val server = McpServer(onProblem = { problems += it; error("log is full") })
        val req = com.shlok.ezer.core.engine.remote.HttpRequest("POST", "/mcp", mapOf("content-type" to "application/json"), ping.toByteArray(), java.net.InetAddress.getLoopbackAddress())
        val r = Answered(server.handle(req, com.shlok.ezer.core.engine.remote.RemoteTaskService(untouchedTasks), com.shlok.ezer.core.engine.remote.PhoneTools(), desk, "1") { error("/data/secret") })
        assertEquals(500 to Protocol.INTERNAL_ERROR, r.status to r.code)
        assertFalse("/data" in r.text)
        assertEquals(1, problems.size)
    }
}
