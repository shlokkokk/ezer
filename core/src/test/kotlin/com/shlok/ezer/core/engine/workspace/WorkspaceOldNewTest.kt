package com.shlok.ezer.core.engine.workspace

import com.shlok.ezer.core.workspace.AtomicFiles
import com.shlok.ezer.core.workspace.DirQuota
import com.shlok.ezer.core.workspace.FdSys
import com.shlok.ezer.core.workspace.GatedFile
import com.shlok.ezer.core.workspace.NioFdSys
import com.shlok.ezer.core.workspace.SandboxPaths
import com.shlok.ezer.core.workspace.SandboxTree
import com.shlok.ezer.core.workspace.WorkspaceFileGate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.random.Random

/** The same calls through the old and the new part. Whatever differs is named here and in the list of intended differences. */
class WorkspaceOldNewTest {
    private val base = Files.createTempDirectory("oldnew").toFile()

    @After fun tearDown() = base.wipe()

    @Test fun constantsAreTheSame() {
        assertEquals(
            listOf(SandboxPaths.WORKSPACE, SandboxPaths.SKILLS, SandboxPaths.MCP_CACHE, SandboxPaths.HOME),
            listOf(WorkspacePaths.WORKSPACE, WorkspacePaths.SKILLS, WorkspacePaths.MCP_CACHE, WorkspacePaths.HOME),
        )
        assertEquals(
            listOf(WorkspaceFileGate.FILE_NOT_FOUND, WorkspaceFileGate.FILE_EXISTS, WorkspaceFileGate.NOT_A_FILE, WorkspaceFileGate.LINKED_FILE, WorkspaceFileGate.OUTSIDE),
            listOf(FileGate.FILE_NOT_FOUND, FileGate.FILE_EXISTS, FileGate.NOT_A_FILE, FileGate.LINKED_FILE, FileGate.OUTSIDE),
        )
        assertEquals(AtomicFiles.Move.entries.map { it.name }, FileSaver.Move.entries.map { it.name })
        assertEquals(AtomicFiles.Fallback.entries.map { it.name }, FileSaver.Fallback.entries.map { it.name })
        assertEquals(AtomicFiles.Quarantine.entries.map { it.name }, DamagedFiles.Quarantine.entries.map { it.name })
        for (f in listOf(File("/a/b.json"), File("b.json"), File("d/.x"))) assertEquals(AtomicFiles.tempFor(f), FileSaver.tempFor(f))
    }

    private val parts = listOf("..", ".", "", "workspace", "workspacex", "opt", "ezer", "skills", "a", "A", "b c", "a.tar.gz", ".bashrc", "\\", "a\\b", "%2e", "~", "\u202E", "\n", "...", "a.")

    private fun Random.path(max: Int = 8) = (if (nextInt(3) == 0) "/" else "") + List(nextInt(max)) { parts.random(this) }.joinToString("/")

    @Test fun pathsAndNamesAreJudgedTheSame() {
        for (cp in 0..Character.MAX_CODE_POINT) if (SandboxPaths.hiddenChar(cp) != WorkspacePaths.hiddenChar(cp)) throw AssertionError("U+" + cp.toString(16))
        val random = Random(1)
        val cwds = listOf("/workspace", "/workspace/a/", "/opt/ezer/skills/x", "/", "", "x", "workspace", "..", "/workspace/../root")
        repeat(20_000) {
            val path = random.path() + if (random.nextInt(40) == 0) "\u0000" else ""
            val cwd = cwds.random(random)
            val old = SandboxPaths.normalize(path, cwd)
            assertEquals("$path in $cwd", old, WorkspacePaths.normalize(path, cwd))
            if (old != null) assertEquals(old, SandboxPaths.isWritable(old), WorkspacePaths.isWritable(old))
            val name = List(random.nextInt(4)) { (parts + listOf("/", " ", "\uD83D", "\u200D", "x.pdf")).random(random) }.joinToString("")
            assertEquals(name, SandboxPaths.plainName(name), WorkspacePaths.plainName(name))
            assertEquals(path, outcome { WorkspaceFileGate.segments(path) }, outcome { FileGate.segments(path) })
            for (n in listOf(-1, 0, 1, 2, 1000)) assertEquals(name, WorkspaceFileGate.numbered(name, n), FileGate.numbered(name, n))
        }
    }

    @Test fun hostFilesAreFoundTheSame() {
        val place = Place(File(base, "host"))
        val names = place.names + listOf("..", ".", "", "new", "x".repeat(300))
        val random = Random(2)
        val roots = listOf(place.ws, File(place.dir, "alias/ws"), File(place.dir, "none"), File(place.ws, "plain"), File(place.ws, "in"))
        repeat(3_000) {
            val rel = List(random.nextInt(5)) { names.random(random) }.joinToString("/")
            val root = roots.random(random)
            assertEquals("$root $rel", outcome { SandboxPaths.resolveHost(root, rel) }, outcome { WorkspacePaths.resolveHost(root, rel) })
        }
        // The old part threw on this one.
        assertEquals(null, WorkspacePaths.resolveHost(place.ws, "a\u0000"))
    }

