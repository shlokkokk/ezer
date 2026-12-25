package com.shlok.ezer.core.engine.workspace

import com.shlok.ezer.core.workspace.FdSys
import com.shlok.ezer.core.workspace.SandboxError
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.channels.NonReadableChannelException
import java.nio.channels.NonWritableChannelException
import java.nio.file.Files

/** What the gate promises, whatever file access is below it. */
abstract class FileGateCases {
    protected abstract val sys: FdSys
    protected val tmp: File = Files.createTempDirectory("gate").toFile()
    protected val ws = File(tmp, "ws").apply { mkdirs() }
    protected val secret = File(tmp, "secret").apply { mkdirs(); File(this, "key.txt").writeText("private") }
    protected val gate by lazy { FileGate(sys) }

    @After fun tearDown() = tmp.wipe()

    protected fun code(block: () -> Unit): String = assertThrows(SandboxError::class.java) { block() }.also { assertTrue(it.recoverable) }.code
    protected fun file(path: String, text: String = "x") = File(ws, path).apply { parentFile.mkdirs(); writeText(text) }

    /** Every call, on one path. */
    protected fun calls(rel: String): Map<String, () -> Unit> = mapOf(
        "openRead" to { gate.openRead(ws, rel).close() },
        "createNew" to { gate.createNew(ws, rel).close() },
        "cut" to { gate.openWrite(ws, rel, append = false).close() },
        "append" to { gate.openWrite(ws, rel, append = true).close() },
        "createNumbered" to { gate.createNumbered(ws, rel, "n.txt").second.close() },
        "delete" to { gate.delete(ws, rel) },
        "mkdirs" to { gate.mkdirs(ws, rel) },
        "list" to { gate.list(ws, rel) },
        "replace" to { gate.replace(ws, rel, byteArrayOf(1)) },
        "symlink" to { gate.symlink(ws, rel, "/t") },
        "deleteTree" to { gate.deleteTree(ws, rel) },
    )

    @Test fun readsAtAPlaceAndAsAStream() {
        file("d/a.txt", "hello")
        gate.openRead(ws, "/d//./a.txt/").use { g ->
            assertEquals("a.txt", g.name)
            assertEquals(5, g.size)
            assertEquals(listOf("hello", "llo", "", "", ""), listOf(g.read(0, 100), g.read(2, 3), g.read(5, 1), g.read(99, 4), g.read(1, 0)).map(::String))
            assertEquals("hello", String(g.read(0, Int.MAX_VALUE)))
            assertThrows(IllegalArgumentException::class.java) { g.read(-1, 1) }
            assertThrows(IllegalArgumentException::class.java) { g.read(0, -1) }
            assertEquals('h'.code, g.input().use { it.read() })
            assertEquals("ello", String(g.input().readBytes()))
            assertThrows(NonWritableChannelException::class.java) { g.write(byteArrayOf(1)) }
        }
        file("empty", "")
        gate.openRead(ws, "empty").use { assertEquals(0, it.read(0, 10).size); assertEquals(-1, it.input().read()) }
    }

    @Test fun cutsOrAppendsAndKnowsItsSize() {
        file("n.txt", "12345")
        gate.openWrite(ws, "n.txt", append = false).use {
            assertEquals(0, it.size)
            it.output().use { out -> out.write("abc".toByteArray(), 1, 2); out.write('d'.code) }
            it.write("e".toByteArray())
            assertEquals(4, it.currentSize())
            assertThrows(NonReadableChannelException::class.java) { it.read(0, 1) }
        }
        repeat(2) { gate.openWrite(ws, "n.txt", append = true).use { it.write("+".toByteArray()) } }
        assertEquals("bcde++", File(ws, "n.txt").readText())
    }

    @Test fun dotDotAndNulAreRefusedByEveryCall() {
        for (rel in listOf("../secret/key.txt", "a/../b", "..", "a\u0000")) for ((name, call) in calls(rel)) assertEquals("$name $rel", "path_outside_workspace", code(call))
        assertEquals(emptyList<String>(), ws.list()!!.toList())
    }

