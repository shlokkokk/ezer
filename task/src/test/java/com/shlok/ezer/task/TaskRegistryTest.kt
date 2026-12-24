package com.shlok.ezer.task

import com.shlok.ezer.contracts.QueuedFollowUp
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.RunPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class TaskRegistryTest {
    private data class Run(val conversationId: String, val goal: String) {
        val key = "$conversationId/$goal"
    }

    private var limit = ParallelLimit(2, null)
    private val registry = TaskCenter({ limit }, { it.conversationId }, { it.key }) { c, g -> Run(c, g) }

    @Test fun secondConversationStartsWhenLimitTwo() {
        val a = registry.tryStart("a", "set the version number")
        val b = registry.tryStart("b", "new alarm")
        assertTrue(a is StartResult.Started)
        assertTrue(b is StartResult.Started)
        assertEquals(listOf("a", "b"), registry.running().map { it.conversationId })
        assertEquals(Run("b", "new alarm"), registry.byConversation("b"))
    }

    @Test fun sameConversationQueues() {
        registry.tryStart("a", "one")
        assertSame(StartResult.AlreadyRunningInConversation, registry.tryStart("a", "two"))
        assertEquals(1, registry.runs().size)
    }

    @Test fun scheduledRunsQueueBehindSameConversationEvenWithFreeParallelSlot() {
        val first = (registry.tryStart("a", "current task") as StartResult.Started).run
        val scheduled = registry.tryStart("a", "task that is due", queueInConversation = true,
            triggerWindowKey = "plan:1000", triggerCondition = "clear weather") as StartResult.Queued
        val stored = registry.store.get(RunId(scheduled.run.key))!!
        assertEquals(RunPhase.Queued, stored.phase)
        assertEquals("plan:1000", stored.triggerWindowKey)
        assertEquals("clear weather", stored.userText)
        assertEquals(listOf(first), registry.running())
        assertEquals(listOf(scheduled.run), registry.queued())
        assertEquals(listOf(scheduled.run), registry.onEnded(first))
    }

    
    @Test fun storedRunKeepsTheConversationEpochCapturedAtEnqueue() {
        limit = ParallelLimit(1, null)
        val a = (registry.tryStart("a", "one", epoch = 3) as StartResult.Started).run
        val b = (registry.tryStart("b", "two", epoch = 4) as StartResult.Queued).run
        assertEquals(3L, registry.store.get(RunId(a.key))?.epoch)
        assertEquals(4L, registry.store.get(RunId(b.key))?.epoch)
        registry.markRunning(a)
        assertEquals(3L, registry.store.get(RunId(a.key))?.epoch)
        registry.markResult(a, "result", "result:${a.key}", successful = true)
        assertEquals(3L, registry.store.get(RunId(a.key))?.epoch)
        assertEquals(4L, registry.onEnded(a).single().let { registry.store.get(RunId(it.key))?.epoch })
    }

    @Test fun overLimitQueues() {
        limit = ParallelLimit(1, null)
        registry.tryStart("a", "one")
        val b = registry.tryStart("b", "two")
        val c = registry.tryStart("c", "three")
        assertEquals(1, (b as StartResult.Queued).position)
        assertEquals(2, (c as StartResult.Queued).position)
        assertEquals(listOf("a"), registry.running().map { it.conversationId })
        assertEquals(listOf("b", "c"), registry.queued().map { it.conversationId })
        assertTrue(registry.isQueued(b.run))
        assertSame(StartResult.AlreadyRunningInConversation, registry.tryStart("c", "four"))
    }

    @Test fun endedRunStartsQueued() {
        limit = ParallelLimit(1, null)
        val a = (registry.tryStart("a", "one") as StartResult.Started).run
        val b = (registry.tryStart("b", "two") as StartResult.Queued).run
        registry.tryStart("c", "three")
        assertEquals(listOf(b), registry.onEnded(a))
        assertEquals(listOf("b"), registry.running().map { it.conversationId })
        assertEquals(listOf("c"), registry.queued().map { it.conversationId })
        assertNull(registry.byConversation("a"))
        val c = registry.byConversation("c")!!
        assertEquals(emptyList<Run>(), registry.onEnded(c))
        assertEquals(emptyList<Run>(), registry.queued())
    }

    @Test fun phoneUsersIgnoreChatOnlyRuns() = runTest {
        val a = (registry.tryStart("a", "one") as StartResult.Started).run
        (registry.tryStart("b", "two") as StartResult.Started).run
        registry.seats.take(a.key) {}
        assertEquals(listOf(a), registry.phoneUsers())
        assertEquals(emptyList<Run>(), registry.phoneUsers(ignore = a))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun endingRunReleasesItsSeat() = runTest {
        val center = TaskCenter({ limit }, { it.conversationId }, { it.key }, seatCount = { 1 }) { c, g -> Run(c, g) }
        val a = (center.tryStart("a", "one") as StartResult.Started).run
        val b = (center.tryStart("b", "two") as StartResult.Started).run
        center.seats.take(a.key) {}
        launch { center.seats.take(b.key) {} }
        runCurrent()
        assertEquals(listOf(b.key), center.seats.waiting())
        assertEquals(listOf(a, b), center.phoneUsers())
        center.onEnded(a)
        runCurrent()
        assertTrue(center.seats.holds(b.key))
        assertEquals(emptyList<String>(), center.seats.waiting())
    }

    @Test fun runsEndingTogetherSeeNoPhoneUsersAfterReleasingSeats() = runTest {
        val registry = TaskCenter({ limit }, { it.conversationId }, { it.key }, seatCount = { 2 }) { c, g -> Run(c, g) }
        val a = (registry.tryStart("a", "one") as StartResult.Started).run
        val b = (registry.tryStart("b", "two") as StartResult.Started).run
        registry.seats.take(a.key) {}
        registry.seats.take(b.key) {}
        registry.seats.release(a.key)
        assertEquals(listOf(b), registry.phoneUsers(ignore = a))
        registry.seats.release(b.key)
        assertEquals(emptyList<Run>(), registry.phoneUsers(ignore = b))
        registry.onEnded(a)
        registry.onEnded(b)
        assertEquals(emptyList<String>(), registry.seats.holders())
    }

    @Test fun sameAppReservedByFirstRun() {
        val a = (registry.tryStart("a", "one") as StartResult.Started).run
        val b = (registry.tryStart("b", "two") as StartResult.Started).run
        assertTrue(registry.reserve("settings", a.key) { true })
        assertTrue(registry.reserve("settings", a.key) { true })
        assertFalse(registry.reserve("settings", b.key) { true })
        assertTrue(registry.reserve("settings", b.key) { false })
        assertFalse(registry.reserve("settings", a.key) { true })
        registry.onEnded(b)
        assertTrue(registry.reserve("settings", a.key) { true })
    }

    @Test fun centerUsesItsResourceSchedulerForMainScreenAndClipboard() {
        assertSame(registry.resources.takeoverQueue, registry.takeoverQueue)
        assertSame(registry.resources.clipboard, registry.clipLock)
    }

    @Test fun cancelIfQueuedOnlyTakesQueuedRuns() {
        limit = ParallelLimit(1, null)
        val a = (registry.tryStart("a", "one") as StartResult.Started).run
        val b = (registry.tryStart("b", "two") as StartResult.Queued).run
        assertFalse(registry.cancelIfQueued(a))
        assertTrue(registry.cancelIfQueued(b))
        assertFalse(registry.cancelIfQueued(b))
        assertEquals(emptyList<Run>(), registry.onEnded(a))
        assertEquals(RunPhase.Ended, registry.store.get(RunId(b.key))?.phase)
    }

    @Test fun centerStoresTransitionsBeforeAndAfterDelivery() {
        limit = ParallelLimit(1, null)
        val a = (registry.tryStart("a", "one") as StartResult.Started).run
        val b = (registry.tryStart("b", "two") as StartResult.Queued).run
        assertEquals(RunPhase.Preparing, registry.store.get(RunId(a.key))?.phase)
        assertEquals(RunPhase.Queued, registry.store.get(RunId(b.key))?.phase)
        registry.markRunning(a)
        assertEquals(true, registry.store.get(RunId(a.key))?.roundInProgress)
        registry.markResult(a, "ready")
        assertEquals("ready", registry.store.get(RunId(a.key))?.reply)
        registry.markDelivered(a)
        assertEquals(RunPhase.Ended, registry.store.get(RunId(a.key))?.phase)
        registry.onEnded(a)
        assertEquals(RunPhase.Preparing, registry.store.get(RunId(b.key))?.phase)
    }

    @Test fun channelMessageIsExecutedOnlyOnceAndKeepsItsReplyAddress() {
        val peer = ChannelPeer("slack", "owner", "thread", group = "group", replyReference = "123.1")
        val first = registry.tryStart("thread", "task", queueInConversation = true,
            channelPeer = peer, channelMessageId = "message-1")
        val duplicate = registry.tryStart("thread", "task", queueInConversation = true,
            channelPeer = peer.copy(replyReference = null), channelMessageId = "message-1")
        assertTrue(first is StartResult.Started)
        assertSame(StartResult.DuplicateChannelMessage, duplicate)
        val key = (first as StartResult.Started).run.key
        assertEquals(peer, registry.store.get(RunId(key))?.channelPeer)
        assertEquals("message-1", registry.store.get(RunId(key))?.channelMessageId)
        assertEquals(1, registry.runs().size)
    }

    @Test fun consecutiveChannelMessagesQueueInOrderWithoutMergingOrRepeatingRedeliveries() {
        val peer = ChannelPeer("chatapp", "owner", "thread")
        val first = registry.tryStart("thread", "same words", queueInConversation = true,
            channelPeer = peer, channelMessageId = "message-1")
        val second = registry.tryStart("thread", "same words", queueInConversation = true,
            channelPeer = peer, channelMessageId = "message-2")
        val redelivered = registry.tryStart("thread", "same words", queueInConversation = true,
            channelPeer = peer, channelMessageId = "message-2")

        assertTrue(first is StartResult.Started)
        assertTrue(second is StartResult.Queued)
        assertSame(StartResult.DuplicateChannelMessage, redelivered)
        assertEquals(listOf("same words", "same words"), registry.runs().map { it.goal })
    }

    @Test fun messagesAtFinishingBoundaryAreKeptInOrder() {
        val run = (registry.tryStart("thread", "the original") as StartResult.Started).run
        assertFalse(registry.deferOrStart("thread", "first", "id-1"))
        assertFalse(registry.deferOrStart("thread", "second", "id-2"))
        assertEquals(emptyList<QueuedFollowUp>(), registry.takeReady())
        registry.onEnded(run)
        assertEquals(listOf("first"), registry.takeReady().map { it.text })
        assertEquals(listOf("second"), registry.takeReady().map { it.text })
        assertEquals(emptyList<QueuedFollowUp>(), registry.takeReady())
    }

    @Test fun deferRacingWithEndNeverStrandsTheMessage() {
        repeat(200) { i ->
            val run = (registry.tryStart("t$i", "the original") as StartResult.Started).run
            var startedNow = false
            val t = Thread { startedNow = registry.deferOrStart("t$i", "interject", "id-$i") }
            t.start()
            registry.onEnded(run)
            t.join()
            val handedOut = registry.takeReady().any { it.conversationId == "t$i" }
            assertTrue("message $i lost or duplicated", startedNow != handedOut)
        }
    }

    @Test fun deferredMessageStartsWhenItsConversationIsFree() {
        val a = (registry.tryStart("a", "one") as StartResult.Started).run
        registry.tryStart("b", "another conversation")
        assertFalse(registry.deferOrStart("a", "next one", "id-a"))
        registry.onEnded(a)
        assertEquals(listOf("next one"), registry.takeReady().map { it.text })
        assertTrue(registry.deferOrStart("c", "an empty chat", "id-c"))
    }

    @Test fun sameWorkspaceConversationsSerializeWhileOtherWorkspacesRunInParallel() {
        val workspaces = mapOf("p1-a" to "p:proj-1", "p1-b" to "p:proj-1", "p1-c" to "p:proj-1", "other" to "other")
        val shared = TaskCenter<Run>(
            { ParallelLimit(2, null) },
            { it.conversationId },
            { it.key },
            workspaceOf = { workspaces[it.conversationId] ?: it.conversationId },
            resolveWorkspace = { workspaces[it] ?: it },
        ) { c, g -> Run(c, g) }

        val first = (shared.tryStart("p1-a", "steps done 1") as StartResult.Started).run
        val second = (shared.tryStart("p1-b", "steps done 2") as StartResult.Queued)
        val third = (shared.tryStart("p1-c", "steps done 3") as StartResult.Queued)
        val other = (shared.tryStart("other", "standalone task") as StartResult.Started).run

        assertEquals(1, second.position)
        assertEquals(2, third.position)
        assertEquals(listOf(first, other), shared.running())

        assertEquals(emptyList<Run>(), shared.onEnded(other))
        assertEquals(listOf(first), shared.running())

        assertEquals(listOf(second.run), shared.onEnded(first))
        assertEquals(listOf(second.run), shared.running())
        assertEquals(listOf(third.run), shared.queued())

        assertEquals(listOf(third.run), shared.onEnded(second.run))
        assertEquals(listOf(third.run), shared.running())
    }
}
