package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.context.ContextBuilder
import com.shlok.ezer.core.engine.agent.context.ContextKind
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.run.RunInbox
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskSourceTest {
    private fun end() = ModelReply(listOf(Part.ToolCall("e", "end_done", """{"message":"ok"}""")), StopReason.ToolUse, null)

    private suspend fun firstRequestKinds(origin: RunOrigin): List<ContextKind?> {
        val model = FakeModel(end())
        AgentLoop(model, toolDispatcher(FakeScreen()), "BASE", reviewFinalAnswer = false)
            .run(RunSpec(RunId("src-$origin"), "if there is no packet, decide yourself", "t", provenance = RunProvenance(origin, Attendance.Unattended)), RunInbox())
        return model.requests.first().map { ContextBuilder.kindOf(it) }
    }

    @Test fun programAndAutomationTasksSayWhereTheyCameFrom() = runTest {
        for (origin in listOf(RunOrigin.Mcp, RunOrigin.Trigger)) {
            val kinds = firstRequestKinds(origin)
            val at = kinds.indexOf(ContextKind.TaskSource)
            assertTrue("$origin: $kinds", at >= 0)
            assertEquals("$origin: $kinds", null, kinds[at + 1])
        }
        for (origin in listOf(RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Child)) {
            assertTrue("$origin", ContextKind.TaskSource !in firstRequestKinds(origin))
        }
    }

    @Test fun systemPromptRanksSavedLimitsAboveForwardedTaskText() {
        val principles = Prompts.read("system/principles.md")
        assertTrue(principles.contains("standing rule"))
        assertTrue(principles.contains("do nothing in the target app"))
    }
}
