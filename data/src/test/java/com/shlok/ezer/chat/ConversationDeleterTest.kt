package com.shlok.ezer.chat

import com.shlok.ezer.core.agent.Turn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.coroutines.EmptyCoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationDeleterTest {
    @get:Rule val tmp = TemporaryFolder()

    private val active = MutableStateFlow<List<String>>(emptyList())
    private val calls = mutableListOf<String>()
    
    private val schedules = mutableMapOf("t1" to "a", "t2" to "a", "t3" to "b")
    private val workspaces = mutableSetOf("a", "b")

    private fun deleter(store: ConversationStore) = ConversationDeleter(
        store, active,
        cancelTasks = { calls += "cancel:$it" },
        schedulesOf = { id -> schedules.filterValues { it == id }.keys.sorted() },
        deleteWorkspace = { calls += "workspace:$it"; workspaces.remove(it) },
        stopWaitMs = 5_000,
        io = EmptyCoroutineContext,
    )

    private fun store(): ConversationStore = ConversationStore(tmp.newFolder()).also {
        it.append("a", Turn("check the forecast", "sunny", "succeeded"))
        it.setTitle("a", "weather")
        it.append("b", Turn("book tickets", "ready", "succeeded"))
    }

    @Test fun impactCountsRunningTaskAndSchedules() {
        val d = deleter(store())
        assertEquals(DeleteImpact(runningTask = false, schedules = 2), d.impact("a"))
        active.value = listOf("b")
        assertEquals(DeleteImpact(runningTask = true, schedules = 1), d.impact("b"))
        assertEquals(DeleteImpact(runningTask = false, schedules = 0), d.impact("c"))
    }

    
    @Test fun impactCountsDeskChildrenThatAreKept() = runTest {
        val store = store()
        store.append("c1", Turn("book a ticket tomorrow morning", "booked", "succeeded"))
        store.append("c2", Turn("check train times", "found the info", "succeeded"))
        store.setDeskParent("c1", "a")
        store.setDeskParent("c2", "a")
        store.setProject("a", "proj-shared")
        store.setProject("c1", "proj-shared")
        val d = deleter(store)
        assertEquals(DeleteImpact(runningTask = false, schedules = 2, keptChildren = 2), d.impact("a"))
        assertEquals(0, d.impact("b").keptChildren)
        d.delete("a")
        assertEquals(setOf("b", "c1", "c2"), store.list().map { it.id }.toSet())
        assertEquals("proj-shared", store.projectId("c1"))
    }

    
    @Test fun deletesRecordsAndWorkspaceButKeepsSchedules() = runTest {
        val store = store()
        store.setPinned("a", true, at = 1L)
        deleter(store).delete("a")
        assertEquals(listOf("workspace:a"), calls)
        assertEquals(mapOf("t1" to "a", "t2" to "a", "t3" to "b"), schedules)
        assertEquals(setOf("b"), workspaces)
        assertEquals(listOf("b"), store.list().map { it.id })
        assertEquals(null, store.title("a"))
        assertEquals(null, store.pinnedAt("a"))
    }

    
    @Test fun stopsTheRunningTaskAndWaitsForItToEnd() = runTest {
        val store = store()
        active.value = listOf("a", "b")
        val job = launch { deleter(store).delete("a") }
        runCurrent()
        assertEquals(listOf("cancel:a"), calls)
        assertTrue("a" in workspaces)
        store.append("a", Turn("check the forecast", "stopped", "cancelled"))
        active.value = listOf("b")
        job.join()
        assertEquals("workspace:a", calls.last())
        assertEquals(listOf("b"), store.list().map { it.id })
        assertFalse("a" in workspaces)
    }

    
    @Test fun givesUpWaitingAfterTheLimit() = runTest {
        val store = store()
        active.value = listOf("a")
        val job = launch { deleter(store).delete("a") }
        advanceTimeBy(4_000)
        assertTrue("a" in workspaces)
        advanceTimeBy(2_000)
        job.join()
        assertEquals(emptyList<Turn>(), store.turns("a"))
        assertFalse("a" in workspaces)
    }

    
    @Test fun taskThatOutlivesTheWaitCannotWriteItsEndingBack() = runTest {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir).also {
            it.append("a", Turn("check the forecast", "sunny", "succeeded"))
            it.setProject("a", "proj-shared")
            it.append("b", Turn("book tickets", "ready", "succeeded"))
        }
        val staleEpoch = store.epoch("a")
        active.value = listOf("a")
        val job = launch {
            ConversationDeleter(store, active,
                cancelTasks = { calls += "cancel:$it" },
                schedulesOf = { id -> schedules.filterValues { it == id }.keys.sorted() },
                deleteWorkspace = { calls += "workspace:$it"; workspaces.remove(it) },
                io = EmptyCoroutineContext,
            ).delete("a")
        }
        runCurrent()
        advanceTimeBy(15_001)
        job.join()
        assertEquals(emptyList<Turn>(), store.turns("a"))

        store.append("a", Turn("check the forecast", "stopped", "cancelled", runId = "r-old"), runEpoch = staleEpoch)

        assertEquals(emptyList<Turn>(), store.turns("a"))
        assertEquals(listOf("b"), store.list().map { it.id })
        assertFalse(File(dir, "a.json").exists())
        assertFalse(File(dir, "a.project").exists())
    }

    
    @Test fun futureScheduledResultStartsAFreshConversation() = runTest {
        val store = store()
        val staleEpoch = store.epoch("a")
        deleter(store).delete("a")
        val freshEpoch = store.epoch("a")
        store.append("a", Turn("check the weather daily", "yesterday's", "succeeded"), runEpoch = staleEpoch)
        assertTrue(store.turns("a").isEmpty())
        store.append("a", Turn("check the weather daily", "sunny today", "succeeded"), runEpoch = freshEpoch)
        assertEquals(listOf("check the weather daily"), store.turns("a").map { it.userText })
        assertEquals(mapOf("t1" to "a", "t2" to "a", "t3" to "b"), schedules)
    }

    
    @Test fun recordsAreDeletedEvenIfTheWorkspaceFails() = runTest {
        val store = store()
        ConversationDeleter(store, active, {}, { emptyList() }, { error("no sandbox") }, io = EmptyCoroutineContext).delete("a")
        assertEquals(listOf("b"), store.list().map { it.id })
    }

    @Test fun failedHistoryDeletionLeavesTheWorkspaceForRetry() = runTest {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("a", Turn("check the forecast", "sunny", "succeeded"))
        assertTrue(File(dir, "a.json.tmp").mkdir())

        assertTrue(runCatching { deleter(store).delete("a") }.exceptionOrNull() is IOException)
        assertTrue("a" in workspaces)
        assertTrue(calls.isEmpty())
    }

    @Test fun deletingProjectConversationDeletesHistoryButKeepsSharedWorkspace() = runTest {
        val store = store()
        store.setProject("a", "proj-shared")
        var removedImportFor: String? = null
        ConversationDeleter(
            store, active,
            cancelTasks = { calls += "cancel:$it" },
            schedulesOf = { emptyList() },
            deleteWorkspace = { calls += "workspace:$it"; workspaces.remove(it) },
            stopWaitMs = 5_000,
            io = EmptyCoroutineContext,
            onDeleted = { removedImportFor = it },
        ).delete("a")

        assertEquals(listOf("b"), store.list().map { it.id })
        assertNull(store.projectId("a"))
        assertTrue("deleting a chat as a project member must not delete the shared workspace", "a" in workspaces)
        assertFalse(calls.any { it.startsWith("workspace:") })
        assertEquals("a", removedImportFor)
    }

    @Test fun theRecordsOfItsTasksGoWithTheChat() = runTest {
        val store = store()
        store.append("a", Turn("and tomorrow", "rain", "succeeded", runId = "run-1"))
        store.append("a", Turn("and after", "sun", "succeeded", runId = "run-2"))
        store.append("b", Turn("a train", "ready", "succeeded", runId = "run-3"))
        store.copyBranchImpl("a", "branch", turn = 1, includeTurn = true, title = null, origin = BranchOrigin("a", 1, true, 1L))
        val gone = mutableListOf<Set<String>>()
        fun delete() = ConversationDeleter(store, active, {}, { emptyList() }, {}, io = EmptyCoroutineContext, deleteRuns = { gone += it })

        delete().delete("branch")
        assertEquals("the chat it came from still shows that task", emptySet<String>(), gone.last())
        store.copyBranchImpl("a", "branch", turn = 1, includeTurn = true, title = null, origin = BranchOrigin("a", 1, true, 1L))
        delete().delete("a")
        assertEquals("the branch still shows the first", setOf("run-2"), gone.last())
        delete().delete("branch")
        assertEquals(setOf("run-1"), gone.last())
    }
}
