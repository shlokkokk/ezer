package com.shlok.ezer.core.engine.workspace.publiccopy
import com.shlok.ezer.core.engine.workspace.*
import com.shlok.ezer.core.workspace.FdSys
import com.shlok.ezer.core.workspace.OpenFd
import com.shlok.ezer.core.workspace.OpenHow
import com.shlok.ezer.core.workspace.SandboxError

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DirQuotaTest {
    private lateinit var root: File
    private lateinit var outside: File

    @Before fun setUp() {
        root = Files.createTempDirectory("dir-quota").toFile()
        outside = File(root, "outside").apply { File(this, "deep").mkdirs(); File(this, "deep/key.txt").writeText("private") }
    }
    @After fun tearDown() { root.walkBottomUp().onEnter { !Files.isSymbolicLink(it.toPath()) }.forEach { it.delete() } }

    @Test fun sizeCountsFilesInsideAndNotWhatLinksPointTo() {
        val run = run("a")
        link(File(run, "dir"), outside)
        link(File(run, "file"), File(outside, "deep/key.txt"))
        link(File(run, "loop"), run)
        link(File(run, "dead"), File(root, "none"))
        assertEquals(5, FolderQuota.sizeOf(run))
        assertEquals(0, FolderQuota.sizeOf(File(root, "missing")))
        assertEquals(3, FolderQuota.sizeOf(File(run, "one")))
    }

    @Test fun evictRemovesLinksAndLeavesTheirTargets() {
        val run = run("a")
        link(File(run, "dir"), outside)
        link(File(run, "sub/file"), File(outside, "deep/key.txt"))
        link(File(run, "loop"), run)
        link(File(run, "dead"), File(root, "none"))
        assertEquals(5, FolderQuota.evict(listOf(run), mapOf(run to 5L), need = 1))
        assertFalse(run.exists())
        assertEquals("private", File(outside, "deep/key.txt").readText())
    }

    @Test fun aRunFolderThatIsALinkIsOnlyALink() {
        val at = File(root, "a")
        link(at, outside)
        assertEquals(0, FolderQuota.sizeOf(at))
        FolderQuota.evict(listOf(at), mapOf(at to 0L), need = 1)
        assertFalse(Files.isSymbolicLink(at.toPath()))
        assertEquals("private", File(outside, "deep/key.txt").readText())
    }

    @Test fun evictStopsOnceEnoughIsFree() {
        val runs = listOf("a", "b", "c").map(::run)
        val sizes = runs.associateWith(FolderQuota::sizeOf)
        assertEquals(0, FolderQuota.evict(runs, sizes, need = 0))
        assertEquals(10, FolderQuota.evict(runs, sizes, need = 6))
        assertEquals(listOf(false, false, true), runs.map(File::exists))
        assertTrue(File(runs[2], "one").isFile)
    }

    private fun run(name: String): File = File(root, name).apply {
        File(this, "sub").mkdirs()
        File(this, "one").writeText("123")
        File(this, "sub/two").writeText("45")
    }

    private fun link(at: File, to: File) { Files.createSymbolicLink(at.toPath(), to.toPath()) }
}
