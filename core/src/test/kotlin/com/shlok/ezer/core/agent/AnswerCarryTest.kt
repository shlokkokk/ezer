package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.talk.AnswerCarry
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.testing.answerReply
import com.shlok.ezer.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerCarryTest {
    private val table = "| Version | Status | End of support |\n|---|---|---|\n| 3.13 | Security fixes only | 2029-10 |\n| 3.12 | Security fixes only | 2028-10 |"

    @Test fun shortNoteIsNotABody() {
        assertTrue(!AnswerCarry.isBody("Let me open the download page first"))
        assertTrue(AnswerCarry.isBody(table))
        assertTrue(AnswerCarry.isBody("Found these:\n- A, $299\n- B, $349"))
        assertTrue(AnswerCarry.isBody("1. A\n2. B"))
    }

    @Test fun multiLineProgressNoteIsNotABody() {
        val note = "Opened Settings.\nNow checking the connected network name and signal strength on the Wi-Fi page to confirm it is the network the user meant, then deciding whether to switch to another network or forget this one and reconnect."
        assertTrue(!AnswerCarry.isBody(note))
        assertEquals("Connected to the home network.", AnswerCarry.merge(note, "Connected to the home network."))
    }

    @Test fun bodyMissingFromTheAnswerIsPutInFront() {
        assertEquals("$table\n\nThe table above lists two versions.", AnswerCarry.merge(table, "The table above lists two versions."))
    }

    @Test fun answerThatAlreadyHasTheBodyIsKept() {
        val full = "Python versions:\n$table\nBoth are still supported."
        assertEquals(full, AnswerCarry.merge(table, full))
        assertEquals("Done", AnswerCarry.merge("Let me open the download page first", "Done"))
        assertEquals("Done", AnswerCarry.merge(null, "Done"))
    }

    @Test fun loopCarriesTheBodyWrittenWithTheLastCall() = runTest {
        fun withText(id: String, text: String) = ModelReply(listOf(Part.Text(text), Part.ToolCall(id, "phone_list_apps", "{}")), StopReason.ToolUse, null)
        val bare = ModelReply(listOf(Part.ToolCall("c2", "phone_list_apps", "{}")), StopReason.ToolUse, null)
        val carried = AgentLoop(FakeModel(withText("c1", table), answerReply("Listed as requested, see the table above."), repeatLast = true), toolDispatcher(FakeScreen()), "BASE")
            .run("List the support status of Python versions").let { it as? TaskState.Succeeded ?: error("ended as $it") }
        assertEquals("$table\n\nListed as requested, see the table above.", carried.answer)

        val stale = AgentLoop(FakeModel(withText("c1", table), bare, answerReply("Done"), repeatLast = true), toolDispatcher(FakeScreen()), "BASE")
            .run("List the support status of Python versions").let { it as? TaskState.Succeeded ?: error("stale ended as $it") }
        assertEquals("Done", stale.answer)
    }
}
