package com.shlok.ezer.core.engine.workspace

import com.shlok.ezer.core.engine.workspace.DamagedFiles.Quarantine
import com.shlok.ezer.core.engine.workspace.FileSaver.Fallback
import com.shlok.ezer.core.engine.workspace.FileSaver.Move
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class FileSaverTest {
    private val root = Files.createTempDirectory("saver").toFile()
    private val others = mutableListOf<File>()

    @After fun tearDown() { root.wipe(); others.forEach { it.delete() } }

    private fun every(block: (Move, Fallback, Boolean) -> Unit) {
        for (move in Move.entries) for (fallback in Fallback.entries) for (durable in listOf(true, false)) block(move, fallback, durable)
    }

    private fun onOtherDisk(): File {
        val shm = File("/dev/shm")
        assumeTrue(shm.isDirectory && shm.canWrite() && Files.getFileStore(shm.toPath()) != Files.getFileStore(root.toPath()))
        return File.createTempFile("saver", ".tmp", shm).also { others += it }
    }

    private fun fullFolder(name: String) = File(root, name).apply { mkdir(); File(this, "inside").writeText("keep") }

    @Test fun everyWaySavesAndLeavesNoOtherFile() = every { move, fallback, durable ->
        val target = File(root, "a.json")
        File(root, "a.json.tmp").writeText("left over from a crash, and longer than the new text")
        for (text in listOf("first", "", "\u4E2D\u6587 \u2713", "x".repeat(200_000))) {
            assertTrue(FileSaver.write(target, text, durable, move, fallback))
            assertArrayEquals(text.toByteArray(), target.readBytes())
            assertEquals(listOf("a.json"), root.list()!!.toList())
        }
        target.delete()
    }

    @Test fun aFailedTempFileLeavesTheTarget() = every { move, fallback, durable ->
        val target = File(root, "a.json").apply { writeText("old") }
        val temp = File(root, "a.json.tmp").apply { mkdirs() }
        assertThrows(IOException::class.java) { FileSaver.write(target, "new", durable, move, fallback) }
        assumeTrue(File("/dev/full").exists())
        assertThrows(IOException::class.java) { FileSaver.write(target, "new", durable, move, fallback, temp = File("/dev/full")) }
        assertEquals("old", target.readText())
        assertThrows(IOException::class.java) { FileSaver.write(File(root, "no/such/a"), "new", durable, move, fallback) }
        assertFalse(File(root, "no").exists())
        temp.delete()
    }

    @Test fun aFullFolderInPlaceOfTheTargetStays() = every { move, fallback, durable ->
        val target = fullFolder("f")
        val save = { FileSaver.write(target, "v", durable, move, fallback) }
        if (move == Move.Atomic || fallback == Fallback.WriteDirect) assertThrows(IOException::class.java) { save() } else assertFalse(save())
        assertEquals("v", FileSaver.tempFor(target).readText())
        assertEquals("keep", File(target, "inside").readText())
        assertEquals(setOf("f", "f.tmp"), root.list()!!.toSet())
    }

    @Test fun anEmptyFolderGivesWayWhenAskedTo() {
        for (move in Move.entries) {
            val target = File(root, "e-$move").apply { mkdir() }
            assertTrue(FileSaver.write(target, "v", durable = true, move = move, fallback = Fallback.DeleteAndRetry))
            assertEquals("v", target.readText())
        }
        assertEquals(3, root.list()!!.size)
    }

    @Test fun aTempFileOnAnotherDiskNeverCostsTheOldContent() {
        val target = File(root, "k.json").apply { writeText("old") }
        val temp = onOtherDisk()
        for (move in listOf(Move.Rename, Move.AtomicThenRename)) for (fallback in listOf(Fallback.None, Fallback.DeleteAndRetry)) {
            assertFalse(FileSaver.write(target, "new", durable = true, move = move, fallback = fallback, temp = temp))
            assertEquals("old" to "new", target.readText() to temp.readText())
            assertEquals(listOf("k.json"), root.list()!!.toList())
        }
        for (fallback in listOf(Fallback.None, Fallback.DeleteAndRetry))
            assertThrows(IOException::class.java) { FileSaver.write(target, "new", durable = false, fallback = fallback, temp = temp) }
        assertEquals("old", target.readText())
        for (move in Move.entries) {
            target.writeText("old and long")
            assertTrue(FileSaver.write(target, "$move", durable = true, move = move, fallback = Fallback.WriteDirect, temp = temp))
            assertEquals("$move", target.readText())
            assertFalse(temp.exists())
        }
    }

    @Test fun aSetAsideLinkComesBackAsALinkAndAnOldLeftOverGoes() {
        val real = fullFolder("real")
        val target = File(root, "l.json").also { link(it, real) }
        assertFalse(FileSaver.write(target, "new", durable = false, move = Move.Rename, fallback = Fallback.DeleteAndRetry, temp = onOtherDisk()))
        assertTrue(Files.isSymbolicLink(target.toPath()))
        assertEquals("keep", File(real, "inside").readText())
        File(root, "c.json.old.tmp").writeText("older")
        assertTrue(FileSaver.write(File(root, "c.json"), "new", durable = false, move = Move.Rename, fallback = Fallback.DeleteAndRetry))
        assertEquals(setOf("real", "l.json", "c.json"), root.list()!!.toSet())
    }

    @Test fun aLinkedTargetIsReplacedAndNotWrittenThrough() {
        val real = File(root, "real").apply { writeText("keep") }
        for (move in Move.entries) {
            val target = File(root, "l-$move").also { link(it, real) }
            assertTrue(FileSaver.write(target, "new", durable = true, move = move))
            assertFalse(Files.isSymbolicLink(target.toPath()))
        }
        assertEquals("keep", real.readText())
    }

    @Test fun writersOfOneFileNeverMix() {
        val target = File(root, "shared.json")
        val alias = File(root, "alias").also { link(it, root) }
        val contents = List(8) { i -> ByteArray(20_000 * (i + 1)) { i.toByte() } }
        val variants = listOf(Move.Atomic to Fallback.None, Move.Rename to Fallback.DeleteAndRetry, Move.AtomicThenRename to Fallback.WriteDirect)
        val pool = Executors.newFixedThreadPool(8)
        try {
            List(8) { i ->
                pool.submit {
                    val (move, fallback) = variants[i % variants.size]
                    val mine = if (i % 2 == 0) target else File(alias, "shared.json")
                    repeat(100) { n ->
                        assertTrue(FileSaver.write(mine, contents[i], durable = n % 25 == 0, move = move, fallback = fallback))
                        val seen = target.readBytes()
                        assertTrue("mixed content of ${seen.size} bytes", contents.any { it.contentEquals(seen) })
                    }
                }
            }.forEach { it.get(60, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
        assertFalse(FileSaver.tempFor(target).exists())
    }

    @Test(timeout = 120_000) fun afterAKillTheFileIsOldOrNewAndTheNextSaveWorks() {
        val target = File(root, "state.json").apply { writeBytes(SavingProcess.content(0)) }
        for (move in Move.entries) for (wait in listOf(20L, 90L)) {
            val child = ProcessBuilder(
                File(System.getProperty("java.home"), "bin/java").path, "-cp", System.getProperty("java.class.path"),
                SavingProcess::class.java.name, target.path, move.name,
            ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            assertEquals("the child could not start", 'r'.code, child.inputStream.read())
            Thread.sleep(wait)
            child.destroyForcibly().waitFor()
            assertTrue("$move", SavingProcess.isWhole(target.readBytes()))
            assertTrue(FileSaver.write(target, SavingProcess.content(1), durable = true, move = move))
            assertEquals(listOf("state.json"), root.list()!!.toList())
        }
    }

    @Test fun damagedFilesGetTheirSavedNames() {
        val utc = ZoneId.of("UTC")
        val now = 1_761_220_800_000 // 2025-10-23 12:00:00 UTC
        val f = File(root, "m.bin")
        fun set(style: Quarantine, text: String, dedupe: Boolean = true) = f.apply { writeText(text) }.let { DamagedFiles.quarantine(it, style, now, dedupe, utc) }?.name
        val usual = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG-u-nu-arab"))
            assertEquals(listOf("", "-1", "-2").map { "m.bin.broken-20251023120000$it" }, List(3) { set(Quarantine.MoveBroken, "$it") })
        } finally {
            Locale.setDefault(usual)
        }
        assertFalse(f.exists())
        assertEquals(listOf("m.bin.bad-$now", "m.bin.bad-$now-1"), List(2) { set(Quarantine.RenameBad, "$it") })
        assertEquals("m.bin.bad-$now", set(Quarantine.RenameBad, "later", dedupe = false))
        assertEquals("later", File(root, "m.bin.bad-$now").readText())
        link(File(root, "m.bin.corrupt-$now"), File(root, "nowhere"))
        assertEquals("m.bin.corrupt-$now-1", set(Quarantine.RenameCorrupt, "x"))
    }

    @Test fun oneCopyOfTheSameDamageIsEnough() {
        val f = File(root, "runs.json").apply { writeText("damaged") }
        fun copy(now: Long, dedupe: Boolean = true) = DamagedFiles.quarantine(f, Quarantine.CopyCorrupt, now, dedupe)!!.name
        assertEquals("runs.json.corrupt-5", copy(5))
        assertEquals("runs.json.corrupt-5-1", copy(5))
        assertTrue(copy(6).startsWith("runs.json.corrupt-5"))
        f.writeText("DAMAGED")
        assertEquals("runs.json.corrupt-7", copy(7))
        assertThrows(IOException::class.java) { copy(7, dedupe = false) }
        assertEquals("DAMAGED", f.readText())
        assertEquals(4, root.list()!!.size)
    }

    @Test fun aMissingFileCannotBeSetAside() {
        val gone = File(root, "gone")
        for (style in listOf(Quarantine.CopyCorrupt, Quarantine.MoveBroken)) assertThrows(IOException::class.java) { DamagedFiles.quarantine(gone, style, 1) }
        for (style in listOf(Quarantine.RenameCorrupt, Quarantine.RenameBad)) assertNull(DamagedFiles.quarantine(gone, style, 1))
        assertEquals(0, root.list()!!.size)
    }
}

/** Saves until it is killed. */
internal object SavingProcess {
    fun content(n: Int): ByteArray = ByteArray(300_000 + n % 2 * 100_000) { (n % 2).toByte() }
    fun isWhole(bytes: ByteArray) = bytes.contentEquals(content(0)) || bytes.contentEquals(content(1))

    @JvmStatic fun main(args: Array<String>) {
        var n = 0
        while (true) {
            check(FileSaver.write(File(args[0]), content(n), durable = n % 3 == 0, move = Move.valueOf(args[1])))
            if (n++ == 0) { print("r"); System.out.flush() }
        }
    }
}
