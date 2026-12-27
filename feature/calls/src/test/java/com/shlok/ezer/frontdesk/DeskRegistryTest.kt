package com.shlok.ezer.frontdesk

import com.shlok.ezer.cap.sandbox.JVM_GATE
import com.shlok.ezer.cap.sandbox.SandboxDirs
import com.shlok.ezer.cap.sandbox.SandboxWorkspaceFiles
import com.shlok.ezer.contracts.WorkspaceKey
import com.shlok.ezer.chat.AndroidBranchWorkspace
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.frontdesk.DeskReport
import com.shlok.ezer.core.engine.frontdesk.DeskSink
import com.shlok.ezer.core.engine.frontdesk.DeskTaskPhase
import com.shlok.ezer.core.engine.frontdesk.DeskTaskPort
import com.shlok.ezer.core.engine.frontdesk.DeskTools
import com.shlok.ezer.core.engine.frontdesk.DispatchOutcome
import com.shlok.ezer.core.workspace.SandboxTree
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DeskRegistryTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakePort : DeskTaskPort {
        val states = HashMap<String, MutableStateFlow<TaskState>>()
        override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?): DispatchOutcome {
            states["new"] = MutableStateFlow(TaskState.Running(1, "begin"))
            return DispatchOutcome.Started("new")
        }
        override fun state(taskId: String): StateFlow<TaskState>? = states[taskId]
        override fun queuePosition(taskId: String): Int? = null
        override fun steer(taskId: String, words: String) = false
        override fun answer(taskId: String, words: String) = false
        override fun cancel(taskId: String) = false
    }

    private object NoSink : DeskSink {
        override suspend fun record(conversationId: String, report: DeskReport) {}
    }

    @Test fun registryRestoresFromTurns() {
        val store = ConversationStore(tmp.newFolder())
        store.append("p", Turn("check weather for me", "good,handed to the background", "desk", deskTasks = listOf("c1")))
        store.append("c1", Turn("check Shanghai weather tomorrow", "sunny", "succeeded"))
        store.setDeskParent("c1", "p")
        val port = FakePort().apply { states["c1"] = MutableStateFlow(TaskState.Succeeded("sunny")) }
        val registry = DeskRegistry(store, port, NoSink, { null })

        val desk = registry.desk("p")
        assertSame(desk, registry.desk("p"))
        val view = desk.active.value.single()
        assertEquals("c1", view.taskId)
        assertEquals("check Shanghai weather tomorrow", view.title)
        assertEquals(DeskTaskPhase.Done, view.state)
    }

    @Test fun executorDispatchIsTrackedByTheDesk() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val registry = DeskRegistry(store, FakePort(), NoSink, { null })
        val result = registry.executor("p", AnyWords).execute(DeskTools.DISPATCH, buildJsonObject { put("words", "check the forecast") })
        assertEquals("started", result["status"].toString().trim('"'))
        assertEquals(listOf("new"), registry.desk("p").active.value.map { it.taskId })
    }

    @Test fun backgroundCarriesBoardAndMemory() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val registry = DeskRegistry(store, FakePort(), NoSink, { "- likes the window" })
        registry.executor("p", AnyWords).execute(DeskTools.DISPATCH, buildJsonObject { put("words", "book tickets") })
        val text = registry.background("p").render("book tickets")!!
        assertTrue(text.contains("book tickets"))
        assertTrue(text.contains("likes the window"))
    }

    @Test fun backgroundCarriesTheUsersMiniApps() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val said = mutableListOf<String>()
        val registry = DeskRegistry(store, FakePort(), NoSink, { null }, miniApps = { said += it; "ledger · use when tracking spending" })
        val text = registry.background("p").render("lunch cost 32 bucks")!!
        assertTrue(text, text.endsWith("${com.shlok.ezer.core.engine.frontdesk.DeskBackground.miniAppsHeading()}\nledger · use when tracking spending"))
        assertEquals(listOf("lunch cost 32 bucks"), said)
    }

    @Test fun deletedConversationDropsItsDesk() {
        val store = ConversationStore(tmp.newFolder())
        val registry = DeskRegistry(store, FakePort(), NoSink, { null })
        val desk = registry.desk("p")
        store.append("p", Turn("are you there", "at", "desk"))
        registry.forget("p")
        assertNotSame(desk, registry.desk("p"))
    }

    @Test fun carriedInboxFilesAreListedWithSizes() = runBlocking {
        assumeTrue("JVM gate requires Unix file attributes", tmp.root.toPath().fileSystem.supportedFileAttributeViews().contains("unix"))
        val dirs = SandboxDirs(tmp.newFolder("sandbox"), tmp.newFolder("tmp"), tmp.newFolder("lib"), JVM_GATE, SandboxTree())
        val parent = dirs.workspace(WorkspaceKey.Conversation("p"))
        File(parent, "inbox/notes").mkdirs()
        File(parent, "inbox/a.pdf").writeText("PDF-1")
        File(parent, "inbox/notes/b.txt").writeText("BB")

        assertEquals(
            listOf("/workspace/inbox/a.pdf" to 5L, "/workspace/inbox/notes/b.txt" to 2L),
            carryInboxFiles(AndroidBranchWorkspace(SandboxWorkspaceFiles(dirs)), "p", "c"),
        )
        val child = dirs.workspace(WorkspaceKey.Conversation("c"))
        assertEquals("PDF-1", File(child, "inbox/a.pdf").readText())
        assertEquals("BB", File(child, "inbox/notes/b.txt").readText())
    }

    @Test fun sharedWorkspaceListsExistingInboxFiles() = runBlocking {
        assumeTrue("JVM gate requires Unix file attributes", tmp.root.toPath().fileSystem.supportedFileAttributeViews().contains("unix"))
        val dirs = SandboxDirs(tmp.newFolder("sandbox"), tmp.newFolder("tmp"), tmp.newFolder("lib"), JVM_GATE, SandboxTree())
        val shared = WorkspaceKey.Project("proj")
        File(dirs.workspace(shared), "inbox").mkdirs()
        File(dirs.workspace(shared), "inbox/a.pdf").writeText("PDF-1")
        val workspace = AndroidBranchWorkspace(SandboxWorkspaceFiles(dirs) { shared })

        assertEquals(listOf("/workspace/inbox/a.pdf" to 5L), carryInboxFiles(workspace, "p", "c"))
    }
}
