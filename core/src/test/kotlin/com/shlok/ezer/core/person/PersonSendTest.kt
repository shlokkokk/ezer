package com.shlok.ezer.core.person

import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.core.action.ApprovalSettings
import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.loop.SpeedFlags
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.engine.run.RunInbox
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.testing.answerReply
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whole tasks: what is sent, and what the user is asked, when a name fits two people. */
@OptIn(ExperimentalCoroutinesApi::class)
class PersonSendTest {
    private class Chat(var title: String) : ScreenPort {
        val sentTo = mutableListOf<String>()
        private var reads = 0
        private fun el(ref: String, role: String, name: String, b: List<Int>) = UiElement(ref, role, name, 0, 0, b, null, role == "button", role == "edit", false)
        private fun read(id: String) = ScreenSnapshot(id, "com.chat", listOf(
            el("@e1", "text", title, listOf(100, 0, 999, 80)), el("@e2", "edit", "hello", listOf(0, 900, 790, 999)),
            el("@e3", "button", "Send", listOf(800, 900, 990, 990)),
        ), 1080, 2400)
        override suspend fun snapshot() = read("s${++reads}")
        override suspend fun peek() = read("p$reads")
        override suspend fun screenshotPng(): ByteArray? = null
        override suspend fun tapRef(ref: String, snapshotId: String): ActionResult { if (ref == "@e3") sentTo += title; return ActionResult.Ok(changed = true) }
        override suspend fun tapXY(x: Int, y: Int) = ActionResult.Ok(changed = true)
        override suspend fun typeText(ref: String?, snapshotId: String?, text: String) = ActionResult.Ok(changed = true)
        override suspend fun clearText(ref: String?, snapshotId: String?) = ActionResult.Ok()
        override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean) = ActionResult.Ok()
        override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = ActionResult.Ok()
        override suspend fun back() = ActionResult.Ok()
        override suspend fun pressKey(keyCode: Int) = ActionResult.Ok()
        override suspend fun openApp(packageName: String, cold: Boolean) = ActionResult.Ok()
        override suspend fun waitStable(timeoutMs: Long) = true
        override suspend fun listApps() = listOf("com.chat" to "Chat")
    }

    private object Phone : PeoplePort {
        override suspend fun contacts() = listOf(Person("Nora", listOf("+91 98765 43210"), "1"), Person("Nora -", listOf("+91 91234 56789"), "2"))
        override fun remembered(said: String, app: String): Chosen? = null
        override fun remember(said: String, app: String, chosen: Chosen) = Unit
        override fun question(said: String, similar: Boolean, text: String) = "Which $said? $text"
        override fun option(person: Person) = person.name
        override val nobody = "None of these"
        override fun alwaysSend(people: List<Person>) = Triple("Always?", "Yes", "No")
        override fun secret(text: String) = Triple("Secret: $text", "Go on", "No")
        override fun outside(to: String, text: String) = Triple("Outside $to? $text", "Go on", "No")
    }

    private var seq = 0
    private fun call(name: String, args: String = "{}") = ModelReply(listOf(Part.ToolCall("a${++seq}", name, args)), StopReason.ToolUse, null)
    private fun send() = call("phone_tap", """{"ref":"@e3","snapshotId":"s1"}""")
    private fun FakeModel.lastAnswer() = requests.last().last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().first().content

    private fun loop(m: FakeModel, s: Chat, mode: ApprovalMode, spec: RunSpec? = null): AgentLoop {
        val said = UserUtterances().apply { add("say hello to nora") }
        val tools = if (spec == null) toolDispatcher(s, utterances = said, people = Phone) else toolDispatcher(s, utterances = said, people = Phone, runSpec = spec)
        return AgentLoop(m, tools, "BASE", confirmations = ConfirmationGate(), approvals = ApprovalSettings { mode }, flags = SpeedFlags(batchSteps = true))
    }

    private suspend fun TestScope.answering(l: AgentLoop, vararg answers: String, spec: RunSpec? = null): List<String> {
        val run = async { spec?.let { l.run(it, RunInbox()) } ?: l.run("say hello to nora") }
        val asked = answers.map { a ->
            advanceTimeBy(60_000)
            val q = l.state.value as? TaskState.WaitingInput ?: error("No question: ${l.state.value}")
            l.answerInput(a)
            q.prompt
        }
        advanceTimeBy(60_000)
        assertTrue("One more question: ${l.state.value}", l.state.value !is TaskState.WaitingInput && l.state.value !is TaskState.WaitingConfirmation)
        run.await()
        return asked
    }

    @Test fun oneQuestionInEveryModeAndThenItIsSent() = runTest {
        for (mode in ApprovalMode.entries - ApprovalMode.Preview) {
            val s = Chat("Nora -")
            assertEquals("$mode", listOf("Which nora? hello"), answering(loop(FakeModel(call("phone_observe"), send(), answerReply("Done")), s, mode), "Nora -"))
            assertEquals("$mode", listOf("Nora -"), s.sentTo)
        }
    }

    @Test fun theOtherOneIsNeverWrittenTo() = runTest {
        for (mode in ApprovalMode.entries) {
            val s = Chat("Nora -"); val m = FakeModel(call("phone_observe"), send(), send(), answerReply("Not sent"))
            answering(loop(m, s, mode), "Nora")
            assertEquals("$mode", emptyList<String>(), s.sentTo)
            assertTrue(m.lastAnswer(), "+91 98765 43210" in m.lastAnswer())
        }
    }

    @Test fun anotherChatOpenedMeanwhileStopsIt() = runTest {
        val s = Chat("Nora -"); val l = loop(FakeModel(call("phone_observe"), send(), answerReply("Not sent")), s, ApprovalMode.Balanced)
        val run = async { l.run("say hello to nora") }
        advanceTimeBy(60_000)
        assertTrue(l.state.value is TaskState.WaitingInput)
        s.title = "Nora"
        l.answerInput("Nora -")
        advanceUntilIdle(); run.await()
        assertEquals(emptyList<String>(), s.sentTo)
    }

    private val dash = Person("Nora -", listOf("+91 91234 56789"), "2")
    private fun plan(people: List<Person>, allowed: Boolean = false) = RunSpec(RunId("r"), "say hello to nora", "c",
        provenance = RunProvenance(RunOrigin.Trigger, Attendance.Unattended), people = people, sendsAllowed = allowed)

    @Test fun aPlanThatKnowsThePersonNeverStopsToAsk() = runTest {
        val s = Chat("Nora -"); val spec = plan(listOf(dash))
        answering(loop(FakeModel(call("phone_observe"), send(), answerReply("Done")), s, ApprovalMode.Balanced, spec), spec = spec)
        assertEquals(listOf("Nora -"), s.sentTo)
    }

    @Test fun aPlanNeverWritesToTheOtherOne() = runTest {
        val s = Chat("Nora"); val spec = plan(listOf(dash)); val m = FakeModel(call("phone_observe"), send(), answerReply("Not sent"))
        answering(loop(m, s, ApprovalMode.Autonomous, spec), spec = spec)
        assertEquals(emptyList<String>(), s.sentTo)
        assertTrue(m.lastAnswer(), "Nora -, +91 91234 56789" in m.lastAnswer())
    }

    @Test fun aPlanAllowedOnceWritesInAskFirstWithoutAsking() = runTest {
        for (allowed in listOf(true, false)) {
            val s = Chat("Nora -"); val spec = plan(listOf(dash), allowed)
            answering(loop(FakeModel(call("phone_observe"), send(), answerReply("Done")), s, ApprovalMode.Ask, spec), spec = spec)
            assertEquals(if (allowed) listOf("Nora -") else emptyList(), s.sentTo)
        }
    }

    @Test fun withNobodyThereNothingIsSent() = runTest {
        val s = Chat("Nora -"); val m = FakeModel(call("phone_observe"), send(), answerReply("Not sent"))
        val spec = RunSpec(RunId("r"), "say hello to nora", "c", provenance = RunProvenance(RunOrigin.Trigger, Attendance.Unattended))
        answering(loop(m, s, ApprovalMode.Autonomous, spec), spec = spec)
        assertEquals(emptyList<String>(), s.sentTo)
        assertTrue(m.lastAnswer(), "person_unclear" in m.lastAnswer())
    }
}
