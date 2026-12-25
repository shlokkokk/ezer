package com.shlok.ezer.core.workspace

import com.shlok.ezer.core.workspace.AtomicFiles.Fallback
import com.shlok.ezer.core.workspace.AtomicFiles.Move
import com.shlok.ezer.core.workspace.AtomicFiles.Quarantine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AtomicFilesTest {
    private lateinit var root: File

    @Before fun setUp() { root = Files.createTempDirectory("atomic-files").toFile() }
    @After fun tearDown() {
        root.walkTopDown().forEach { it.setWritable(true) }
        root.deleteRecursively()
    }

    @Test fun everyMoveReplacesExistingTarget() {
        for (move in Move.entries) for (durable in listOf(false, true)) {
            val target = File(root, "$move-$durable.json").apply { writeText("old") }
            assertTrue(AtomicFiles.write(target, "new-$move", durable, move))
            assertEquals("new-$move", target.readText())
            assertFalse(AtomicFiles.tempFor(target).exists())
        }
    }

    @Test fun createsMissingTargetAndWritesBytesAsIs() {
        val target = File(root, "a.bin")
        val bytes = byteArrayOf(0, 1, -1, 42)
        assertTrue(AtomicFiles.write(target, bytes, durable = true, move = Move.Rename))
        assertTrue(bytes.contentEquals(target.readBytes()))
    }

    @Test fun textIsUtf8() {
        val target = File(root, "t.txt")
        AtomicFiles.write(target, "\u4E2D\u6587 ✓", durable = false)
        assertEquals("\u4E2D\u6587 ✓", target.readText(Charsets.UTF_8))
    }

    @Test fun defaultTempSitsNextToTarget() {
        assertEquals(File(root, "x.json.tmp"), AtomicFiles.tempFor(File(root, "x.json")))
    }

    @Test fun customTempIsUsedAndConsumed() {
        val target = File(root, "c.json")
        val temp = File(root, "elsewhere.tmp")
        assertTrue(AtomicFiles.write(target, "v", durable = false, move = Move.Rename, temp = temp))
        assertEquals("v", target.readText())
        assertFalse(temp.exists())
        assertFalse(AtomicFiles.tempFor(target).exists())
    }

    @Test fun missingParentIsNotCreated() {
        val target = File(root, "no/such/dir/f.json")
        assertThrows(IOException::class.java) { AtomicFiles.write(target, "v", durable = true) }
        assertThrows(IOException::class.java) { AtomicFiles.write(target, "v", durable = false) }
        assertFalse(target.parentFile.exists())
    }

    @Test fun renameFailureWithoutFallbackReportsFalseAndKeepsTemp() {
        val target = nonEmptyDir("r")
        assertFalse(AtomicFiles.write(target, "v", durable = false, move = Move.Rename))
        assertEquals("v", AtomicFiles.tempFor(target).readText())
    }

    @Test fun atomicFailureThrowsAndKeepsTemp() {
        val target = nonEmptyDir("a")
        assertThrows(IOException::class.java) { AtomicFiles.write(target, "v", durable = true, move = Move.Atomic) }
        assertEquals("v", AtomicFiles.tempFor(target).readText())
    }

    @Test fun atomicThenRenameReportsFalseWhenBothFail() {
        val target = nonEmptyDir("ar")
        assertFalse(AtomicFiles.write(target, "v", durable = false, move = Move.AtomicThenRename))
        assertTrue(AtomicFiles.tempFor(target).exists())
    }

    @Test fun deleteAndRetryReportsFalseWhenTargetCannotBeDeleted() {
        val target = nonEmptyDir("d")
        assertFalse(AtomicFiles.write(target, "v", durable = false, move = Move.Rename, fallback = Fallback.DeleteAndRetry))
        assertTrue(target.isDirectory)
    }

    @Test fun writeDirectThrowsWhenTargetCannotBeWritten() {
        val target = nonEmptyDir("w")
        assertThrows(IOException::class.java) {
            AtomicFiles.write(target, "v", durable = false, move = Move.Rename, fallback = Fallback.WriteDirect)
        }
    }

    @Test fun deleteAndRetrySucceedsOnceTargetIsGone() {
        val target = File(root, "e").apply { mkdir() }
        assertTrue(AtomicFiles.write(target, "v", durable = false, move = Move.Rename, fallback = Fallback.DeleteAndRetry))
        assertEquals("v", target.readText())
        assertFalse(AtomicFiles.tempFor(target).exists())
    }

    @Test fun writeDirectOverwritesTargetWhenRenameIsRefused() {
        for (move in listOf(Move.Rename, Move.AtomicThenRename)) {
            val (target, temp) = readOnlyDirTarget("ro-$move")
            assertTrue(AtomicFiles.write(target, "new", durable = true, move = move, fallback = Fallback.WriteDirect, temp = temp))
            assertEquals("new", target.readText())
            assertFalse(temp.exists())
        }
    }

    @Test fun refusedRenameWithoutFallbackLeavesTargetAlone() {
        val (target, temp) = readOnlyDirTarget("ro-none")
        assertFalse(AtomicFiles.write(target, "new", durable = false, move = Move.Rename, temp = temp))
        assertEquals("old", target.readText())
        assertTrue(temp.exists())
        val (target2, temp2) = readOnlyDirTarget("ro-atomic")
        assertThrows(IOException::class.java) { AtomicFiles.write(target2, "new", durable = false, temp = temp2) }
        assertEquals("old", target2.readText())
    }

    @Test fun copyCorruptKeepsOriginalAndDedupes() {
        val f = File(root, "runs.json").apply { writeText("first") }
        val a = AtomicFiles.quarantine(f, Quarantine.CopyCorrupt, now = 5)!!
        f.writeText("second")
        val b = AtomicFiles.quarantine(f, Quarantine.CopyCorrupt, now = 5)!!
        assertEquals("runs.json.corrupt-5", a.name)
        assertEquals("runs.json.corrupt-5-1", b.name)
        assertEquals(listOf("first", "second"), listOf(a.readText(), b.readText()))
        assertEquals("second", f.readText())
    }

    @Test fun copyCorruptThrowsWhenSourceIsMissing() {
        assertThrows(Exception::class.java) { AtomicFiles.quarantine(File(root, "gone"), Quarantine.CopyCorrupt, now = 1) }
    }

    @Test fun renameStylesMoveFileAway() {
        val c = File(root, "q.json").apply { writeText("x") }
        val moved = AtomicFiles.quarantine(c, Quarantine.RenameCorrupt, now = 7)!!
        assertEquals("q.json.corrupt-7", moved.name)
        assertFalse(c.exists())
        assertEquals("x", moved.readText())

        val b = File(root, "p.json").apply { writeText("y") }
        assertEquals("p.json.bad-9", AtomicFiles.quarantine(b, Quarantine.RenameBad, now = 9)!!.name)
        assertFalse(b.exists())
    }

    @Test fun renameDedupesUnlessToldNot() {
        val f = File(root, "d.json")
        File(root, "d.json.corrupt-3").writeText("earlier")
        f.writeText("later")
        assertEquals("d.json.corrupt-3-1", AtomicFiles.quarantine(f, Quarantine.RenameCorrupt, now = 3)!!.name)
        assertEquals("earlier", File(root, "d.json.corrupt-3").readText())

        f.writeText("latest")
        val kept = AtomicFiles.quarantine(f, Quarantine.RenameCorrupt, now = 3, dedupe = false)!!
        assertEquals("d.json.corrupt-3", kept.name)
        assertEquals("latest", kept.readText())
    }

    @Test fun renameFailureReturnsNull() {
        assertNull(AtomicFiles.quarantine(File(root, "none.json"), Quarantine.RenameCorrupt, now = 1))
        assertNull(AtomicFiles.quarantine(File(root, "none.json"), Quarantine.RenameBad, now = 1))
    }

    @Test fun moveBrokenUsesSecondStampAndDedupes() {
        val now = 1_700_000_000_000L
        val stamp = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).format(now)
        val f = File(root, "m.bin").apply { writeText("1") }
        assertEquals("m.bin.broken-$stamp", AtomicFiles.quarantine(f, Quarantine.MoveBroken, now)!!.name)
        f.writeText("2")
        assertEquals("m.bin.broken-$stamp-1", AtomicFiles.quarantine(f, Quarantine.MoveBroken, now)!!.name)
        assertFalse(f.exists())
    }

    @Test fun moveBrokenThrowsWhenSourceIsMissing() {
        assertThrows(IOException::class.java) { AtomicFiles.quarantine(File(root, "gone.bin"), Quarantine.MoveBroken, now = 1) }
    }

    @Test fun deleteAndRetryKeepsTheOldFileWhenTheNewOneCannotMoveIn() {
        val target = File(root, "k.json").apply { writeText("old") }
        val temp = onOtherDisk()
        try {
            assertFalse(AtomicFiles.write(target, "new", durable = false, move = Move.Rename, fallback = Fallback.DeleteAndRetry, temp = temp))
            assertEquals("old", target.readText())
            assertEquals("new", temp.readText())
            assertEquals(listOf("k.json"), root.list()!!.toList())
        } finally {
            temp.delete()
        }
    }

    @Test fun writeDirectSavesFromATempOnAnotherDisk() {
        val target = File(root, "w.json").apply { writeText("old") }
        val temp = onOtherDisk()
        assertTrue(AtomicFiles.write(target, "new", durable = false, move = Move.Rename, fallback = Fallback.WriteDirect, temp = temp))
        assertEquals("new", target.readText())
        assertFalse(temp.exists())
    }

    @Test fun deleteAndRetryPutsALinkBackAsALink() {
        val real = File(root, "real").apply { mkdir(); File(this, "inside").writeText("keep") }
        val target = File(root, "l.json").also { Files.createSymbolicLink(it.toPath(), real.toPath()) }
        val temp = onOtherDisk()
        try {
            assertFalse(AtomicFiles.write(target, "new", durable = false, move = Move.Rename, fallback = Fallback.DeleteAndRetry, temp = temp))
            assertTrue(Files.isSymbolicLink(target.toPath()))
            assertEquals("keep", File(real, "inside").readText())
        } finally {
            temp.delete()
        }
    }

    @Test fun deleteAndRetryClearsTheOldFileLeftByACrash() {
        val target = File(root, "c.json")
        val left = File(root, "c.json.old.tmp").apply { writeText("older") }
        assertTrue(AtomicFiles.write(target, "new", durable = false, move = Move.Rename, fallback = Fallback.DeleteAndRetry))
        assertEquals("new", target.readText())
        assertFalse(left.exists())
    }

    @Test fun manyWritersOfOneFileEachSaveOneWholeContent() {
        val target = File(root, "shared.json")
        // The same file under another spelling, as with /data/data and /data/user/0.
        val alias = File(root, "alias").also { Files.createSymbolicLink(it.toPath(), root.toPath()) }
        val contents = (0 until 8).map { i -> ByteArray(20_000 * (i + 1)) { i.toByte() } }
        val variants = listOf(Move.Atomic to Fallback.None, Move.Rename to Fallback.DeleteAndRetry, Move.AtomicThenRename to Fallback.WriteDirect)
        inParallel(8) { i ->
            val (move, fallback) = variants[i % variants.size]
            repeat(100) { n ->
                assertTrue(AtomicFiles.write(if (i % 2 == 0) target else File(alias, "shared.json"), contents[i], durable = n % 25 == 0, move = move, fallback = fallback))
                val seen = target.readBytes()
                assertTrue("mixed content of ${seen.size} bytes", contents.any { it.contentEquals(seen) })
            }
        }
        assertFalse(AtomicFiles.tempFor(target).exists())
        assertEquals(0, AtomicFiles.lockCount())
        assertTrue(alias.delete())
    }

    @Test fun manyFilesLeaveNoLocksBehind() {
        inParallel(8) { i ->
            repeat(200) { n ->
                val target = File(root, "f-${(i + n) % 20}.json")
                AtomicFiles.write(target, "v", durable = false, move = Move.Rename)
                assertThrows(IOException::class.java) { AtomicFiles.write(File(root, "none/f-$n"), "v", durable = false) }
            }
        }
        assertEquals(0, AtomicFiles.lockCount())
    }

    private fun inParallel(threads: Int, block: (Int) -> Unit) {
        val pool = Executors.newFixedThreadPool(threads)
        try {
            val start = CountDownLatch(1)
            val jobs = (0 until threads).map { i -> pool.submit { start.await(); block(i) } }
            start.countDown()
            jobs.forEach { it.get(60, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }

    /** A temp file that cannot be renamed into [root], because it is on another file system. */
    private fun onOtherDisk(): File {
        val shm = File("/dev/shm")
        assumeTrue(shm.isDirectory && shm.canWrite() && Files.getFileStore(shm.toPath()) != Files.getFileStore(root.toPath()))
        return File.createTempFile("atomic-files", ".tmp", shm)
    }

    private fun nonEmptyDir(name: String): File =
        File(root, name).apply { mkdir(); File(this, "inside").writeText("keep") }

    
    private fun readOnlyDirTarget(name: String): Pair<File, File> {
        val dir = File(root, name).apply { mkdir() }
        val target = File(dir, "f.json").apply { writeText("old") }
        val temp = File(File(root, "$name-tmp").apply { mkdir() }, "f.json.tmp")
        assumeTrue(dir.setWritable(false, false))
        assumeTrue(!File(dir, "probe").let { runCatching { it.createNewFile() }.getOrDefault(false) })
        return target to temp
    }
}