    @Test fun theRootItselfIsNoTarget() {
        for (rel in listOf("", "/", ".")) {
            val all = calls(rel)
            for (name in listOf("openRead", "createNew", "cut", "append", "delete")) assertEquals(name, "not_a_file", code(all.getValue(name)))
            for (name in listOf("replace", "symlink", "deleteTree", "createNumbered")) assertEquals(name, "path_outside_workspace", code(all.getValue(name)))
        }
        assertTrue(ws.isDirectory)
    }

    @Test fun linksAreRefusedEvenHarmlessOnes() {
        link(File(ws, "dir"), secret)
        File(ws, "real").mkdirs(); link(File(ws, "inner"), File(ws, "real"))
        val before = secret.snapshot()
        for (rel in listOf("dir/key.txt", "dir/new/x", "inner/x")) for ((name, call) in calls(rel)) assertEquals("$name $rel", "not_a_file", code(call))
        assertEquals(before, secret.snapshot())
        assertEquals(emptyList<String>(), File(ws, "real").list()!!.toList())
        for (name in listOf("createNumbered", "mkdirs", "list")) assertEquals(name, "not_a_file", code(calls("dir").getValue(name)))
        link(File(tmp, "alias"), ws)
        assertEquals("not_a_file", code { gate.openRead(File(tmp, "alias"), "x").close() })
    }

    @Test fun aLinkOrFolderOrPipeInPlaceOfTheFile() {
        link(File(ws, "f"), File(secret, "key.txt"))
        link(File(ws, "dead"), File(secret, "none"))
        File(ws, "sub").mkdirs()
        pipe(File(ws, "pipe"))
        val begin = System.nanoTime()
        for (rel in listOf("f", "dead", "sub", "pipe")) {
            for (name in listOf("openRead", "cut", "append", "delete")) assertEquals("$name $rel", "not_a_file", code(calls(rel).getValue(name)))
            assertEquals(rel, "file_exists", code(calls(rel).getValue("createNew")))
        }
        assertTrue("blocked on a pipe", System.nanoTime() - begin < 3_000_000_000)
        assertEquals(listOf("key.txt"), secret.list()!!.toList())
        assertEquals("private", File(secret, "key.txt").readText())
    }

    @Test fun hardLinkedFilesAreRefusedBeforeTheyAreCut() {
        Files.createLink(File(ws, "h").toPath(), File(secret, "key.txt").toPath())
        for (name in listOf("openRead", "cut", "append", "delete")) assertEquals(name, "linked_file", code(calls("h").getValue(name)))
        assertEquals("private", File(secret, "key.txt").readText())
        assertTrue(File(ws, "h").exists())
    }

    @Test fun missingThingsAndFilesOnTheWay() {
        assertEquals("file_not_found", code { gate.openRead(ws, "none").close() })
        assertEquals("file_not_found", code { gate.delete(ws, "none/x") })
        file("plain")
        assertEquals("file_not_found", code { gate.openRead(ws, "plain/x").close() })
        assertEquals("file_not_found", code { gate.mkdirs(ws, "plain") })
        assertEquals("file_not_found", code { gate.openRead(File(ws, "plain"), "x").close() })
        assertEquals(emptyList<String>(), gate.list(ws, "none"))
        assertEquals(emptyList<String>(), gate.list(ws, "plain"))
        gate.deleteTree(ws, "none"); gate.deleteTree(ws, "none/x"); gate.deleteTree(ws, "plain/x"); gate.deleteTree(File(tmp, "nowhere"), "x")
        assertFalse(File(tmp, "nowhere").exists() || File(ws, "none").exists())
    }

    @Test fun onlyCreatingCallsMakeTheRoot() {
        val makers = listOf<(File) -> Unit>(
            { gate.createNew(it, "a/b").close() }, { gate.createNumbered(it, "a", "b").second.close() }, { gate.openWrite(it, "a/b", append = true).close() },
            { gate.replace(it, "a/b", byteArrayOf()) }, { gate.symlink(it, "a/b", "/t") }, { gate.mkdirs(it, "a/b") },
        )
        for ((i, make) in makers.withIndex()) {
            val fresh = File(tmp, "fresh$i/ws").also(make)
            assertEquals(listOf("b"), File(fresh, "a").list()!!.toList())
        }
        val missing = File(tmp, "missing")
        assertEquals("file_not_found", code { gate.openRead(missing, "a").close() })
        assertEquals("file_not_found", code { gate.delete(missing, "a") })
        gate.list(missing, "")
        assertFalse(missing.exists())
    }

