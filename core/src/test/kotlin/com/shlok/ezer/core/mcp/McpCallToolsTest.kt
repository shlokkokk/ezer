package com.shlok.ezer.core.mcp

import com.shlok.ezer.core.calls.PhoneCallPort
import com.shlok.ezer.core.calls.PhoneCallScene
import com.shlok.ezer.core.calls.PhoneCallTask
import com.shlok.ezer.core.engine.remote.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress

class McpCallToolsTest {
    private var writes = 0
    private var requested: Pair<String, String?>? = null
    private var requestedTask: PhoneCallTask? = null
    private val port = object : PhoneCallPort {
        override suspend fun state() = buildJsonObject { put("phase", "ringing"); put("call_id", "tracked-call") }
        override suspend fun dial(number: String, simId: String?, task: PhoneCallTask?, ownerConversationId: String?): JsonObject {
            writes++; requested = number to simId
            requestedTask = task
            return buildJsonObject { put("ok", true); put("phase", "dialing") }
        }
        override suspend fun answer(callId: String) = dial("answer", callId)
        override suspend fun hangup(callId: String) = dial("hangup", callId)
        override suspend fun takeover() = dial("takeover", null)
    }
    @Test fun callsStayBehindDeviceAccessAndExistingAuthentication() {
        val endpoints = RemoteEndpoints(FakeRemoteTasks(), "test", calls = port)
        val host = RemoteHost(FakeRemoteTasks(), { "test-token" }, 0, false, "test", endpoints = endpoints)
        val body = """{"number":"13800000000"}"""
        fun req(token: String?, origin: String? = null, payload: String = body) = HttpRequest("POST", "/api/v1/calls/dial", buildMap {
            put("content-type", "application/json")
            token?.let { put("authorization", "Bearer $it") }
            origin?.let { put("origin", it) }
        }, payload.toByteArray(), InetAddress.getLoopbackAddress())
        assertEquals(401, host.handle(req(null)).status)
        assertEquals(401, host.handle(req("wrong")).status)
        assertEquals(403, host.handle(req("test-token", "https://example.com")).status)
        assertEquals(404, endpoints.handle(req(null), false).status)
        assertEquals(0, writes)
        assertEquals(200, host.handle(req("test-token")).status)
        assertEquals(1, writes)
        assertEquals("13800000000" to null, requested)
        assertNull(requestedTask)

        val withTask = """{"number":"13800000000","sim_id":"sim-2","task":{"goal":"Confirm what time it closes tonight","questions":["What time do you close today?","How long before closing does entry stop?"],"context":"Today is a holiday","constraints":"Do not book, and do not leave a number"}}"""
        assertEquals(401, host.handle(req(null, payload = withTask)).status)
        assertEquals(404, endpoints.handle(req(null, payload = withTask), false).status)
        assertEquals(1, writes)
        assertEquals(200, host.handle(req("test-token", payload = withTask)).status)
        assertEquals(2, writes)
        assertEquals("13800000000" to "sim-2", requested)
        assertEquals(PhoneCallTask("Confirm what time it closes tonight", listOf("What time do you close today?", "How long before closing does entry stop?"), "Today is a holiday", "Do not book, and do not leave a number"), requestedTask)
        val bad = host.handle(req("test-token", payload = """{"number":"13800000000","api_key":"secret"}"""))
        assertEquals(400, bad.status)
        assertTrue(bad.body.toString(Charsets.UTF_8).contains("invalid_argument"))
        assertEquals(2, writes)
    }

    @Test fun phoneToolsOfferCallsOnlyWithAPort() {
        assertFalse(PhoneTools().has(CallTools.DIAL))
        val phone = PhoneTools(calls = port)
        assertEquals(CallTools(port).tools.map { it.name }, phone.tools.map { it.name })
        assertTrue(phone.has(CallTools.STATE))
    }

    @Test fun credentialsAndBadArgumentTypesNeverReachPhone() = runTest {
        val calls = CallTools(port)
        for (arguments in listOf(
            buildJsonObject { put("number", 13800000000L) },
            buildJsonObject { put("number", "13800000000"); put("sim_id", false) },
            buildJsonObject { put("number", "13800000000"); put("api_key", "secret") },
            buildJsonObject { put("number", "13800000000"); put("task", JsonNull) },
            buildJsonObject { put("number", "13800000000"); putJsonObject("task") { put("goal", "Book a table"); put("api_key", "secret") } },
            buildJsonObject { put("number", "13800000000"); putJsonObject("task") { put("goal", "Check opening hours"); put("questions", true) } },
            buildJsonObject { put("number", "13800000000"); putJsonObject("task") { put("goal", "Check opening hours"); put("context", "w".repeat(1001)) } },
            buildJsonObject { put("number", "13800000000"); putJsonObject("task") { put("goal", "Book a table"); put("scene", "emergency") } },
        )) {
            try { calls.call(CallTools.DIAL, arguments); fail("accepted invalid args") }
            catch (_: RemoteToolError) { }
        }
        assertEquals(0, writes)
        val result = calls.call(CallTools.DIAL, buildJsonObject { put("number", "13800000000"); put("sim_id", "sim-2") })
        assertEquals("13800000000" to "sim-2", requested)
        assertNull(requestedTask)
        assertEquals(JsonPrimitive("dialing"), result["phase"])
        assertFalse(calls.tools.any { it.name.contains("credential") || it.name.contains("enable") })
    }

    @Test fun dialPublishesOptionalTaskWithClosedSchema() {
        val schema = CallTools(port).tools.single { it.name == CallTools.DIAL }.schema
        assertEquals(listOf(JsonPrimitive("number")), schema.getValue("required").jsonArray)
        val task = schema.getValue("properties").jsonObject.getValue("task").jsonObject
        assertEquals(JsonPrimitive(false), task["additionalProperties"])
        assertEquals(listOf(JsonPrimitive("goal")), task.getValue("required").jsonArray)
        val properties = task.getValue("properties").jsonObject
        assertEquals(setOf("goal", "questions", "context", "constraints", "scene"), properties.keys)
        assertEquals(PhoneCallScene.entries.map { JsonPrimitive(it.id) }, properties.getValue("scene").jsonObject.getValue("enum").jsonArray)
        assertEquals(JsonPrimitive(8), properties.getValue("questions").jsonObject["maxItems"])
    }

    @Test fun answerAndHangupRequireAndForwardTheExactCallId() = runTest {
        val calls = CallTools(port)
        val id = calls.call(CallTools.STATE, buildJsonObject {}).getValue("call_id").jsonPrimitive.content
        for (tool in listOf(CallTools.ANSWER, CallTools.HANGUP)) {
            val schema = calls.tools.single { it.name == tool }.schema
            assertEquals(listOf(JsonPrimitive("call_id")), schema.getValue("required").jsonArray)
            val before = writes
            for (arguments in listOf(
                buildJsonObject {},
                buildJsonObject { put("call_id", 123) },
                buildJsonObject { putJsonObject("call_id") { put("id", id) } },
                buildJsonObject { put("call_id", " ") },
            )) {
                try { calls.call(tool, arguments); fail("accepted invalid call_id") }
                catch (_: RemoteToolError) { }
            }
            assertEquals(before, writes)
            calls.call(tool, buildJsonObject { put("call_id", id) })
            assertEquals(before + 1, writes)
            assertEquals(tool.substringAfterLast('_') to id, requested)
        }
    }
}