    /** A workspace with one of everything. */
    private class Place(val dir: File) {
        val ws = File(dir, "ws").apply { mkdirs() }
        val names: List<String>

        init {
            val secret = File(dir, "secret").apply { File(this, "sub").mkdirs(); File(this, "key").writeText("private"); File(this, "sub/key").writeText("private") }
            File(ws, "plain").writeText("12345"); File(ws, "empty").mkdirs()
            File(ws, "full/sub").mkdirs(); File(ws, "full/plain").writeText("abc"); File(ws, "full/sub/plain").writeText("de")
            link(File(ws, "out"), secret); link(File(ws, "in"), File(ws, "full")); link(File(ws, "key"), File(secret, "key"))
            link(File(ws, "dead"), File(secret, "none")); link(File(ws, "loop"), File(ws, "loop")); link(File(ws, "full/up"), ws)
            Files.createLink(File(ws, "hard").toPath(), File(secret, "key").toPath())
            pipe(File(ws, "pipe"))
            Files.setPosixFilePermissions(File(ws, "plain").toPath(), PosixFilePermissions.fromString("rw-------"))
            link(File(dir, "alias"), dir)
            names = ws.list()!!.toList() + listOf("sub", "up")
        }
    }

    /** One of the two gates, seen the same way. */
    private interface Gate {
        fun open(kind: String, root: File, rel: String, under: String?): String
        fun number(root: File, dir: String, name: String, max: Int): String
        fun delete(root: File, rel: String, under: String?)
        fun mkdirs(root: File, rel: String)
        fun list(root: File, rel: String): List<String>
        fun replace(root: File, rel: String, bytes: ByteArray, mode: Int)
        fun symlink(root: File, rel: String, target: String)
        fun deleteTree(root: File, rel: String)
    }

    private class Old(sys: FdSys) : Gate {
        private val g = WorkspaceFileGate(sys)
        private fun use(f: GatedFile, kind: String) = f.use {
            val seen = if (kind == "read") "${it.size} ${String(it.read(1, 3))} ${String(it.input().readBytes())} ${it.read(99, 5).size}" else { it.write("xyz".toByteArray()); it.output().write(33); "" }
            "${it.name} ${it.currentSize()} $seen".also { _ -> if (kind == "drop") it.delete() }
        }
        override fun open(kind: String, root: File, rel: String, under: String?) = use(
            when (kind) {
                "read" -> g.openRead(root, rel, under)
                "cut", "append" -> g.openWrite(root, rel, kind == "append")
                else -> g.createNew(root, rel, under)
            }, kind,
        )
        override fun number(root: File, dir: String, name: String, max: Int) = g.createNumbered(root, dir, name, max).let { (n, f) -> n + use(f, "") }
        override fun delete(root: File, rel: String, under: String?) = g.delete(root, rel, under)
        override fun mkdirs(root: File, rel: String) = g.mkdirs(root, rel)
        override fun list(root: File, rel: String) = g.list(root, rel).sorted()
        override fun replace(root: File, rel: String, bytes: ByteArray, mode: Int) = g.replace(root, rel, bytes, mode)
        override fun symlink(root: File, rel: String, target: String) = g.symlink(root, rel, target)
        override fun deleteTree(root: File, rel: String) = g.deleteTree(root, rel)
    }

    private class New(sys: FdSys) : Gate {
        private val g = FileGate(sys)
        private fun use(f: CheckedFile, kind: String) = f.use {
            val seen = if (kind == "read") "${it.size} ${String(it.read(1, 3))} ${String(it.input().readBytes())} ${it.read(99, 5).size}" else { it.write("xyz".toByteArray()); it.output().write(33); "" }
            "${it.name} ${it.currentSize()} $seen".also { _ -> if (kind == "drop") it.delete() }
        }
        override fun open(kind: String, root: File, rel: String, under: String?) = use(
            when (kind) {
                "read" -> g.openRead(root, rel, under)
                "cut", "append" -> g.openWrite(root, rel, kind == "append")
                else -> g.createNew(root, rel, under)
            }, kind,
        )
        override fun number(root: File, dir: String, name: String, max: Int) = g.createNumbered(root, dir, name, max).let { (n, f) -> n + use(f, "") }
        override fun delete(root: File, rel: String, under: String?) = g.delete(root, rel, under)
        override fun mkdirs(root: File, rel: String) = g.mkdirs(root, rel)
        override fun list(root: File, rel: String) = g.list(root, rel).sorted()
        override fun replace(root: File, rel: String, bytes: ByteArray, mode: Int) = g.replace(root, rel, bytes, mode)
        override fun symlink(root: File, rel: String, target: String) = g.symlink(root, rel, target)
        override fun deleteTree(root: File, rel: String) = g.deleteTree(root, rel)
    }

