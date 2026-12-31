package com.shlok.ezer.core.calls

import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.run.RunInbox
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.run.DeliveryState
import com.shlok.ezer.core.run.Interaction
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.screen.vision.LocScreen
import com.shlok.ezer.core.testing.answerReply
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteDialApprovalTest {
    private class Calls : PhoneCallPort {
        val done = mutableListOf<String>()
        override suspend fun state() = JsonObject(emptyMap())
        override suspend fun dial(number: String, simId: String?, task: PhoneCallTask?, ownerConversationId: String?): JsonObject { done += "dial $number"; return JsonObject(emptyMap()) }
        override suspend fun answer(callId: String): JsonObject { done += "answer $callId"; return JsonObject(emptyMap()) }
        override suspend fun hangup(callId: String): JsonObject { done += "hangup $callId"; return JsonObject(emptyMap()) }
        override suspend fun takeover() = JsonObject(emptyMap())
    }

    
    private class Chat : Interaction {
        val asks = mutableListOf<Delivery.Ask>()
        override val remote = true
        override suspend fun publish(ask: Delivery.Ask): DeliveryState { asks += ask; return DeliveryState.Delivered }
        override fun resolved(askId: String) = Unit
    }

    private var seq = 0
    private fun call(name: String, args: String) = ModelReply(listOf(Part.ToolCall("c${++seq}", name, args)), StopReason.ToolUse, null)
    private fun dial() = call("phone_call_dial", """{"number":"10086"}""")
    private fun FakeModel.result(i: Int): JsonObject =
        Json.parseToJsonElement(requests[i].last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().first().content).jsonObject

    private fun loop(m: FakeModel, calls: Calls, interaction: Interaction? = null) = if (interaction == null)
        AgentLoop(m, toolDispatcher(LocScreen(), phoneCalls = calls), "BASE", confirmations = ConfirmationGate())
    else AgentLoop(m, toolDispatcher(LocScreen(), phoneCalls = calls), "BASE", confirmations = ConfirmationGate(), interaction = interaction)

    private fun spec(origin: RunOrigin, attendance: Attendance) = RunSpec(RunId("r"), "Make a call", "th", provenance = RunProvenance(origin, attendance))

    @Test fun ownerChannelTaskAsksInTheChatAndDialsAfterOne() = runTest {
        val calls = Calls()
        val chat = Chat()
        val l = loop(FakeModel(dial(), call("phone_call_hangup", """{"call_id":"x"}"""), answerReply("Done")), calls, chat)
        val run = async { l.run(spec(RunOrigin.Channel, Attendance.Reachable), RunInbox()) }
        runCurrent()
        assertTrue(l.state.value is TaskState.WaitingConfirmation)
        assertTrue(chat.asks.single().text, "10086" in chat.asks.single().text)
        l.answerConfirmation(true)
        run.await()
        assertEquals(listOf("dial 10086", "hangup x"), calls.done)
    }

    @Test fun scheduledTaskAsksTheBoundChatOrHoldsTheCall() = runTest {
        val chat = Chat()
        val asked = Calls()
        val l = loop(FakeModel(dial(), answerReply("Done")), asked, chat)
        val run = async { l.run(spec(RunOrigin.Trigger, Attendance.Unattended), RunInbox()) }
        runCurrent()
        assertEquals(1, chat.asks.size)
        l.answerConfirmation(false)
        run.await()
        assertEquals(emptyList<String>(), asked.done)
        val held = Calls()
        val m = FakeModel(dial(), answerReply("Done"))
        loop(m, held).run(spec(RunOrigin.Trigger, Attendance.Unattended), RunInbox())
        assertEquals(emptyList<String>(), held.done)
        assertEquals("approval_unavailable", m.result(1)["error"]!!.jsonPrimitive.content)
    }
}
