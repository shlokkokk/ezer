package com.shlok.ezer.core.cap.sandbox

import com.shlok.ezer.core.sandbox.SandboxPort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import com.shlok.ezer.core.engine.workspace.WorkspacePaths

abstract class SandboxPathContract {
    protected abstract fun sandbox(): SandboxPort
    
    protected abstract fun outsideDir(): File
    protected open val workspace = "contract-ws"

    private val sb by lazy { sandbox() }
    private fun wsRoot(): File = sb.hostPath(workspace, WorkspacePaths.WORKSPACE, forWrite = true)!!.also { it.mkdirs() }
    private fun freshOutside(): File = File(outsideDir(), "case-${System.nanoTime()}").apply { mkdirs() }

    @Test fun relativeAndAbsoluteNameTheSameFile() {
        val a = sb.hostPath(workspace, "d/a.txt", forWrite = true)
        assertNotNull(a)
        assertEquals(a, sb.hostPath(workspace, "/workspace/d/a.txt", forWrite = true))
        assertEquals(a, sb.hostPath(workspace, "/workspace/x/../d/./a.txt", forWrite = false))
        assertTrue(a!!.canonicalPath.startsWith(wsRoot().canonicalPath + File.separator))
    }

    @Test fun escapesRejected() {
        for (p in listOf("../x", "/workspace/../x", "/etc/passwd", "/workspacex/a", "/opt/ezer/skills/../../../x")) {
            assertNull(p, sb.hostPath(workspace, p, forWrite = false))
            assertNull(p, sb.hostPath(workspace, p, forWrite = true))
        }
    }

    @Test fun skillsReadableNotWritable() {
        assertNotNull(sb.hostPath(workspace, "/opt/ezer/skills/domain/x/SKILL.md", forWrite = false))
        assertNull(sb.hostPath(workspace, "/opt/ezer/skills/domain/x/SKILL.md", forWrite = true))
    }

    @Test fun symlinkOutOfWorkspaceRejected() {
        val out = freshOutside()
        File(out, "secret").writeText("key")
        val root = wsRoot()
        Files.createSymbolicLink(File(root, "out-${out.name}").toPath(), out.toPath())
        Files.createSymbolicLink(File(root, "dangling-${out.name}").toPath(), File(out, "not-yet").toPath())
        for (p in listOf("out-${out.name}", "out-${out.name}/secret", "out-${out.name}/new.txt", "dangling-${out.name}")) {
            assertNull(p, sb.hostPath(workspace, p, forWrite = false))
            assertNull(p, sb.hostPath(workspace, p, forWrite = true))
        }
    }

    @Test fun workspacesAreSeparate() {
        assertNotEquals(sb.hostPath("$workspace-a", "f.txt", forWrite = true), sb.hostPath("$workspace-b", "f.txt", forWrite = true))
    }

    @Test fun saveOutputStaysInWorkspace() {
        val path = sb.saveOutput(workspace, "full output")
        assertTrue(path, path.startsWith("/workspace/.ezer/out-"))
        assertEquals("full output", sb.hostPath(workspace, path, forWrite = false)!!.readText())
        val out = freshOutside()
        val ezer = File(wsRoot(), ".ezer")
        ezer.deleteRecursively()
        Files.createSymbolicLink(ezer.toPath(), out.toPath())
        try {
            assertThrows(Exception::class.java) { sb.saveOutput(workspace, "leak") }
            assertTrue(out.list()!!.isEmpty())
        } finally {
            Files.delete(ezer.toPath())
        }
    }
}
