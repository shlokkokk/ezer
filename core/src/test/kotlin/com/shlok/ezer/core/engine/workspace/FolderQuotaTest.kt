package com.shlok.ezer.core.engine.workspace

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FolderQuotaTest {
    private val root = Files.createTempDirectory("quota").toFile()
    private val outside = File(root, "outside").apply { File(this, "deep").mkdirs(); File(this, "deep/key.txt").writeText("private") }

    @After fun tearDown() = root.wipe()

    private fun run(name: String) = File(root, name).apply { File(this, "sub").mkdirs(); File(this, "one").writeText("123"); File(this, "sub/two").writeText("45") }

    @Test fun linksCountNothingAndTheirTargetsStay() {
        val run = run("a")
        link(File(run, "dir"), outside); link(File(run, "sub/file"), File(outside, "deep/key.txt")); link(File(run, "loop"), run); link(File(run, "dead"), File(root, "none"))
        val before = outside.snapshot()
        assertEquals(5, FolderQuota.sizeOf(run))
        assertEquals(5, FolderQuota.evict(listOf(run), mapOf(run to 5L), need = 1))
        assertFalse(run.exists())
        val alias = File(root, "alias").also { link(it, outside) }
        assertEquals(0, FolderQuota.sizeOf(alias))
        FolderQuota.evict(listOf(alias), emptyMap(), need = 1)
        assertFalse(Files.isSymbolicLink(alias.toPath()))
        assertEquals(before, outside.snapshot())
    }

    @Test fun missingFoldersAndPlainFiles() {
        assertEquals(0, FolderQuota.sizeOf(File(root, "none")))
        assertEquals(3, FolderQuota.sizeOf(File(run("a"), "one")))
    }

    @Test fun stopsInOrderAsSoonAsEnoughIsFree() {
        val runs = listOf("a", "b", "c").map(::run)
        val sizes = runs.associateWith(FolderQuota::sizeOf)
        assertEquals(0, FolderQuota.evict(runs, sizes, need = 0))
        assertEquals(0, FolderQuota.evict(runs, sizes, need = -1))
        assertEquals(10, FolderQuota.evict(runs, sizes, need = 6))
        assertEquals(listOf(false, false, true), runs.map(File::exists))
        assertEquals(5, FolderQuota.evict(runs, sizes, need = 100))
    }

    @Test fun onlyWhatThisCallDeletedCounts() {
        val a = run("a"); val b = run("b")
        val sizes = mapOf(a to 5L, File(root, "gone") to 50L)
        assertEquals(5, FolderQuota.evict(listOf(File(root, "gone"), a, a, b), sizes, need = 100))
        assertTrue(root.list()!!.toList() == listOf("outside"))
    }
}