    private fun Gate.run(call: Int, root: File, rel: String, random: Random): String {
        val under = listOf(null, null, "full", "full/sub", "out", "").random(random)
        val names = listOf("plain", "new.txt", "a/b", "..", "")
        // Intended: neither folder nor name is refused as a path, before it was "not a file".
        val name = (if (rel.all { it == '/' || it == '.' }) names - "" else names).random(random)
        val max = random.nextInt(1, 5) // With 0 the old part looked at nothing at all, the new one still refuses a bad path.
        val mode = listOf(420, 493, 384).random(random)
        return outcome {
            when (call) {
                0 -> open("read", root, rel, under)
                1 -> open("new", root, rel, under)
                2 -> open("drop", root, rel, under)
                3 -> open("cut", root, rel, null)
                4 -> open("append", root, rel, null)
                5 -> number(root, rel, name, max)
                6 -> delete(root, rel, under)
                7 -> mkdirs(root, rel)
                8 -> list(root, rel)
                9 -> replace(root, rel, "new".toByteArray(), mode)
                10 -> symlink(root, rel, "/proc/self/fd")
                else -> deleteTree(root, rel)
            }
        }
    }

    private fun gatesAgree(rounds: Int, seed: Int, oldSys: () -> FdSys, newSys: () -> FdSys) {
        val random = Random(seed)
        repeat(rounds) { round ->
            // The same folder name for both, because messages and links hold it.
            val dir = File(base, "g")
            val names = Place(dir).names + listOf("new", "..", ".", "", "x".repeat(300))
            val root = listOf("ws", "ws", "ws", "ws", "alias/ws", "none", "ws/plain", "ws/in").random(random)
            val steps = List(3) { Triple(random.nextInt(12), List(random.nextInt(1, 4)) { names.random(random) }.joinToString("/"), random.nextInt()) }
            fun play(gate: Gate): List<Any> = steps.map { (call, rel, seedOfStep) ->
                val folder = File(dir, "$root/$rel").let { it.isDirectory && !Files.isSymbolicLink(it.toPath()) }
                val said = gate.run(call, File(dir, root), rel, Random(seedOfStep))
                // Intended: a folder in place of the file has its own code now, before it was a plain error.
                if (call in 9..10 && folder && said.startsWith("not_a_file|Not a")) "io" else said
            } + dir.snapshot()
            val old = play(Old(oldSys()))
            dir.wipe()
            Place(dir)
            val new = play(New(newSys()))
            for (i in old.indices) assertEquals("round $round: $root $steps, result ${i + 1}", old[i], new[i])
            dir.wipe()
        }
    }

    @Test fun gatesAgreeOnTheSameFileAccess() = gatesAgree(1_200, 3, { NioFdSys }, { NioFdSys })
    @Test fun gatesAgreeEachOnItsOwnFileAccess() = gatesAgree(600, 4, { NioFdSys }, { JvmFdSys })
    @Test fun gatesAgreeOnKernelHandles() = gatesAgree(600, 5, { KernelFdSys() }, { KernelFdSys() })

    private class Saves(
        val write: (File, String, Boolean, Int, Int, File?) -> Boolean,
        val quarantine: (File, Int, Long, Boolean) -> File?,
    )

    private val oldSaves = Saves(
        { f, t, d, m, b, temp -> AtomicFiles.write(f, t, d, AtomicFiles.Move.entries[m], AtomicFiles.Fallback.entries[b], temp ?: AtomicFiles.tempFor(f)) },
        { f, s, now, dedupe -> AtomicFiles.quarantine(f, AtomicFiles.Quarantine.entries[s], now, dedupe) },
    )
    private val newSaves = Saves(
        { f, t, d, m, b, temp -> FileSaver.write(f, t, d, FileSaver.Move.entries[m], FileSaver.Fallback.entries[b], temp ?: FileSaver.tempFor(f)) },
        { f, s, now, dedupe -> DamagedFiles.quarantine(f, DamagedFiles.Quarantine.entries[s], now, dedupe) },
    )

