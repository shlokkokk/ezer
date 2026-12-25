package com.shlok.ezer.core.engine.workspace

import com.shlok.ezer.core.workspace.FdSys
import com.shlok.ezer.core.workspace.FdSysException
import com.shlok.ezer.core.workspace.OpenFd
import com.shlok.ezer.core.workspace.OpenHow
import com.shlok.ezer.core.workspace.SandboxError
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Someone changes the folder while a call runs, the disk fails, or many write at once. */
class FileGateAttackTest {
    private val base = Files.createTempDirectory("attack").toFile()

    @After fun tearDown() = base.wipe()

    private class Place(val dir: File) {
        val ws = File(dir, "ws").apply { File(this, "d/sub").mkdirs() }
        val secret = File(dir, "secret").apply { mkdirs() }

        init {
            File(ws, "d/a.txt").writeText("inside"); File(ws, "d/sub/a.txt").writeText("inside")
            File(secret, "a.txt").writeText("private"); File(secret, "sub").mkdirs(); File(secret, "sub/a.txt").writeText("private")
        }
    }

    private val calls: Map<String, (FileGate, File) -> Unit> = mapOf(
        "read" to { g, ws -> g.openRead(ws, "d/a.txt").use { assertEquals("inside", String(it.read(0, 100))) } },
        "read under" to { g, ws -> g.openRead(ws, "d/a.txt", under = "d").use { assertEquals("inside", String(it.input().readBytes())) } },
        "create" to { g, ws -> g.createNew(ws, "d/new").use { it.write("mine".toByteArray()) } },
        "create below" to { g, ws -> g.createNew(ws, "d/x/new").use { it.write("mine".toByteArray()) } },
        "cut" to { g, ws -> g.openWrite(ws, "d/a.txt", append = false).use { it.write("mine".toByteArray()) } },
        "append" to { g, ws -> g.openWrite(ws, "d/a.txt", append = true).use { it.write("mine".toByteArray()) } },
        "number" to { g, ws -> g.createNumbered(ws, "d", "a.txt").second.use { it.write("mine".toByteArray()) } },
        "create and drop" to { g, ws -> g.createNew(ws, "d/new").use { it.delete() } },
        "delete" to { g, ws -> g.delete(ws, "d/a.txt") },
        "mkdirs" to { g, ws -> g.mkdirs(ws, "d/x/y") },
        "list" to { g, ws -> g.list(ws, "d") },
        "replace" to { g, ws -> g.replace(ws, "d/a.txt", "mine".toByteArray(), 511) },
        "symlink" to { g, ws -> g.symlink(ws, "d/a.txt", "/t") },
        "deleteTree" to { g, ws -> g.deleteTree(ws, "d") },
        "deleteTree below" to { g, ws -> g.deleteTree(ws, "d/sub") },
    )

    private val swaps: Map<String, (Place) -> Unit> = mapOf(
        "folder for a link" to { p -> File(p.ws, "d").renameTo(File(p.ws, "old")); link(File(p.ws, "d"), p.secret) },
        "folder moved out, link in its place" to { p -> File(p.ws, "d").renameTo(File(p.dir, "old")); link(File(p.ws, "d"), p.secret) },
        "lower folder for a link" to { p -> File(p.ws, "d/sub").renameTo(File(p.ws, "old")); link(File(p.ws, "d/sub"), File(p.secret, "sub")) },
        "file for a link" to { p -> File(p.ws, "d/a.txt").delete(); link(File(p.ws, "d/a.txt"), File(p.secret, "a.txt")) },
        "file for a hard link" to { p -> File(p.ws, "d/a.txt").delete(); Files.createLink(File(p.ws, "d/a.txt").toPath(), File(p.secret, "a.txt").toPath()) },
        "root for a link" to { p -> p.ws.renameTo(File(p.dir, "oldws")); link(p.ws, p.secret) },
        "everything new for links" to { p ->
            File(p.ws, "d").listFiles().orEmpty().filter { it.name.startsWith(".ezer-") || it.name == "new" }.forEach { it.delete(); link(it, File(p.secret, "a.txt")) }
        },
    )

    @Test fun noSwapAtAnyMomentReachesTheOutside() {
        var tried = 0
        for ((callName, call) in calls) for ((swapName, swap) in swaps) {
            var at = 0
            while (true) {
                val place = Place(File(base, "p${tried++}"))
                val before = place.secret.snapshot()
                var step = 0
                val sys = KernelFdSys()
                sys.before = { _, _ -> if (step++ == at) swap(place) }
                val label = "$callName, $swapName, step $at"
                try { call(FileGate(sys), place.ws) } catch (_: SandboxError) {} catch (_: IOException) {}
                assertEquals(label, before.keys, place.secret.snapshot().keys)
                assertEquals(label, before, place.secret.snapshot())
                assertEquals(label, 0, sys.openHandles)
                place.dir.wipe()
                if (step <= at) break
                at++
            }
            assertTrue("$callName was never interrupted", at > 1)
        }
    }

    @Test fun aFolderMovedOutGetsNoNewFile() {
        for (step in listOf("openFile", "stat", "realPath")) {
            val place = Place(File(base, "m-$step"))
            val sys = KernelFdSys()
            var opened = false
            sys.before = { s, name ->
                if (name == "new") opened = true
                if (s == step && opened) { opened = false; File(place.ws, "d").renameTo(File(place.dir, "old")) }
            }
            assertThrows(step, SandboxError::class.java) { FileGate(sys).createNew(place.ws, "d/new").close() }
            assertFalse(step, File(place.dir, "old/new").exists())
        }
    }

