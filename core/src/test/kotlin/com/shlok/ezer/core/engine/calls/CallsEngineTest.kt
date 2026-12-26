package com.shlok.ezer.core.engine.calls

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.calls.PhoneCallPort
import com.shlok.ezer.core.calls.PhoneCallScene
import com.shlok.ezer.core.calls.PhoneCallTask
import com.shlok.ezer.core.calls.PhoneCallTemplate
import com.shlok.ezer.core.tool.ArgError
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.ToolContext
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallsEngineTest {
    private class FakeCallPort(private val templates: List<PhoneCallTemplate> = emptyList()) : PhoneCallPort {
        var lastDialNumber: String? = null
        var lastDialTask: PhoneCallTask? = null
        var lastOwner: String? = null
        var lastCallId: String? = null

        override suspend fun state(): JsonObject = buildJsonObject { put("ok", true); put("state", "idle") }
        override suspend fun dial(number: String, simId: String?, task: PhoneCallTask?, ownerConversationId: String?): JsonObject {
            lastDialNumber = number
            lastDialTask = task
            lastOwner = ownerConversationId
            return buildJsonObject { put("ok", true); put("dialed", number) }
        }
        override suspend fun answer(callId: String): JsonObject {
            lastCallId = callId
            return buildJsonObject { put("ok", true) }
        }
        override suspend fun hangup(callId: String): JsonObject {
            lastCallId = callId
            return buildJsonObject { put("ok", true) }
        }
        override suspend fun takeover(): JsonObject = buildJsonObject { put("ok", true) }
        override fun callTemplates(): List<PhoneCallTemplate> = templates
    }

    @Test
    fun parseValidTask() {
        val el = buildJsonObject {
            put("goal", "Book a table for two")
            putJsonArray("questions") { add(JsonPrimitive("Is patio open?")) }
            put("context", "Birthday dinner")
            put("constraints", "No deposit")
            put("scene", "restaurant")
        }
        val task = CallTaskCodec.parse(el)
        assertNotNull(task)
        assertEquals("Book a table for two", task!!.goal)
        assertEquals(listOf("Is patio open?"), task.questions)
        assertEquals(PhoneCallScene.Restaurant, task.scene)
    }

    @Test(expected = ArgError::class)
    fun parseRejectsUnknownField() {
        CallTaskCodec.parse(buildJsonObject {
            put("goal", "Test")
            put("extra", "nope")
        })
    }

    @Test(expected = ArgError::class)
    fun parseRejectsInvalidScene() {
        CallTaskCodec.parse(buildJsonObject {
            put("goal", "Test")
            put("scene", "unknown_scene")
        })
    }

    @Test(expected = ArgError::class)
    fun parseRejectsTooManyQuestions() {
        CallTaskCodec.parse(buildJsonObject {
            put("goal", "Test")
            put("questions", JsonArray((1..9).map { JsonPrimitive("Q$it") }))
        })
    }

    @Test
    fun dialApprovalAndPreauthorization() {
        val cap = PhoneCallsEngineCapability(FakeCallPort(), ownerConversationId = "conv-1", preauthorizedCallNumber = "+1 555-0100")
        val dial = cap.tools().first { it.def.name == "phone_call_dial" }

        val authArgs = buildJsonObject { put("number", "+15550100") }
        val authRisk = dial.approvalRisk(authArgs)
        assertEquals(ActionRisk.External, authRisk.kind)
        assertTrue(authRisk.quiet)
        assertNull(dial.recipient(authArgs))

        val otherArgs = buildJsonObject {
            put("number", "+15550199")
            putJsonObject("task") { put("goal", "Ask hours") }
        }
        val otherRisk = dial.approvalRisk(otherArgs)
        assertEquals(ActionRisk.Irreversible, otherRisk.kind)
        assertNotNull(otherRisk.ask)
        assertEquals("+15550199", dial.recipient(otherArgs)?.id)
    }

    @Test
    fun dialExecutesWithOwnerAndTask() = runTest {
        val port = FakeCallPort()
        val cap = PhoneCallsEngineCapability(port, ownerConversationId = "conv-42")
        val ctx = ToolContext()
        cap.onTaskStart(ctx)
        val dial = cap.tools().first { it.def.name == "phone_call_dial" }
        val args = Args(dial.def, buildJsonObject {
            put("number", "+15550123")
            putJsonObject("task") { put("goal", "Check opening time") }
        })
        dial.execute(args, ctx)
        assertEquals("+15550123", port.lastDialNumber)
        assertEquals("conv-42", port.lastOwner)
        assertEquals("Check opening time", port.lastDialTask?.goal)
    }

    @Test
    fun renderTemplatesFiltersBlankAndClipsSafely() {
        val rendered = PhoneCallsEngineCapability.renderTemplates(
            listOf(
                PhoneCallTemplate("", "ignored"),
                PhoneCallTemplate("Haircut\nInject", "Book Friday\nafternoon", scene = PhoneCallScene.Salon, number = "555-0101\n999", contact = "Studio\nBot"),
            ),
        )
        assertNotNull(rendered)
        assertTrue(rendered!!.contains("Haircut Inject [scene: salon] (number: 555-0101 999, contact: Studio Bot): Book Friday afternoon"))
    }

    @Test
    fun answerHangupTakeoverAndStateApprovalRisks() {
        val cap = PhoneCallsEngineCapability(FakeCallPort())
        val byName = cap.tools().associateBy { it.def.name }
        assertEquals(ActionRisk.Read, byName.getValue("phone_call_state").approvalRisk(buildJsonObject {}).kind)
        assertEquals(ActionRisk.Read, byName.getValue("phone_call_takeover").approvalRisk(buildJsonObject {}).kind)
        val answerRisk = byName.getValue("phone_call_answer").approvalRisk(buildJsonObject { put("call_id", "c1") })
        assertEquals(ActionRisk.Irreversible, answerRisk.kind)
        assertTrue(answerRisk.quiet)
        val hangupRisk = byName.getValue("phone_call_hangup").approvalRisk(buildJsonObject { put("call_id", "c1") })
        assertEquals(ActionRisk.Irreversible, hangupRisk.kind)
        assertTrue(hangupRisk.quiet)
        assertEquals(ActionRisk.Read, byName.getValue("phone_call_dial").approvalRisk(buildJsonObject { put("number", "1") }).kind)
    }
}
