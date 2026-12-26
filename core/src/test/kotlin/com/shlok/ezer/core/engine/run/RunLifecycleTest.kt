package com.shlok.ezer.core.engine.run

import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.TaskState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunLifecycleTest {
    @Test
    fun interruptUnfinishedSkipsEndedInterruptedLiveAndNeverStartedScheduled() {
        val store = MemoryRunStore()
        store.save(StoredRun(RunId("ended"), "t", "g", RunPhase.Ended))
        store.save(StoredRun(RunId("interrupted"), "t", "g", RunPhase.Interrupted))
        store.save(StoredRun(RunId("live"), "t", "g", RunPhase.Running))
        store.save(StoredRun(RunId("sched"), "t", "g", RunPhase.Queued, triggerWindowKey = "w1"))
        store.save(StoredRun(RunId("stale-q"), "t", "g", RunPhase.Queued))
        store.save(StoredRun(RunId("stale-r"), "t", "g", RunPhase.Running))

        val changed = store.interruptUnfinished(live = setOf(RunId("live")))
        assertEquals(setOf("stale-q", "stale-r"), changed.map { it.id.value }.toSet())
        assertEquals(RunPhase.Ended, store.get(RunId("ended"))?.phase)
        assertEquals(RunPhase.Interrupted, store.get(RunId("interrupted"))?.phase)
        assertEquals(RunPhase.Running, store.get(RunId("live"))?.phase)
        assertEquals(RunPhase.Queued, store.get(RunId("sched"))?.phase)
        assertTrue(store.get(RunId("sched"))?.neverStartedScheduled == true)
        assertEquals(RunPhase.Interrupted, store.get(RunId("stale-q"))?.phase)
        assertEquals(RunPhase.Interrupted, store.get(RunId("stale-r"))?.phase)
    }

    @Test
    fun storedRunDefaultsMatchSpec() {
        val r = StoredRun(RunId("r1"), "t1", "goal", RunPhase.Queued)
        assertNull(r.reply)
        assertNull(r.deliveryId)
        assertFalse(r.roundInProgress)
        assertNull(r.triggerWindowKey)
        assertNull(r.runSucceeded)
        assertNull(r.channelPeer)
        assertNull(r.channelMessageId)
        assertNull(r.userText)
        assertNull(r.followUpId)
        assertNull(r.recordId)
        assertEquals(0L, r.epoch)
    }

    @Test
    fun inboxWithdrawSteerRulesAndPreBindCancel() = runBlocking {
        val inbox = RunInbox()
        assertEquals(InputReceipt.Accepted, inbox.steer("m1", "first"))
        assertEquals(InputReceipt.Accepted, inbox.steerCurrent("m2", "only-now"))
        assertTrue(inbox.hasSteers())
        assertFalse(inbox.withdrawSteer("m2"))
        assertTrue(inbox.withdrawSteer("m1"))
        assertFalse(inbox.withdrawSteer("missing"))
        assertTrue(inbox.hasSteers())

        // Cancel before bind triggers immediate cancel on bind.
        var cancelled = false
        assertEquals(InputReceipt.Accepted, inbox.cancel())
        inbox.bind(object : RunInbox.Handler {
            override suspend fun answer(text: String, askId: String?): Boolean = false
            override suspend fun confirm(choice: com.shlok.ezer.core.action.ConfirmChoice, askId: String?): Boolean = false
            override suspend fun handBack(result: com.shlok.ezer.core.tool.HandBack, askId: String?): Boolean = false
            override fun cancel() { cancelled = true }
        })
        assertTrue(cancelled)
        assertTrue(inbox.wasCancelled)
        assertFalse(inbox.closeUnlessSteered())
        val leftover = inbox.close()
        assertEquals(listOf("m2"), leftover.map { it.messageId })
        assertEquals(InputReceipt.NextTask, inbox.steer("m3", "later"))
        assertEquals(InputReceipt.Closed, inbox.cancel())
        assertEquals(listOf("m2"), inbox.nextTaskMessages().map { it.messageId })
        assertEquals(listOf("m2"), inbox.handoffUnconsumed().map { it.messageId })
        assertTrue(inbox.nextTaskMessages().isEmpty())
    }

    @Test
    fun phaseForMapsEveryTaskState() {
        assertEquals(RunPhase.Preparing, phaseFor(TaskState.Idle))
        assertEquals(RunPhase.Running, phaseFor(TaskState.Running(1, "go")))
        assertEquals(RunPhase.WaitingUser("a1"), phaseFor(TaskState.WaitingInput("q"), "a1"))
        assertEquals(RunPhase.Paused("queued"), phaseFor(TaskState.Held(GateReason.queued("wait"))))
        assertEquals(RunPhase.Finishing, phaseFor(TaskState.Succeeded("ok")))
        assertEquals(RunPhase.Finishing, phaseFor(TaskState.Failed("bad", FailKind.Model)))
        assertEquals(RunPhase.Finishing, phaseFor(TaskState.Cancelled))
    }

    @Test
    fun childRunnerPersistsInterruptUnderNonCancellableAndRethrows() = runBlocking {
        val records = LinkedHashMap<String, ChildRecord>()
        val store = object : ChildRunStore {
            override fun save(record: ChildRecord) { records[record.id] = record }
            override fun get(id: String): ChildRecord? = records[id]
            override fun all(): List<ChildRecord> = records.values.toList()
        }
        val started = CompletableDeferred<Unit>()
        val runner = ChildAgentRunner(
            createRunner = { _, _ ->
                object : ChildLoopRunner {
                    override suspend fun run(spec: RunSpec, inbox: RunInbox): TaskState {
                        started.complete(Unit)
                        delay(60_000)
                        return TaskState.Succeeded("never")
                    }
                    override fun cancel() {}
                }
            },
            store = store,
            clock = { 1234L },
        )
        val spec = RunSpec(RunId("c1"), "do work", "t1", parent = RunId("p1"))
        val job = async { runner.spawn(spec, "g".repeat(300)) }
        started.await()
        job.cancel()

        var caught = false
        try {
            job.await()
        } catch (_: CancellationException) {
            caught = true
        }
        assertTrue(caught)
        val rec = store.get("c1")
        assertNotNull(rec)
        assertEquals(ChildPhase.Interrupted, rec?.phase)
        assertEquals("interrupted", rec?.result)
        assertEquals(200, rec?.goal?.length)
    }

    @Test
    fun resourceScopeReleasesLifoAndSuppressesLaterErrors() = runBlocking {
        val order = ArrayList<String>()
        val scope = ResourceScope()
        scope.acquire(Dispatchers.Unconfined, release = {
            order.add("first")
            throw IllegalStateException("err-first")
        }) { "r1" }
        scope.acquire(Dispatchers.Unconfined, release = {
            order.add("second")
            throw IllegalArgumentException("err-second")
        }) { "r2" }

        var caught: Throwable? = null
        try {
            scope.close()
        } catch (t: Throwable) {
            caught = t
        }
        assertEquals(listOf("second", "first"), order)
        assertTrue(caught is IllegalArgumentException)
        assertEquals(1, caught?.suppressed?.size)
        assertTrue(caught?.suppressed?.get(0) is IllegalStateException)
    }

    @Test
    fun childRunnerReturnsUnknownWhenOwnerIsDead() = runBlocking {
        val records = LinkedHashMap<String, ChildRecord>()
        val store = object : ChildRunStore {
            override fun save(record: ChildRecord) { records[record.id] = record }
            override fun get(id: String): ChildRecord? = records[id]
            override fun all(): List<ChildRecord> = records.values.toList()
        }
        val runner = ChildAgentRunner(
            createRunner = { _, _ ->
                object : ChildLoopRunner {
                    override suspend fun run(spec: RunSpec, inbox: RunInbox): TaskState = TaskState.Succeeded("ok")
                    override fun cancel() {}
                }
            },
            store = store,
            isOwnerAlive = { false },
            clock = { 500L },
        )
        val res = runner.spawn(RunSpec(RunId("c-dead"), "work", "t1", parent = RunId("p-dead")), "work")
        assertEquals(ChildPhase.Unknown, res.phase)
        assertEquals(ChildPhase.Unknown, store.get("c-dead")?.phase)
    }

    @Test
    fun startRunExternalCancelSetsInterruptedAndThrowsWhileInboxCancelReturnsCancelled() = runBlocking {
        val externalScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val startedExt = CompletableDeferred<Unit>()
        val extHandle = startRun(externalScope, RunSpec(RunId("ext"), "g", "t")) { _, _ ->
            startedExt.complete(Unit)
            delay(60_000)
            TaskState.Succeeded("done")
        }
        startedExt.await()
        externalScope.cancel()
        var extCancelled = false
        try {
            extHandle.await()
        } catch (_: CancellationException) {
            extCancelled = true
        }
        assertTrue(extCancelled)
        assertEquals(RunPhase.Interrupted, extHandle.phase.value)

        val userScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val startedUser = CompletableDeferred<Unit>()
            val userHandle = startRun(userScope, RunSpec(RunId("usr"), "g", "t")) { _, inbox ->
                inbox.bind(object : RunInbox.Handler {
                    override suspend fun answer(text: String, askId: String?): Boolean = false
                    override suspend fun confirm(choice: com.shlok.ezer.core.action.ConfirmChoice, askId: String?): Boolean = false
                    override suspend fun handBack(result: com.shlok.ezer.core.tool.HandBack, askId: String?): Boolean = false
                    override fun cancel() {}
                })
                startedUser.complete(Unit)
                delay(60_000)
                TaskState.Succeeded("done")
            }
            startedUser.await()
            assertEquals(InputReceipt.Accepted, userHandle.cancel())
            userScope.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.cancel() }
            assertEquals(TaskState.Cancelled, userHandle.await())
            assertEquals(RunPhase.Ended, userHandle.phase.value)
        } finally {
            userScope.cancel()
        }
    }
}
