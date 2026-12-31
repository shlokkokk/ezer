package com.shlok.ezer.cap.sandbox

import com.shlok.ezer.core.engine.workspace.TreeLock
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import com.shlok.ezer.contracts.WorkspaceKey

class SandboxUsageReaderTest {
    private val tmp: File = Files.createTempDirectory("usage").toFile()
    private val dirs = SandboxDirs(File(tmp, "files/sandbox"), File(tmp, "cache"), File(tmp, "lib"), JVM_GATE, TreeLock())
    private val active = mutableListOf<String>()
    private val reader = SandboxUsageReader(dirs, { listOf(WorkspaceConversation("a", "track the parcel"), WorkspaceConversation("b", "tidy the sheet")) }, { active })

    
    private val outside = File(tmp, "outside").apply { mkdirs() }
    private val big = File(outside, "big.bin").apply { writeBytes(ByteArray(50_000)) }

    private fun workspace(id: String, bytes: Int): File = dirs.workspace(WorkspaceKey.Conversation(id)).apply {
        mkdirs()
        File(this, "inbox").mkdirs()
        File(this, "inbox/a.txt").writeBytes(ByteArray(bytes))
        Files.createSymbolicLink(File(this, "link-file").toPath(), big.toPath())
        Files.createSymbolicLink(File(this, "link-dir").toPath(), outside.toPath())
    }

    @Test fun sizesDoNotFollowLinksAndNameTheChat() {
        workspace("a", 300)
        workspace("b", 1_000)
        File(dirs.work, "c-gone").apply { mkdirs(); File(this, "x").writeBytes(ByteArray(10)) }
        File(dirs.rootfs, "bin").apply { mkdirs(); File(this, "sh").writeBytes(ByteArray(70)) }
        active += "a"
        val u = reader.read()
        assertEquals(listOf(1_000L, 300L, 10L), u.workspaces.map { it.bytes })
        assertEquals(listOf("tidy the sheet", "track the parcel", null), u.workspaces.map { it.title })
        assertEquals(listOf(false, true, false), u.workspaces.map { it.busy })
        assertNull("deleted chats are not recognized", u.workspaces.last().conversationId)
        assertEquals(70L, u.runtime)
        assertEquals(70L + 1_310L, u.total)
    }

    @Test fun clearingDeletesOnlyTheWorkspaceNotWhatLinksPointTo() = runBlocking {
        val b = workspace("b", 1_000)
        assertTrue(reader.clear(b.name))
        assertFalse(b.exists())
        assertTrue("the file the link points to is still there", big.isFile)
        assertEquals(50_000L, big.length())
    }

    @Test fun aChatWithARunningTaskIsNotCleared() = runBlocking {
        val a = workspace("a", 300)
        val b = workspace("b", 1_000)
        active += "a"
        assertFalse(reader.clear(a.name))
        assertTrue(File(a, "inbox/a.txt").isFile)
        assertEquals("left one running", 1, reader.clearAll())
        assertTrue(a.exists())
        assertFalse(b.exists())
        assertTrue(big.isFile)
    }

    @Test fun projectWorkspacesShowProjectNameAndBusyAcrossMemberChats() = runBlocking {
        val proj = WorkspaceProject(id = "proj-1", name = "research project")
        val projDir = dirs.workspace(WorkspaceKey.Project(proj.id)).apply {
            mkdirs()
            File(this, "data.bin").writeBytes(ByteArray(400))
        }
        val soloDir = dirs.workspace(WorkspaceKey.Conversation("solo")).apply {
            mkdirs()
            File(this, "note.txt").writeBytes(ByteArray(120))
        }
        val activeMembers = mutableListOf("c1")
        val readerWithProjects = SandboxUsageReader(
            dirs,
            conversations = {
                listOf(
                    WorkspaceConversation("c1", "retrieve", projectId = proj.id),
                    WorkspaceConversation("c2", "summary", projectId = proj.id),
                    WorkspaceConversation("solo", "standalone chat"),
                )
            },
            active = { activeMembers },
            projects = { listOf(proj) },
        )

        val u = readerWithProjects.read()
        assertEquals(listOf("research project", "standalone chat"), u.workspaces.map { it.title })
        assertEquals(listOf(proj.id, null), u.workspaces.map { it.projectId })
        assertEquals(listOf(null, "solo"), u.workspaces.map { it.conversationId })
        assertEquals(listOf(true, false), u.workspaces.map { it.busy })
        assertFalse(readerWithProjects.clear(projDir.name))

        activeMembers.clear()
        assertTrue(readerWithProjects.clear(projDir.name))
        assertFalse(projDir.exists())
        assertTrue(soloDir.exists())
    }
}