    @Test fun whateverFailsTheOldContentStaysAndNothingIsLeftOver() {
        val full = "No space left on device"
        for (failing in listOf("openFile", "chmod", "rename", "write", "force", "stat")) {
            val place = Place(File(base, "f-$failing"))
            val before = place.ws.snapshot()
            val kernel = KernelFdSys()
            if (failing !in setOf("write", "force")) kernel.before = { s, _ -> if (s == failing) throw IOException(full) }
            val sys = object : FdSys by kernel {
                override fun openFile(dir: OpenFd, name: String, how: OpenHow): OpenFd {
                    val real = kernel.openFile(dir, name, how)
                    return object : OpenFd by real {
                        override fun channel(): FileChannel = FailingChannel(real.channel(), failing, full)
                    }
                }
                override fun chmod(fd: OpenFd, mode: Int) { if (failing == "chmod") throw IOException(full) }
            }
            val e = assertThrows(failing, IOException::class.java) { FileGate(sys).replace(place.ws, "d/a.txt", ByteArray(10)) }
            assertEquals(full, e.message)
            // Without knowing which file it is, the empty one cannot be removed safely.
            val left = place.ws.snapshot().filterKeys { failing != "stat" || ".ezer-new-" !in it }
            assertEquals(failing, before, left)
            assertEquals(failing, 0, kernel.openHandles)
        }
    }

    @Test fun replaceFlushesBeforeItTakesTheName() {
        val place = Place(File(base, "flush"))
        val steps = mutableListOf<String>()
        val sys = object : FdSys by JvmFdSys {
            override fun openFile(dir: OpenFd, name: String, how: OpenHow): OpenFd {
                val real = JvmFdSys.openFile(dir, name, how)
                return object : OpenFd by real {
                    override fun channel(): FileChannel = FailingChannel(real.channel(), "", "") { steps += "flush $it" }
                }
            }
            override fun chmod(fd: OpenFd, mode: Int) = Unit
            override fun rename(dir: OpenFd, from: String, to: String) { steps += "rename"; JvmFdSys.rename(dir, from, to) }
        }
        FileGate(sys).replace(place.ws, "d/a.txt", "hello".toByteArray())
        assertEquals(listOf("flush 5", "rename"), steps)
    }

    @Test fun deleteTreeOpensAFolderWithoutRightsOnlyAfterItWasRefused() {
        val place = Place(File(base, "rights"))
        val steps = mutableListOf<String>()
        val kernel = KernelFdSys { s, n -> if (s == "chmodAt") steps += "$s $n" }
        val sys = object : FdSys by kernel {
            override fun openDir(dir: OpenFd, name: String, create: Boolean): OpenFd {
                if (name == "sub" && steps.isEmpty()) throw IOException("Permission denied")
                return kernel.openDir(dir, name, create)
            }
        }
        FileGate(sys).deleteTree(place.ws, "d")
        assertEquals(listOf("chmodAt sub"), steps)
        assertFalse(File(place.ws, "d").exists())
    }

    @Test fun deleteTreeAsksForTheTopEntryOnceAndSharesItsErrors() {
        val place = Place(File(base, "top"))
        val asked = mutableListOf<String>()
        var gone = true
        val sys = object : FdSys by JvmFdSys {
            override fun lstat(dir: OpenFd, name: String) = if (name == "d") { asked += name; if (gone) null else JvmFdSys.lstat(dir, name) } else JvmFdSys.lstat(dir, name)
            override fun remove(dir: OpenFd, name: String) { if (name == "a.txt") throw IOException("unlink refused"); JvmFdSys.remove(dir, name) }
        }
        FileGate(sys).deleteTree(place.ws, "d")
        assertEquals(listOf("d"), asked)
        gone = false
        assertEquals("unlink refused", assertThrows(IOException::class.java) { FileGate(sys).deleteTree(place.ws, "d") }.message)
        assertEquals(listOf("d", "d"), asked)
        assertThrows(IOException::class.java) { FileGate(sys).openRead(place.ws, "d/a.txt").use { it.delete() } }
    }

    @Test fun handlesOnTheWayAreClosedWhenAFolderCannotBeOpened() {
        val place = Place(File(base, "leak"))
        for (error in listOf(IOException("Permission denied"), FdSysException(FdSysException.Kind.LINK))) {
            val sys = KernelFdSys { s, n -> if (s == "openDir" && n == "sub") throw error }
            assertThrows(Exception::class.java) { FileGate(sys).openRead(place.ws, "d/sub/a.txt") }
            assertEquals(0, sys.openHandles)
        }
    }

    @Test fun manyWritersNeverMix() {
        val ws = File(base, "many").apply { mkdirs() }
        val gate = FileGate(JvmFdSys)
        val names = inParallel(8) { t ->
            List(25) { i -> gate.createNumbered(ws, "n", "a.txt").let { (name, f) -> f.use { it.write("$t-$i".toByteArray()) }; name } }
        }.flatten()
        assertEquals(200, names.toSet().size)
        assertEquals(200, names.map { File(ws, "n/$it").readText() }.toSet().size)
        val contents = List(8) { t -> ByteArray(10_000 * (t + 1)) { t.toByte() } }
        inParallel(8) { t ->
            repeat(30) {
                gate.replace(ws, "one", contents[t])
                val seen = File(ws, "one").readBytes()
                assertTrue(contents.any { it.contentEquals(seen) })
            }
        }
        assertEquals(setOf("n", "one"), ws.list()!!.toSet())
    }

    private fun <T> inParallel(threads: Int, block: (Int) -> T): List<T> {
        val pool = Executors.newFixedThreadPool(threads)
        try {
            return (0 until threads).map { i -> pool.submit(Callable { block(i) }) }.map { it.get(60, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }
}
