package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.loop.ReplyCalls
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.testing.answerReply
import com.shlok.ezer.core.testing.assertAnswered
import com.shlok.ezer.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class TruncatedToolCallTest {
    private val events = mutableListOf<RunEvent>()
    private val sink = object : RunSink { override fun event(e: RunEvent) { events += e } }
    private val listApps = Part.ToolCall("apps", "phone_list_apps", "{}")
    private fun loop(model: FakeModel) = AgentLoop(model, toolDispatcher(FakeScreen()), "BASE", maxSteps = 10, sink = sink)
    private fun executed() = events.filterIsInstance<RunEvent.ToolResult>().map { it.tool }

    @Test fun truncatedCallIsNotRunAndModelRetries() = runTest {
        val model = FakeModel(
            ModelReply(listOf(listApps), StopReason.MaxTokens, null),
            ModelReply(listOf(listApps), StopReason.ToolUse, null),
            answerReply("Done"),
        )
        assertAnswered("Done", loop(model).run("See which apps are installed"))
        val returned = model.requests[1].flatMap { it.parts }.filterIsInstance<Part.ToolResult>().single()
        assertEquals("apps", returned.callId)
        assertTrue(returned.isError)
        assertTrue(ReplyCalls.TRUNCATED_CALL in returned.content)
        assertEquals(listOf("phone_list_apps"), executed())
        assertTrue(events.filterIsInstance<RunEvent.State>().any { it.name == ReplyCalls.TRUNCATED_CALL })
    }

    @Test fun repeatedTruncationEndsTheRun() = runTest {
        val cut = ModelReply(listOf(listApps), StopReason.MaxTokens, null)
        val model = FakeModel(cut, cut, cut, answerReply("Should not get here"))
        val end = loop(model).run("See which apps are installed")
        assertEquals(3, model.requests.size)
        assertTrue(executed().isEmpty())
        assertFalse(end.toString().contains("Should not get here"))
    }
}
