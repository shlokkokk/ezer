package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.context.Conversation
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunRecords
import com.shlok.ezer.core.run.record.RunSummary
import com.shlok.ezer.core.testing.answerReply
import com.shlok.ezer.core.tool.FakeScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentLoopHistoryHintTest {
    private val records = object : RunRecords {
        override suspend fun summary(runId: String) = RunSummary(runId, "goal", startedAtMs = 0)
        override suspend fun events(runId: String) = emptyList<RunEvent>()
    }

    private fun firstMessage(prior: List<Turn>, withRecords: Boolean): String {
        val model = FakeModel(answerReply("OK"))
        val tools = toolDispatcher(FakeScreen(), runSpec = RunSpec(RunId("now"), "Continue", "thread", priorTurns = prior),
            runRecords = records.takeIf { withRecords })
        runBlocking { AgentLoop(model, tools, "B").run("Continue", prior) }
        return model.requests.first().withoutRuntime().first().plainText()
    }

    @Test fun earlierTurnsMentionTheHistoryToolWhenRecordsCanBeRead() {
        val prior = listOf(Turn("Compare prices at three stores", "Cancelled", "cancelled", runId = "run-a"))
        val hint = Feedback.format("history_hint", "turns" to "").trim()
        val text = firstMessage(prior, withRecords = true)
        assertTrue(text.startsWith(Conversation.HEADER))
        assertTrue(text.endsWith(hint))
        assertFalse(firstMessage(prior, withRecords = false).contains(hint))
        assertFalse(firstMessage(listOf(Turn("Hello", "Hello!", "succeeded")), withRecords = true).contains(hint))
    }
}
