package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.agent.FailureCode
import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.loop.NothingDone
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.run.RunInbox
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A task that ends with words only, although something had to be done. */
class NothingDoneTest {
    private fun said(text: String) = ModelReply(listOf(Part.Text(text)), StopReason.EndTurn, null)
    private fun did(name: String, args: String = "{}") = ModelReply(listOf(Part.ToolCall("c1", name, args)), StopReason.ToolUse, null)
    private fun goals(vararg names: String) = "<task_progress>{\"criteria\":[${names.joinToString(",") { "\"$it\"" }}]}</task_progress>"

    private suspend fun run(model: FakeModel, goal: String, from: RunOrigin = RunOrigin.Ui, note: String? = null): TaskState {
        val spec = RunSpec(RunId("r1"), goal, "chat", emptyList(), RunProvenance(from, if (from == RunOrigin.Trigger) Attendance.Unattended else Attendance.Present))
        return AgentLoop(model, toolDispatcher(FakeScreen(), runSpec = spec), "BASE", deskNote = note).run(spec, RunInbox())
    }

    private fun FakeModel.wasTold(turn: Int) = requests[turn].any { m -> m.parts.any { it is Part.Text && "nothing has happened yet" in it.text } }

    @Test fun aScheduledCallThatIsOnlyTalkedAboutIsNotDone() = runTest {
        val model = FakeModel(said("Dialing them to say hello." + goals("Call and greet")), said("Dialing now."))
        val end = run(model, "call the clinic and say hello", RunOrigin.Trigger) as TaskState.Failed
        assertEquals(FailureCode.NothingDone("Dialing now."), end.code)
        assertTrue("the person reads what the model said", "Dialing now." in end.reason)
        assertTrue(model.wasTold(1))
    }

    @Test fun onceRemindedItDoesIt() = runTest {
        val model = FakeModel(said("Opening it now."), did("phone_observe"), said("It is open."))
        assertEquals("It is open.", (run(model, "open the clock app") as TaskState.Succeeded).answer)
        assertEquals(3, model.requests.size)
    }

    @Test fun whatTheModelCannotDoIsSaid() = runTest {
        val model = FakeModel(said("Calling."), did("end_not_done", """{"message":"Calls are not set up"}"""))
        assertEquals("Calls are not set up", (run(model, "please call the clinic") as TaskState.Failed).reason)
    }

    @Test fun anOrdinaryQuestionCostsNothingMore() = runTest {
        val model = FakeModel(said("Paris."))
        assertEquals("Paris.", (run(model, "What is the capital of France?") as TaskState.Succeeded).answer)
        assertEquals(1, model.requests.size)
    }

    @Test fun aScheduleThatOnlyWantsWordsKeepsThem() = runTest {
        for (goal in listOf("Send me a quote", "Write a short poem", "Schreibe mir ein Gedicht")) {
            val model = FakeModel(said("Roses are red."), said("Roses are red."))
            val end = run(model, goal, RunOrigin.Trigger) as TaskState.Succeeded
            assertEquals("Roses are red.", end.answer)
            assertFalse(goal, end.doubtful)
        }
    }

    @Test fun goalsThatStayOpenAreNamedInAnyLanguage() = runTest {
        val model = FakeModel(said("Ich rufe an." + goals("Anruf")), said("Ich rufe jetzt an."))
        val end = run(model, "Ruf in der Praxis an", RunOrigin.Trigger) as TaskState.Succeeded
        assertTrue(end.doubtful)
        assertEquals(listOf("Anruf"), end.unconfirmed)
    }

    @Test fun workFromTheFrontDeskIsRemindedToo() = runTest {
        val model = FakeModel(said("Rufe an."), said("Rufe an."))
        run(model, "Ruf an", note = "They want a call")
        assertTrue(model.wasTold(1))
    }

    @Test fun whatAsksForAnAct() {
        for (yes in listOf(
            "call the clinic", "Please call the clinic", "can you call the clinic now", "Hey, message Tarn hello", "open WhatsApp and send hello", "turn on the torch", "set an alarm for 6",
            "set a 5 minute timer", "WhatsApp Tarn that I am late", "reply to the last mail", "ok now dial 12345",
        )) assertTrue(yes, NothingDone.asksForAct(yes))
        for (no in listOf(
            "send me a quote", "text ideas for a birthday", "email template for leave", "call me Captain", "what is an open question", "What does call mean?", "callous people", "message", "Write a poem",
            "how do I turn on the torch", "call center script", "",
        )) assertFalse(no, NothingDone.asksForAct(no))
    }
}
