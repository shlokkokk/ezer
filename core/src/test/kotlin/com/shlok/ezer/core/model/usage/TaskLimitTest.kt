package com.shlok.ezer.core.model.usage

import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.FailureCode
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.run.record.RunMetrics
import com.shlok.ezer.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskLimitTest {
    private val source = UsageSource("p", "P", "m", UsagePurpose.Main)
    private val sink = UsageSink { _, _ -> }
    private val text = "x".repeat(4_000)

    private class Fake(override val name: String = "m", private val answer: () -> ModelReply) : ChatModel {
        var calls = 0
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 100_000, reasoning = false)
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply { calls++; return answer() }
    }

    private fun reply(usage: Usage?) = ModelReply(listOf(Part.Text("ok")), StopReason.EndTurn, usage)

    private suspend fun ask(m: ChatModel, tally: RunUsageTally): Throwable? =
        withContext(tally) { runCatching { m.metered(source, sink).complete(text, emptyList(), emptyList()) }.exceptionOrNull() }

    @Test fun theCallAfterTheLimitIsNotMade() = runTest {
        val m = Fake { reply(Usage(6_000, 0)) }
        val tally = RunUsageTally(limit = 10_000)
        assertNull(ask(m, tally)); assertNull(ask(m, tally))
        assertTrue(ask(m, tally) is ModelError.TaskLimitReached)
        assertEquals(2, m.calls)
    }

    @Test fun withoutALimitNothingIsStopped() = runTest {
        val m = Fake { reply(Usage(6_000_000, 0)) }
        val tally = RunUsageTally()
        repeat(3) { assertNull(ask(m, tally)) }
    }

    /** Else a provider without numbers would have no limit at all. */
    @Test fun aCallWithoutNumbersIsGuessed() = runTest {
        val tally = RunUsageTally(limit = 10_000)
        ask(Fake { reply(null) }, tally)
        assertTrue("${tally.spent}", tally.spent in 1_000..1_100)
    }

    @Test fun aBrokenOffCallCountsAndARefusedOneDoesNot() = runTest {
        val broken = RunUsageTally(limit = 10_000)
        ask(Fake { throw ModelError.StreamCut() }, broken)
        assertTrue(broken.spent >= 1_000)
        val refused = RunUsageTally(limit = 10_000)
        ask(Fake { throw ModelError.RateLimited(null) }, refused)
        assertEquals(0, refused.spent)
    }

    @Test fun theTaskSaysThatTheLimitWasReached() = runTest {
        for (backups in listOf(emptyList(), listOf(Fake("b") { reply(Usage(1, 1)) }.metered(source, sink)))) {
            val m = Fake { reply(Usage(1, 1)) }.metered(source, sink)
            val tally = RunUsageTally(limit = 10_000).also { it.add(Usage(10_000, 0), 1) }
            val end = withContext(tally) { AgentLoop(m, toolDispatcher(FakeScreen()), "BASE", modelFallbacks = backups).run("t") } as TaskState.Failed
            assertEquals(FailKind.TokenLimit, end.kind)
            assertEquals(FailureCode.TaskLimit(10_000), end.code)
        }
    }

    /** The backup model reaches the limit after the first one failed: the reason is the limit, not the failure. */
    @Test fun aLimitReachedOnTheBackupIsStillTheReason() = runTest {
        val tally = RunUsageTally(limit = 10_000)
        val m = Fake { tally.add(Usage(10_000, 0), 1); throw ModelError.QuotaExceeded() }.metered(source, sink)
        val end = withContext(tally) { AgentLoop(m, toolDispatcher(FakeScreen()), "BASE", modelFallbacks = listOf(Fake("b") { reply(null) }.metered(source, sink))).run("t") }
        assertEquals(FailureCode.TaskLimit(10_000), (end as TaskState.Failed).code)
    }

    @Test fun aWrongNumberIsNoLimit() {
        for (bad in listOf(0L, -1L, 5L, Long.MAX_VALUE)) assertNull(TaskLimit.saved(bad))
        for (good in TaskLimit.CHOICES) assertEquals(good, TaskLimit.saved(good))
    }

    @Test fun whatTasksUsuallyNeed() {
        fun run(input: Long, all: Long? = null) = RunMetrics(inputTokens = input, allInputTokens = all, allOutputTokens = all?.let { 0 })
        assertNull(TaskLimit.usual(listOf(run(10), run(20), run(0))))
        assertEquals(TaskLimit.Usual(3, 20, 90), TaskLimit.usual(listOf(run(10), run(20), run(30, all = 90))))
        assertFalse(TaskLimit.CHOICES.any { !TokenBudgetLimits.valid(it) })
    }
}