    @Test fun savesEndTheSame() {
        val settings = mapOf<String, (File) -> Unit>(
            "new" to {}, "old" to { File(it, "f").writeText("old") }, "folder" to { File(it, "f").mkdir() }, "full folder" to { File(it, "f/x").mkdirs() },
            "link" to { File(it, "real").writeText("keep"); link(File(it, "f"), File(it, "real")) }, "dead link" to { link(File(it, "f"), File(it, "none")) },
            "temp left" to { File(it, "f.tmp").writeText("left over and longer") }, "temp folder" to { File(it, "f").writeText("old"); File(it, "f.tmp").mkdir() },
            "no parent" to { it.delete() },
        )
        for ((name, prepare) in settings) for (move in 0..2) for (fallback in 0..2) for (durable in listOf(true, false)) for (own in listOf(false, true)) {
            fun play(saves: Saves): Pair<String, Map<String, String>> {
                val dir = File(base, "s").apply { mkdirs() }.also(prepare)
                val said = outcome { saves.write(File(dir, "f"), "caf\u00E9 \uD83D", durable, move, fallback, if (own) File(dir, "own") else null) }
                return (said to dir.snapshot()).also { dir.wipe() }
            }
            val label = "$name move $move fallback $fallback durable $durable own $own"
            val new = play(newSaves)
            // Intended: a fallback works with the atomic move too, before it was ignored.
            if (name == "folder" && move == 1 && fallback == 2) assertEquals(label, "ok true" to listOf("", "/f"), new.first to new.second.keys.toList())
            else assertEquals(label, play(oldSaves), new)
        }
    }

    @Test fun damagedFilesAreKeptTheSame() {
        for (style in 0..3) for (dedupe in listOf(true, false)) for (now in listOf(5L, 1_761_220_800_000)) {
            fun play(saves: Saves): List<Any> {
                val dir = File(base, "q").apply { mkdirs() }
                val said = List(4) { n ->
                    if (n < 3) File(dir, "f.json").writeText("damage $n")
                    else File(dir, "f.json").delete()
                    outcome { saves.quarantine(File(dir, "f.json"), style, now, dedupe)?.name }
                }
                return (said + dir.snapshot()).also { dir.wipe() }
            }
            assertEquals("$style $dedupe $now", play(oldSaves), play(newSaves))
        }
    }

    @Test fun quotaCountsTheSameWithoutLinks() {
        val random = Random(6)
        repeat(100) {
            val shape = List(5) { List(random.nextInt(4)) { "d${random.nextInt(2)}/f${random.nextInt(9)}" to random.nextInt(50) } }
            val need = random.nextLong(-5, 200)
            fun play(size: (File) -> Long, evict: (List<File>, Map<File, Long>, Long) -> Long): List<Any> {
                val dir = File(base, "e").apply { mkdirs() }
                val runs = shape.mapIndexed { i, files -> File(dir, "r$i").apply { mkdirs(); for ((name, n) in files) File(this, name).apply { parentFile.mkdirs() }.writeText("x".repeat(n)) } }
                val sizes = runs.associateWith(size).minus(runs.last())
                return listOf(sizes, evict(runs, sizes, need), dir.snapshot()).also { dir.wipe() }
            }
            assertEquals(play(DirQuota::sizeOf, DirQuota::evict), play(FolderQuota::sizeOf, FolderQuota::evict))
        }
    }

    private interface Lock { suspend fun shared(block: suspend () -> Unit); suspend fun exclusive(block: suspend () -> Unit) }

    /** When everybody came in and went out, in the time of the test. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun schedule(seed: Int, make: () -> Lock): List<String> {
        val log = java.util.TreeMap<Int, String>()
        runTest {
            val lock = make()
            val random = Random(seed)
            repeat(12) { who ->
                val start = random.nextInt(40) * 100L + who
                val stay = random.nextInt(1, 20) * 100L
                val alone = random.nextInt(3) == 0
                val nested = random.nextBoolean()
                val job = launch {
                    delay(start)
                    val work: suspend () -> Unit = {
                        val entered = currentTime
                        if (nested) lock.shared { delay(stay) } else delay(stay)
                        log[who] = "$entered-$currentTime"
                    }
                    if (alone) lock.exclusive(work) else lock.shared(work)
                }
                if (random.nextInt(5) == 0) launch { delay(start + random.nextInt(10) * 100 + 50); job.cancel() }
            }
        }
        return log.map { "${it.key}: ${it.value}" }
    }

    private class OldLock : Lock {
        private val tree = SandboxTree()
        override suspend fun shared(block: suspend () -> Unit) = tree.shared(block)
        override suspend fun exclusive(block: suspend () -> Unit) = tree.exclusive(block)
    }

    private class NewLock : Lock {
        private val tree = TreeLock()
        override suspend fun shared(block: suspend () -> Unit) = tree.shared(block)
        override suspend fun exclusive(block: suspend () -> Unit) = tree.exclusive(block)
    }

    @Test fun locksLetEverybodyInAtTheSameTime() {
        val seen = (0 until 300).map { seed -> schedule(seed, ::NewLock).also { assertEquals("seed $seed", schedule(seed, ::OldLock), it) } }
        assertTrue("the schedules are all alike", seen.toSet().size > 200)
    }
}