    @Test fun aRootBelowALinkWorks() {
        val alias = File(tmp, "alias").also { link(it, tmp) }
        file("a.txt", "1")
        gate.openRead(File(alias, "ws"), "a.txt").use { assertEquals(1, it.size) }
        gate.replace(File(alias, "ws"), "b.txt", byteArrayOf(1))
        assertTrue(File(ws, "b.txt").isFile)
    }

    @Test fun underMeansExactlyThatFolder() {
        file("inbox/a"); file("inbox/deep/a"); file("a")
        gate.openRead(ws, "inbox/a", under = "inbox").close()
        for (rel in listOf("inbox/deep/a", "a")) assertEquals(rel, "path_outside_workspace", code { gate.openRead(ws, rel, under = "inbox").close() })
        assertEquals("path_outside_workspace", code { gate.createNew(ws, "inbox/deep/b", under = "inbox").close() })
        assertEquals("path_outside_workspace", code { gate.delete(ws, "inbox/deep/a", under = "inbox") })
        assertEquals("path_outside_workspace", code { gate.openRead(ws, "a", under = "").close() })
        assertTrue(File(ws, "inbox/deep/a").exists() && !File(ws, "inbox/deep/b").exists())
    }

    @Test fun numbersCountUpToTheLastAllowedOne() {
        file("d/a.pdf", "1"); File(ws, "d/a (2).pdf").mkdirs(); link(File(ws, "d/a (3).pdf"), File(secret, "none")); file("d/a (5).pdf")
        assertEquals("a (4).pdf", gate.createNumbered(ws, "d", "a.pdf").let { (n, f) -> f.close(); n })
        assertEquals("a (6).pdf", gate.createNumbered(ws, "d", "a.pdf", max = 6).let { (n, f) -> f.close(); n })
        val e = assertThrows(SandboxError::class.java) { gate.createNumbered(ws, "d", "a.pdf", max = 6) }
        assertEquals("file_exists" to "Too many files with this name.", e.code to e.message)
        for (bad in listOf("", ".", "..", "x/y", "/x", "x/", "a\u0000")) assertEquals(bad, "path_outside_workspace", code { gate.createNumbered(ws, "d", bad).second.close() })
        assertEquals("1", File(ws, "d/a.pdf").readText())
        assertFalse(File(secret, "none").exists())
        val names = mapOf("a.pdf" to "a (2).pdf", "a.tar.gz" to "a.tar (2).gz", ".bashrc" to ".bashrc (2)", "README" to "README (2)", "a." to "a (2).")
        for ((name, second) in names) assertEquals(second, FileGate.numbered(name, 2))
        assertEquals("a.pdf", FileGate.numbered("a.pdf", 1))
    }

