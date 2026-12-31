package com.shlok.ezer.chat

import com.shlok.ezer.core.engine.agent.talk.DeskTurn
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

    
    @Test fun theChatsInWhichTheWorkWasDoneGoWithTheChat() = runTest {
        val store = store()
        for (id in listOf("c1", "c2")) { store.append(id, Turn("work", "done", "succeeded")); store.setDeskParent(id, "a") }
        store.append("d1", Turn("deeper", "done", "succeeded"))
        store.setDeskParent("d1", "c1")
        store.append("e1", Turn("work for b", "done", "succeeded"))
        store.setDeskParent("e1", "b")
        schedules["t4"] = "c1"
        val d = deleter(store)
        assertEquals(DeleteImpact(runningTask = false, schedules = 3, taskChats = 3), d.impact("a"))
        d.delete("a")
        assertEquals("the chat itself goes last", "workspace:a", calls.last())
        assertEquals(setOf("workspace:a", "workspace:c1", "workspace:c2", "workspace:d1"), calls.toSet())
        assertEquals(listOf("b"), store.list().map { it.id })
        assertEquals("the work of another chat stays", 1, store.turns("e1").size)
        assertEquals("schedules stay", 4, schedules.size)
    }

    /** A task that has just started has nothing saved yet. It is stopped too, and cannot come back as a chat of its own. */
    @Test fun aTaskStillRunningIsStoppedWithItsChat() = runTest {
        val store = store()
        store.setDeskParent("c1", "a")
        active.value = listOf("c1")
        val d = deleter(store)
        assertEquals(DeleteImpact(runningTask = true, schedules = 2, taskChats = 1), d.impact("a"))
        val epoch = store.epoch("c1")
        val job = launch { d.delete("a") }
        runCurrent()
        assertEquals(listOf("cancel:c1"), calls)
        assertEquals("nothing goes before it stopped", 1, store.turns("a").size)
        active.value = emptyList()
        job.join()
        assertTrue(store.epoch("c1") != epoch)
        assertEquals(listOf("b"), store.list().map { it.id })
    }

    /** A copy of a chat shows the same task cards. What is behind them goes with the last chat that shows it. */
    @Test fun whatACopyStillShowsMovesToTheCopy() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("first", "done", DeskTurn.STATUS, deskTasks = listOf("task-one")))
        store.append("a", Turn("second", "done", DeskTurn.STATUS, deskTasks = listOf("task-two")))
        for (id in listOf("task-one", "task-two")) { store.append(id, Turn("work", "done", "succeeded")); store.setDeskParent(id, "a") }
        store.branch("a", "copy", 0, "copy", BranchOrigin("a", 0, true, at = 1L))
        val d = deleter(store)
        assertEquals(1, d.impact("a").taskChats)
        d.delete("a")
        assertEquals("copy", store.deskParent("task-one"))
        assertEquals(1, store.turns("task-one").size)
        assertTrue(store.turns("task-two").isEmpty())
        assertEquals("the moved one is not in the list", listOf("copy"), store.list().map { it.id })
        d.delete("copy")
        assertTrue(store.turns("task-one").isEmpty())
        assertTrue(store.list().isEmpty())
    }

    @Test fun deletingTheCopyLeavesTheWorkWithTheFirstChat() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("first", "done", DeskTurn.STATUS, deskTasks = listOf("task-one")))
        store.append("task-one", Turn("work", "done", "succeeded"))
        store.setDeskParent("task-one", "a")
        store.branch("a", "copy", 0, "copy", BranchOrigin("a", 0, true, at = 1L))
        val d = deleter(store)
        assertEquals(0, d.impact("copy").taskChats)
        d.delete("copy")
        assertEquals("a", store.deskParent("task-one"))
        assertEquals(1, store.turns("task-one").size)
    }

    /** Several names, because the order in which a folder lists its files depends on them and on the disk. */
    @Test fun whenATaskChatCannotBeDeletedTheChatStays() = runTest {
        for (task in (1..24).map { "task-$it" }) {
            val dir = tmp.newFolder()
            val store = ConversationStore(dir)
            store.append("a", Turn("check", "sunny", "succeeded"))
            store.append(task, Turn("work", "done", "succeeded"))
            store.setTitle(task, "Work")
            store.setDeskParent(task, "a")
            // A folder where a file belongs makes deleting it fail.
            val main = dir.listFiles()!!.single { it.name == "$task.jsonl" || it.name == "$task.json" }
            File(dir, main.name + ".stuck").mkdirs()
            assertTrue(runCatching { deleter(store).delete("a") }.isFailure)
            assertEquals(task, "a", store.deskParent(task))
            assertEquals(task, "Work", store.title(task))
            assertEquals(listOf("a"), store.list().map { it.id })
            assertTrue(File(dir, main.name + ".stuck").delete())
            deleter(store).delete("a")
            assertTrue(store.list().isEmpty())
            assertNull(store.deskParent(task))
        }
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
