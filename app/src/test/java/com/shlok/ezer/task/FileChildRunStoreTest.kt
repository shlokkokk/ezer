package com.shlok.ezer.task

import com.shlok.ezer.core.run.ChildPhase
import com.shlok.ezer.core.run.ChildRecord
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FileChildRunStoreTest {
    @Test fun runningChildBecomesUnknownAfterRestart() {
        val file = Files.createTempDirectory("child-test").resolve("children.json").toFile()
        FileChildRunStore(file).save(ChildRecord("child", "parent", ChildPhase.Running, atMs = 10))
        val restored = FileChildRunStore(file)
        assertEquals(ChildPhase.Unknown, restored.get("child")?.phase)
        assertEquals(ChildPhase.Unknown, FileChildRunStore(file).get("child")?.phase)
    }

    @Test fun endedChildrenAreTrimmedToTheMostRecentWhileRunningOnesStay() {
        val file = Files.createTempDirectory("child-trim").resolve("children.json").toFile()
        val store = FileChildRunStore(file, maxEnded = 2)
        store.save(ChildRecord("running", "parent", ChildPhase.Running, atMs = 1))
        listOf(ChildPhase.Completed, ChildPhase.Failed, ChildPhase.Interrupted, ChildPhase.Completed)
            .forEachIndexed { i, phase -> store.save(ChildRecord("ended$i", "parent", phase, atMs = 2L + i)) }
        assertEquals(listOf("running", "ended2", "ended3"), store.all().map { it.id })
        assertEquals(listOf("ended2", "ended3"), FileChildRunStore(file).all().map { it.id }.filter { it != "running" })
    }

    
    @Test fun failedWriteKeepsTheDiskAndMemoryAtThePreviousCommittedState() {
        val dir = Files.createTempDirectory("child-failure").toFile()
        try {
            val file = dir.resolve("children.json")
            val store = FileChildRunStore(file, maxEnded = 1)
            val first = ChildRecord("first", "parent", ChildPhase.Completed, atMs = 1)
            store.save(first)
            val disk = file.readText()
            assertTrue(dir.resolve("children.json.tmp").mkdir())
            try {
                store.save(ChildRecord("second", "parent", ChildPhase.Completed, atMs = 2))
                fail("save must throw when the disk write fails")
            } catch (_: IOException) { }
            assertEquals(listOf(first), store.all())
            assertEquals(disk, file.readText())
            assertEquals(listOf(first), FileChildRunStore(file).all())
        } finally { dir.deleteRecursively() }
    }
}
