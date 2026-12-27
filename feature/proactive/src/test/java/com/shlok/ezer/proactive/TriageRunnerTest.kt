package com.shlok.ezer.proactive

import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.engine.proactive.NoticeInbox
import com.shlok.ezer.core.engine.proactive.NoticeRecord
import com.shlok.ezer.core.engine.proactive.TargetedModel
import com.shlok.ezer.core.engine.proactive.TriageConsent
import com.shlok.ezer.core.engine.proactive.TriageDecision
import com.shlok.ezer.core.engine.proactive.TriageMark
import com.shlok.ezer.core.engine.proactive.TriagePlanner
import com.shlok.ezer.core.engine.proactive.TriageTarget
import com.shlok.ezer.core.model.usage.ProactiveBudget
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TriageRunnerTest {
    
    private class Fake(var reply: () -> String = { "" }) : ChatModel {
        override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 8_000, reasoning = false)
        val calls = mutableListOf<List<Message>>()
        val tools = mutableListOf<List<ToolSpec>>()
        var gate: CompletableDeferred<Unit>? = null
        var cancelled = 0
        
        var error: Exception? = null
        
        var late: CompletableDeferred<Unit>? = null
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            calls += messages
            this.tools += tools
            error?.let { throw it }
            late?.let { d ->
                late = null
                withContext(NonCancellable) { d.await() }
                throw ModelError.ProactiveBudgetExceeded(1, 1)
            }
            try {
                gate?.await()
            } catch (e: kotlinx.coroutines.CancellationException) {
                cancelled++
                throw e
            }
            return ModelReply(listOf(Part.Text(reply())), StopReason.EndTurn, null)
        }
        fun packages() = calls.map { m -> Regex("App package: (\\S+)").find((m.single().parts.single() as Part.Text).text)!!.groupValues[1] }
    }

    private val target = TriageTarget("p1", "Provider", "m1")

    private inner class Env(scope: TestScope) {
        val inbox = NoticeInbox(clock = { scope.testScheduler.currentTime }, zone = { ZoneOffset.UTC })
        val locked = MutableStateFlow(false)
        val busy = MutableStateFlow(false)
        var on = true
        var consent: TriageConsent? = TriageConsent.of(target)
        var effective: TriageTarget? = target
        
        var built: TriageTarget? = null
        val model = Fake()
        var tokens = 0L
        var calls = 0L
        var limit = ProactiveBudget.DEFAULT_DAILY_LIMIT
        var models = 0
        var modelError: Exception? = null
        
        var targetError: Exception? = null
        
        var lockReadFails = false
        val runner = TriageRunner(
            inbox,
            TriageHooks(
                target = { targetError?.let { throw it }; effective },
                model = { call ->
                    models++
                    assertEquals("building a judge model says judge", com.shlok.ezer.core.engine.proactive.ProactiveCall.Triage, call)
                    modelError?.let { throw it }
                    (built ?: effective)?.let { TargetedModel(it, model) }
                },
                tokensToday = { tokens }, callsToday = { calls },
                usageVersion = { MutableStateFlow(0L) }, busy = busy,
            ),
            on = { on }, consent = { consent }, budgetLimit = { limit },
            language = { "English" }, clock = { scope.testScheduler.currentTime },
            planner = TriagePlanner(zone = { ZoneOffset.UTC }),
        )

        private var watching: kotlinx.coroutines.Job? = null
        private val scope0 = scope

        
        fun restart() {
            watching?.cancel()
            scope0.runCurrent()
            watching = scope0.backgroundScope.launch { runner.watch(locked) { if (lockReadFails) throw IllegalStateException("lock state unavailable"); locked.value } }
            scope0.runCurrent()
        }

        init {
            restart()
        }

        fun post(key: String, pkg: String = "com.chat", at: Long = 1) {
            inbox.add(NoticeRecord(key, pkg, at, "title $key", "text $key"))
        }
    }

    private fun TestScope.wait(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private fun ok(vararg ids: String) =
        """{"items":[${ids.joinToString(",") { """{"id":"$it","decision":"remember","reason":"r"}""" }}]}"""

    @Test fun batchIsSentAfterTheWindowWithNoTools() = runTest {
        val e = Env(this)
        e.model.reply = { ok("n1", "n2") }
        e.post("a"); e.post("b", at = 2)
        runCurrent()
        assertEquals(TriageStatus.Waiting, e.runner.state.value.status)
        assertTrue(e.runner.timerActive)
        wait(TriagePlanner.WINDOW_MS - 1)
        assertTrue(e.model.calls.isEmpty())
        wait(1)
        assertEquals(1, e.model.calls.size)
        assertTrue(e.model.tools.single().isEmpty())
        val marks = e.runner.state.value.marks
        assertEquals(TriageDecision.Remember, (marks.getValue("a") as TriageMark.Done).verdict.decision)
        assertEquals(TriageStatus.Idle, e.runner.state.value.status)
        assertFalse(e.runner.timerActive)
        wait(3_600_000)
        assertEquals(1, e.model.calls.size)
    }

    @Test fun lockedHasNoTimerAndSendsNothing() = runTest {
        val e = Env(this)
        e.locked.value = true
        runCurrent()
        e.post("a")
        runCurrent()
        assertEquals(TriageStatus.Locked, e.runner.state.value.status)
        assertFalse(e.runner.timerActive)
        wait(24 * 3_600_000L)
        assertTrue(e.model.calls.isEmpty())
        assertEquals(0, e.models)
        e.locked.value = false
        runCurrent()
        assertEquals(1, e.model.calls.size)
    }

    @Test fun lockCancelsTheTimer() = runTest {
        val e = Env(this)
        e.post("a")
        runCurrent()
        assertTrue(e.runner.timerActive)
        e.locked.value = true
        runCurrent()
        assertFalse("locking the screen cancels the timer", e.runner.timerActive)
        wait(TriagePlanner.WINDOW_MS * 10)
        assertTrue(e.model.calls.isEmpty())
    }

    @Test fun lockDuringRequestCancelsItAndKeepsItemsPending() = runTest {
        val e = Env(this)
        e.model.gate = CompletableDeferred()
        e.post("a")
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(1, e.model.calls.size)
        assertTrue(e.runner.requestActive)
        assertEquals(TriageStatus.Sending, e.runner.state.value.status)
        e.locked.value = true
        runCurrent()
        assertEquals(1, e.model.cancelled)
        assertFalse(e.runner.requestActive)
        val s = e.runner.state.value
        assertEquals(TriageStatus.Locked, s.status)
        assertEquals("still to be judged,does not count as failure", 1, s.counts.pending)
        assertEquals(0, s.counts.failed)
        assertNull(s.marks["a"])
        e.model.gate = null
        e.model.reply = { ok("n1") }
        e.locked.value = false
        runCurrent()
        assertEquals(2, e.model.calls.size)
        assertEquals(1, e.runner.state.value.counts.judged)
    }

    @Test fun staleRequestReturningLateDoesNotTouchTheNewerBatch() = runTest {
        val e = Env(this)
        e.model.reply = { ok("n1") }
        val late = CompletableDeferred<Unit>()
        e.model.late = late
        e.post("a")
        wait(TriagePlanner.WINDOW_MS)
        assertTrue(e.runner.requestActive)
        e.locked.value = true
        runCurrent()
        assertFalse(e.runner.requestActive)
        e.model.gate = CompletableDeferred()
        e.locked.value = false
        runCurrent()
        assertEquals(2, e.model.calls.size)
        assertTrue(e.runner.requestActive)
        late.complete(Unit)
        runCurrent()
        assertTrue("the new batch is still sending", e.runner.requestActive)
        assertEquals(TriageStatus.Sending, e.runner.state.value.status)
        assertEquals(1, e.runner.state.value.counts.sending)
        e.model.gate!!.complete(Unit)
        runCurrent()
        assertEquals(TriageDecision.Remember, (e.runner.state.value.marks.getValue("a") as TriageMark.Done).verdict.decision)
        assertEquals("came back late“budget used up”does not count", TriageStatus.Idle, e.runner.state.value.status)
    }

    @Test fun busyWaitsWithoutPollingThenSendsWhenTheTaskEnds() = runTest {
        val e = Env(this)
        e.busy.value = true
        e.post("a")
        wait(TriagePlanner.WINDOW_MS * 5)
        assertTrue(e.model.calls.isEmpty())
        assertEquals(TriageStatus.Busy, e.runner.state.value.status)
        assertFalse("no timer while the task runs, no polling", e.runner.timerActive)
        e.busy.value = false
        runCurrent()
        assertEquals(1, e.model.calls.size)
    }

    @Test fun failedBatchIsNotRetriedUntilAsked() = runTest {
        val e = Env(this)
        e.model.reply = { "sorry, I cannot" }
        e.post("a")
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(1, e.model.calls.size)
        assertEquals(1, e.runner.state.value.counts.failed)
        wait(24 * 3_600_000L)
        assertEquals("no automatic retry", 1, e.model.calls.size)
        e.runner.retryFailed()
        runCurrent()
        assertEquals("one tap only retries once more", 2, e.model.calls.size)
        wait(24 * 3_600_000L)
        assertEquals(2, e.model.calls.size)
        assertEquals(1, e.runner.state.value.counts.failed)
    }

    @Test fun budgetExceededStopsQuietly() = runTest {
        val e = Env(this)
        e.post("a")
        e.model.reply = { throw ModelError.ProactiveBudgetExceeded(10, 10) }
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(1, e.model.calls.size)
        val s = e.runner.state.value
        assertEquals("rejected on request, the ledger does not show which item:press Token calc", TriageStatus.TokensUsedUp, s.status)
        assertEquals(1, s.counts.pending)
        assertEquals(0, s.counts.failed)
        e.post("b", at = 5)
        wait(TriagePlanner.WINDOW_MS * 3)
        assertEquals("not sent again that day", 1, e.model.calls.size)
    }

    @Test fun ledgerBudgetUsedUpSendsNothing() = runTest {
        val e = Env(this)
        e.calls = ProactiveBudget.callLimit(e.limit)
        e.post("a")
        wait(TriagePlanner.WINDOW_MS * 3)
        assertEquals(0, e.models)
        assertEquals(TriageStatus.CallsUsedUp, e.runner.state.value.status)
    }

    @Test fun modelChangeKeepsTriaging() = runTest {
        val e = Env(this)
        e.model.reply = { ok("n1") }
        val next = target.copy(model = "m2")
        e.effective = next
        e.consent = TriageConsent.of(next)
        e.post("a")
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(1, e.model.calls.size)
    }

    @Test fun noModelSendsNothing() = runTest {
        val e = Env(this)
        e.effective = null
        e.post("a")
        wait(TriagePlanner.WINDOW_MS * 3)
        assertEquals(TriageStatus.NoModel, e.runner.state.value.status)
        assertEquals(0, e.models)
    }

    @Test fun switchedOffSendsNothing() = runTest {
        val e = Env(this)
        e.on = false
        e.runner.poke()
        e.post("a")
        wait(TriagePlanner.WINDOW_MS * 3)
        assertEquals(TriageStatus.Off, e.runner.state.value.status)
        assertEquals(0, e.models)
    }

    @Test fun appsNeverShareARequestAndOnlyOneIsInFlight() = runTest {
        val e = Env(this)
        e.model.gate = CompletableDeferred()
        e.model.reply = { ok("n1", "n2") }
        e.post("a1", "com.a", 1); e.post("b1", "com.b", 2); e.post("a2", "com.a", 3)
        wait(TriagePlanner.WINDOW_MS)
        assertEquals("only one batch at a time", 1, e.model.calls.size)
        e.model.gate!!.complete(Unit)
        e.model.gate = null
        runCurrent()
        assertEquals(2, e.model.calls.size)
        assertEquals(listOf("com.a", "com.b"), e.model.packages())
        assertEquals(3, e.runner.state.value.counts.judged)
    }

    @Test fun modelConstructionErrorFailsTheBatchAndKeepsRunning() = runTest {
        val e = Env(this)
        e.modelError = IllegalStateException("key")
        e.post("a")
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(1, e.runner.state.value.counts.failed)
        e.modelError = null
        e.model.reply = { ok("n1") }
        e.post("b", at = 5)
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(1, e.model.calls.size)
        assertEquals(1, e.runner.state.value.counts.judged)
    }

    @Test fun eightPendingAreSentWithoutWaiting() = runTest {
        val e = Env(this)
        repeat(8) { e.post("k$it", at = it.toLong()) }
        runCurrent()
        assertEquals(1, e.model.calls.size)
    }

    @Test fun updateDuringTheCooldownSendsNothingUntilItEnds() = runTest {
        val e = Env(this)
        e.model.reply = { ok("n1") }
        e.post("a", at = 1)
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(1, e.model.calls.size)
        assertEquals(1, e.runner.state.value.counts.judged)
        val judgedAt = currentTime
        e.post("a", at = 50)
        runCurrent()
        assertEquals(1, e.runner.state.value.counts.cooling)
        assertEquals(TriageStatus.Waiting, e.runner.state.value.status)
        assertTrue("cooldown expiry relies on a timer (when unlocked)", e.runner.timerActive)
        e.post("a", at = 60)
        wait(60_000)
        e.post("a", at = 70)
        wait(judgedAt + 120_000 - currentTime - 1)
        assertEquals(1, e.model.calls.size)
        assertNull("showing old results", e.runner.state.value.marks["a"]?.takeIf { it.postedAtMs == 70L })
        wait(1 + TriagePlanner.WINDOW_MS)
        assertEquals(2, e.model.calls.size)
        assertEquals(0, e.runner.state.value.counts.cooling)
        assertEquals(1, e.runner.state.value.counts.judged)
        wait(3_600_000)
        assertEquals("nothing new means nothing is sent", 2, e.model.calls.size)
    }

    @Test fun chattyAppCostsAFewRequestsNotOneEveryTwentySeconds() = runTest {
        val e = Env(this)
        e.model.reply = { ok("n1") }
        var at = 1L
        e.post("a", at = at)
        wait(TriagePlanner.WINDOW_MS - 1)
        e.model.gate = CompletableDeferred()
        wait(1)
        assertEquals(1, e.model.calls.size)
        e.post("a", at = ++at)
        runCurrent()
        e.model.gate!!.complete(Unit)
        e.model.gate = null
        runCurrent()
        assertEquals("updates during the request also enter cooldown", 1, e.runner.state.value.counts.cooling)
        val end = currentTime + 600_000
        while (currentTime < end) {
            e.post("a", at = ++at)
            wait(5_000)
        }
        assertEquals(3, e.model.calls.size)
    }

    @Test fun lockedCooldownHasNoTimerAndIsSentAfterUnlock() = runTest {
        val e = Env(this)
        e.model.reply = { ok("n1") }
        e.post("a", at = 1)
        wait(TriagePlanner.WINDOW_MS)
        e.post("a", at = 2)
        runCurrent()
        assertTrue(e.runner.timerActive)
        e.locked.value = true
        runCurrent()
        assertFalse("no cooldown timer while locked", e.runner.timerActive)
        wait(3_600_000)
        assertEquals(1, e.model.calls.size)
        e.locked.value = false
        runCurrent()
        assertEquals("already due when unlocked:sending right away", 2, e.model.calls.size)
    }

    @Test fun updateAfterAFailureWaitsForTheHold() = runTest {
        val e = Env(this)
        e.model.reply = { "sorry, I cannot" }
        e.post("a", at = 1)
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(1, e.model.calls.size)
        val failedAt = currentTime
        var at = 1L
        while (currentTime < failedAt + 120_000 - 20_000) {
            e.post("a", at = ++at)
            wait(20_000)
        }
        wait(failedAt + 120_000 - currentTime - 1)
        assertEquals(1, e.model.calls.size)
        assertEquals("stopped counts as failed", 1, e.runner.state.value.counts.failed)
        assertEquals(0, e.runner.state.value.counts.pending)
        wait(1 + TriagePlanner.WINDOW_MS)
        assertEquals(2, e.model.calls.size)
        assertEquals(1, e.runner.state.value.counts.failed)
        wait(3_600_000)
        assertEquals(2, e.model.calls.size)
    }

    @Test fun lockedFailureHoldHasNoTimer() = runTest {
        val e = Env(this)
        e.model.reply = { "sorry, I cannot" }
        e.post("a", at = 1)
        wait(TriagePlanner.WINDOW_MS)
        e.post("a", at = 2)
        runCurrent()
        assertTrue(e.runner.timerActive)
        e.locked.value = true
        runCurrent()
        assertFalse(e.runner.timerActive)
        wait(3_600_000)
        assertEquals(1, e.model.calls.size)
        e.model.reply = { ok("n1") }
        e.locked.value = false
        runCurrent()
        assertEquals("already fully stopped when unlocked:sending right away", 2, e.model.calls.size)
        assertEquals(1, e.runner.state.value.counts.judged)
    }

    @Test fun manualRetryIgnoresTheFailureHold() = runTest {
        val e = Env(this)
        e.model.reply = { "sorry, I cannot" }
        e.post("a", at = 1)
        wait(TriagePlanner.WINDOW_MS)
        e.post("a", at = 2)
        runCurrent()
        e.model.reply = { ok("n1") }
        e.runner.retryFailed()
        runCurrent()
        assertEquals(2, e.model.calls.size)
        assertEquals(1, e.runner.state.value.counts.judged)
    }

    @Test fun triageStopsAtItsShareOfTokensAndResumesWhenTheLimitIsRaised() = runTest {
        val e = Env(this)
        e.model.reply = { ok("n1") }
        e.tokens = ProactiveBudget.triageShare(e.limit) - 1
        e.post("a")
        wait(TriagePlanner.WINDOW_MS)
        assertEquals("sent as usual before eighty percent", 1, e.model.calls.size)
        e.tokens = ProactiveBudget.triageShare(e.limit)
        e.post("b", at = 5)
        wait(TriagePlanner.WINDOW_MS * 3)
        assertEquals("up to the judge share (twenty percent of the whole left) then stop", 1, e.model.calls.size)
        assertEquals(TriageStatus.TokensUsedUp, e.runner.state.value.status)
        assertFalse(e.runner.timerActive)
        e.limit = 2 * ProactiveBudget.DEFAULT_DAILY_LIMIT
        e.runner.budgetChanged()
        runCurrent()
        assertEquals(2, e.model.calls.size)
    }

    @Test fun triageStopsAtItsShareOfRequests() = runTest {
        val e = Env(this)
        e.calls = ProactiveBudget.triageShare(ProactiveBudget.callLimit(e.limit))
        assertEquals(640L, e.calls)
        e.post("a")
        wait(TriagePlanner.WINDOW_MS * 3)
        assertEquals(0, e.models)
        assertEquals(TriageStatus.CallsUsedUp, e.runner.state.value.status)
        e.calls--
        e.runner.poke()
        runCurrent()
        assertEquals(1, e.model.calls.size)
    }

    @Test fun aFailedConfigurationReadLeavesTheRequestInFlightAlone() = runTest {
        val e = Env(this)
        e.model.gate = CompletableDeferred()
        e.model.reply = { ok("n1") }
        e.post("a")
        wait(TriagePlanner.WINDOW_MS)
        assertTrue(e.runner.requestActive)
        e.targetError = IllegalStateException("temporary configuration read failure")
        e.runner.poke()
        e.post("b", pkg = "com.other", at = 2)
        wait(TriagePlanner.WINDOW_MS)
        assertTrue(e.runner.requestActive)
        assertEquals(0, e.model.cancelled)
        assertEquals(1, e.model.calls.size)
        assertEquals(TriageStatus.Sending, e.runner.state.value.status)
        e.targetError = null
        e.model.gate!!.complete(Unit)
        e.model.gate = null
        runCurrent()
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(listOf("com.chat", "com.other"), e.model.packages())
        assertEquals(0, e.runner.state.value.counts.failed)
    }

    @Test fun aFailedLockReadStopsTheRequest() = runTest {
        val e = Env(this)
        e.model.gate = CompletableDeferred()
        e.post("a")
        wait(TriagePlanner.WINDOW_MS)
        assertTrue(e.runner.requestActive)
        e.lockReadFails = true
        e.runner.poke()
        runCurrent()
        assertFalse(e.runner.requestActive)
        assertEquals(1, e.model.cancelled)
    }

    @Test fun anUnreachableModelPausesTriageAsAWhole() = runTest {
        val e = Env(this)
        e.model.error = ModelError.Network()
        e.post("a")
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(1, e.model.calls.size)
        assertEquals(0, e.runner.state.value.counts.failed)
        assertEquals(1, e.runner.state.value.counts.pending)
        e.post("b", at = 2); e.post("c", at = 3); e.post("d", pkg = "com.other", at = 4); e.post("e", pkg = "com.mail", at = 5)
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(1, e.model.calls.size)
        assertEquals(TriageStatus.Unreachable, e.runner.state.value.status)
        assertTrue(e.runner.timerActive)
        e.locked.value = true
        runCurrent()
        assertFalse(e.runner.timerActive)
        e.locked.value = false
        runCurrent()
        assertEquals(TriageStatus.Unreachable, e.runner.state.value.status)
        assertEquals(1, e.model.calls.size)
        wait(TriagePlanner.BACKOFF_MS[0])
        assertEquals(2, e.model.calls.size)
        wait(TriagePlanner.BACKOFF_MS[0])
        assertEquals(2, e.model.calls.size)
        e.model.error = null
        e.model.reply = { ok("n1", "n2", "n3") }
        wait(TriagePlanner.BACKOFF_MS[1])
        wait(3 * TriagePlanner.WINDOW_MS)
        assertEquals(0, e.runner.state.value.counts.pending)
        assertEquals(0, e.runner.state.value.counts.failed)
        assertEquals(5, e.runner.state.value.counts.judged)
    }

    @Test fun otherFailuresDoNotPauseTriageAsAWhole() = runTest {
        val e = Env(this)
        e.model.error = ModelError.Server(500)
        e.post("a")
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(1, e.runner.state.value.counts.failed)
        e.model.error = null
        e.model.reply = { ok("n1") }
        e.post("b", pkg = "com.other", at = 2)
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(2, e.model.calls.size)
        assertEquals(1, e.runner.state.value.counts.judged)
    }

    @Test fun retryingByHandEndsTheUnreachablePause() = runTest {
        val e = Env(this)
        e.model.error = ModelError.Network()
        e.post("a")
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(1, e.model.calls.size)
        e.model.error = null
        e.model.reply = { ok("n1") }
        e.runner.retryFailed()
        runCurrent()
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(2, e.model.calls.size)
        assertEquals(1, e.runner.state.value.counts.judged)
    }

    @Test fun aTimeoutAlsoPausesTriageAsAWhole() = runTest {
        val e = Env(this)
        e.model.gate = CompletableDeferred()
        e.post("a")
        wait(TriagePlanner.WINDOW_MS)
        wait(com.shlok.ezer.core.engine.proactive.NoticeTriage.TIMEOUT_MS)
        assertEquals(1, e.model.calls.size)
        assertEquals(1, e.runner.state.value.counts.failed)
        e.post("b", pkg = "com.other", at = 2)
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(1, e.model.calls.size)
        assertEquals(TriageStatus.Unreachable, e.runner.state.value.status)
        e.model.gate = null
        e.model.reply = { ok("n1") }
        wait(TriagePlanner.BACKOFF_MS[0])
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(2, e.model.calls.size)
        assertEquals(1, e.runner.state.value.counts.judged)
    }

    @Test fun theUnreachablePauseHoldsWhileTheSameModelIsConfigured() = runTest {
        val e = Env(this)
        e.built = TriageTarget(target.providerId, "Renamed", target.model)
        e.model.error = ModelError.Network()
        e.post("a")
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(1, e.model.calls.size)
        e.effective = TriageTarget(target.providerId, "Renamed again", target.model)
        e.post("b", pkg = "com.other", at = 2)
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(1, e.model.calls.size)
        assertEquals(TriageStatus.Unreachable, e.runner.state.value.status)
    }

    @Test fun theUnreachablePauseEndsWhenTheModelChangesOrTheWatchRestarts() = runTest {
        val e = Env(this)
        e.model.error = ModelError.Network()
        e.post("a")
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(TriageStatus.Unreachable, e.runner.state.value.status)
        val other = TriageTarget("p2", "Other", "m2")
        e.effective = other
        e.consent = TriageConsent.of(other)
        e.model.error = null
        e.model.reply = { ok("n1") }
        e.runner.poke()
        runCurrent()
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(2, e.model.calls.size)
        assertEquals(1, e.runner.state.value.counts.judged)

        val again = Env(this)
        again.model.error = ModelError.Network()
        again.post("a")
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(TriageStatus.Unreachable, again.runner.state.value.status)
        again.model.error = null
        again.model.reply = { ok("n1") }
        again.restart()
        wait(TriagePlanner.WINDOW_MS)
        assertEquals(2, again.model.calls.size)
        assertEquals(1, again.runner.state.value.counts.judged)
    }
}