    @Test fun deletingByHandleSparesWhateverTookTheName() {
        for (other in listOf<(File) -> Unit>({ it.writeText("someone else") }, { it.mkdir() }, { link(it, File(secret, "key.txt")) })) {
            val at = File(ws, "p.part")
            gate.createNew(ws, "p.part").use { g -> File(ws, "p.part").renameTo(File(ws, "moved")); other(at); g.delete() }
            assertTrue(Files.exists(at.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
            at.delete()
        }
        gate.createNew(ws, "gone").use { it.delete(); it.delete(); it.close() }
        assertFalse(File(ws, "gone").exists())
        assertEquals("private", File(secret, "key.txt").readText())
    }

    @Test fun replaceSwapsLinksAndFilesButNoFolder() {
        link(File(ws, "l"), File(secret, "key.txt"))
        Files.createLink(File(ws, "h").toPath(), File(secret, "key.txt").toPath())
        file("a", "a much longer old content")
        val reader = gate.openRead(ws, "a")
        for (rel in listOf("l", "h", "a", "new")) {
            gate.replace(ws, rel, "new".toByteArray(), mode = 493)
            assertEquals("rwxr-xr-x", File(ws, rel).snapshot().getValue("").take(9))
            assertEquals("new", File(ws, rel).readText())
        }
        assertEquals("a much longer old content", reader.use { String(it.read(0, 100)) })
        assertEquals("private", File(secret, "key.txt").readText())
        File(ws, "empty").mkdirs(); file("full/x")
        for (rel in listOf("empty", "full")) {
            assertEquals("not_a_file", code { gate.replace(ws, rel, byteArrayOf()) })
            assertEquals("not_a_file", code { gate.symlink(ws, rel, "/t") })
        }
        assertEquals(setOf("l", "h", "a", "new", "empty", "full"), ws.list()!!.toSet())
    }

    @Test fun symlinkIsPutInOneStepAndOnlyWhenItDiffers() {
        gate.symlink(ws, "dev/fd", "/proc/self/fd")
        val first = Files.readAttributes(File(ws, "dev/fd").toPath(), "unix:ino", java.nio.file.LinkOption.NOFOLLOW_LINKS)
        gate.symlink(ws, "dev/fd", "/proc/self/fd")
        assertEquals(first, Files.readAttributes(File(ws, "dev/fd").toPath(), "unix:ino", java.nio.file.LinkOption.NOFOLLOW_LINKS))
        gate.symlink(ws, "dev/fd", "../x")
        assertEquals("../x", Files.readSymbolicLink(File(ws, "dev/fd").toPath()).toString())
        assertEquals(listOf("fd"), File(ws, "dev").list()!!.toList())
    }

    @Test fun deleteTreeTakesLinksAsLinks() {
        file("t/a/b/f"); link(File(ws, "t/a/out"), secret); link(File(ws, "t/key"), File(secret, "key.txt")); link(File(ws, "t/loop"), File(ws, "t"))
        Files.createLink(File(ws, "t/hard").toPath(), File(secret, "key.txt").toPath())
        pipe(File(ws, "t/pipe"))
        file("t/ro/f"); File(ws, "t/ro").setWritable(false); File(ws, "t/none").mkdirs(); Files.setPosixFilePermissions(File(ws, "t/none").toPath(), emptySet())
        val before = secret.snapshot()
        gate.deleteTree(ws, "t")
        link(File(ws, "top"), secret)
        gate.deleteTree(ws, "top")
        assertEquals(emptyList<String>(), ws.list()!!.toList())
        assertEquals(before, secret.snapshot())
    }

    @Test fun deleteTreeStopsAtTheDepthLimit() {
        fun nested(n: Int) = List(n) { "d" }.joinToString("/")
        File(ws, nested(257)).mkdirs()
        gate.deleteTree(ws, "d")
        assertFalse(File(ws, "d").exists())
        File(ws, nested(258)).mkdirs()
        val e = assertThrows(IOException::class.java) { gate.deleteTree(ws, "d") }
        assertEquals("directory tree too deep to delete", e.message)
    }

    @Test fun listsEveryNameAndBytesStayAsTheyAre() {
        gate.mkdirs(ws, "many"); gate.mkdirs(ws, "many")
        repeat(300) { File(ws, "many/$it").createNewFile() }
        File(ws, "many/.hidden").createNewFile()
        assertEquals((0 until 300).map { "$it" }.toSet() + ".hidden", gate.list(ws, "many").toSet())
        val bytes = ByteArray(300_000) { (it * 31).toByte() }
        gate.createNew(ws, "big").use { f -> f.output().use { bytes.inputStream().copyTo(it) } }
        gate.openRead(ws, "big").use { assertArrayEquals(bytes, it.input().readBytes()) }
    }

    @Test fun namesTooLongAreAPlainError() {
        val fits = "\u00E9".repeat(127)
        gate.createNew(ws, fits).close()
        for ((name, call) in calls("x".repeat(256)).filterKeys { it in setOf("openRead", "createNew", "cut", "replace") }) {
            val e = assertThrows(name, IOException::class.java) { call() }
            assertFalse(name, e.toString().contains("SandboxError"))
        }
        assertEquals(listOf(fits), ws.list()!!.toList())
    }
}

class JvmFileGateTest : FileGateCases() {
    override val sys: FdSys = JvmFdSys
}

class KernelFileGateTest : FileGateCases() {
    private val kernel = KernelFdSys()
    override val sys: FdSys = kernel

    @After fun everyHandleIsClosed() = assertEquals(0, kernel.openHandles)
}
