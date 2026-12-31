package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.cap.sandbox.FakeSandbox
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.workspace.SandboxError
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FileToolsTest {
    private val sb = FakeSandbox()
    private val ws = sb.workspaceDir("c").apply { mkdirs() }
    private val places = FilePlaces(sb, "c")
    private val reader = TextReader(sb.files)
    private val writer = TextWriter(sb, "c")
    private val finder = FileFinder(sb.files)

    private fun ToolExecution.s(k: String) = content[k]?.jsonPrimitive?.contentOrNull
    private fun ToolExecution.paths(list: String = "entries", key: String = "path") = content[list]!!.jsonArray.map { it.jsonObject[key]!!.jsonPrimitive.content.removePrefix("/workspace/") }
    private fun put(name: String, text: String) = File(ws, name).apply { parentFile.mkdirs(); writeText(text) }
    private fun refused(code: String, block: () -> Unit) = assertEquals(code, assertThrows(SandboxError::class.java) { block() }.code)
    private fun write(path: String, text: String, append: Boolean = false, hash: String? = null) = writer.write(places.find(path, true), text, append, hash)

    @After fun unlock() { ws.walkTopDown().forEach { it.setReadable(true); it.setExecutable(true) } }

    @Test fun readingInTheSmallestStepsAlwaysGoesOn() {
        val text = "aä€😀b\n".repeat(20)
        put("t", text)
        for (limit in 1..9) {
            val all = StringBuilder(); var at = 0L; var steps = 0
            while (true) {
                val r = reader.bytes(places.find("t"), at, limit)
                all.append(r.s("content"))
                val next = r.s("nextOffset")?.toLong() ?: break
                assertTrue("limit $limit stuck at $at", next > at && ++steps < 1000)
                at = next
            }
            assertEquals("limit $limit", text, all.toString())
        }
        assertEquals("€", reader.bytes(places.find("t"), 2, 5).s("content"))
    }

    @Test fun oneHugeLineIsCutAndTheWayOnIsTold() {
        put("big.json", "x".repeat(1_000_000) + "\nend\n")
        val r = reader.lines(places.find("big.json"), 1, 200)
        assertEquals(TextReader.MAX_LINES_BYTES, r.s("content")!!.length)
        assertEquals("${TextReader.MAX_LINES_BYTES}", r.s("nextOffset")); assertEquals("2", r.s("nextLine")); assertEquals("false", r.s("eof"))
        assertEquals("end\n", reader.lines(places.find("big.json"), 2, 200).s("content"))
        put("many", ("y".repeat(999) + "\n").repeat(1000))
        val many = reader.lines(places.find("many"), 1, 1000)
        assertEquals("262", many.s("lineCount")); assertEquals("263", many.s("nextLine")); assertNull(many.s("hint"))
    }

    @Test fun aChangedFileIsNeverOverwritten() {
        put("a", "one")
        val hash = reader.bytes(places.find("a"), 0, 100).s("sha256")!!
        assertEquals("true", write("a", "two", hash = hash.uppercase()).s("ok"))
        refused("file_changed") { write("a", "three", hash = hash) }
        refused("file_changed") { write("gone", "x", hash = hash) }
        refused("file_changed") { writer.edit(places.find("a", true), "two", "2", 1, hash) }
        assertEquals("two", File(ws, "a").readText()); assertFalse(File(ws, "gone").exists())
    }

    @Test fun rightsOfAFileStayAndNewOnesArePrivate() {
        val script = put("run.sh", "a")
        Files.setPosixFilePermissions(script.toPath(), PosixFilePermissions.fromString("rwxr-x--x"))
        fun mode(f: File) = PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath()))
        write("run.sh", "b"); write("run.sh", "c", append = true); writer.edit(places.find("run.sh", true), "b", "B", 1, null)
        assertEquals("Bc", script.readText()); assertEquals("rwxr-x--x", mode(script))
        write("deep/new", "x"); assertEquals("rw-------", mode(File(ws, "deep/new")))
    }

    @Test fun nothingOutsideIsReadOrWritten() {
        val outside = File(sb.root, "outside").apply { mkdirs(); File(this, "key").writeText("secret") }
        Files.createSymbolicLink(File(ws, "out").toPath(), outside.toPath())
        Files.createSymbolicLink(File(ws, "file").toPath(), File(outside, "key").toPath())
        for (p in listOf("../x", "/etc/passwd", "/workspacex/a", "out/key", "file", "a\u0000b", "")) {
            refused("path_outside_workspace") { places.find(p) }
            refused("path_outside_workspace") { places.find(p, true) }
        }
        refused("path_outside_workspace") { places.find("/opt/ezer/skills/a", true) }
        assertEquals(listOf("file", "out"), finder.list(places.find("/workspace"), null, true, 100).paths())
        assertEquals(0, runBlocking { finder.search(places.find("/workspace"), "secret", null) }.paths("matches", "file").size)
        assertEquals("secret", File(outside, "key").readText())
    }

    @Test fun lowStorageRefusesAWriteBeforeItBegins() {
        sb.free = 10L shl 20
        refused("storage_low") { write("a", "x") }
        sb.free = 10L shl 30; sb.used = sb.workspaceMaxBytes()
        refused("storage_low") { write("a", "x") }
        assertFalse(File(ws, "a").exists())
    }

    @Test fun oneLockedFolderDoesNotHideTheRest() = runBlocking {
        put("a/x", "hit"); put("b/x", "hit")
        val a = File(ws, "a").apply { setReadable(false); setExecutable(false) }
        val rootSeesAll = a.list() != null
        val l = finder.list(places.find("/workspace"), null, true, 100)
        assertTrue("b/x" in l.paths() && "a" in l.paths())
        assertEquals(!rootSeesAll, "could not be read" in l.s("hint").orEmpty())
        assertTrue("b/x" in finder.search(places.find("/workspace"), "hit", null).paths("matches", "file"))
    }

    @Test fun aHitFarInALongLineIsShown() = runBlocking {
        put("l", "😀".repeat(400) + "needle" + "z".repeat(900))
        val text = finder.search(places.find("l"), "needle", null).content["matches"]!!.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content
        assertTrue("needle" in text && text.length in 298..300)
        assertFalse(text.first().isLowSurrogate() || text.last().isHighSurrogate())
    }

    @Test fun badPatternsAreTheModelsMistake() {
        assertThrows(ArgError::class.java) { finder.list(places.find("/workspace"), "[a", false, 10) }
        assertThrows(ArgError::class.java) { runBlocking { finder.search(places.find("/workspace"), "(", null) } }
    }

    @Test fun aSlowPatternEndsAndCanBeCancelled() = runBlocking {
        put("evil", (1..60).joinToString(","))
        val quick = FileFinder(sb.files, FindLimits(timeMs = 200))
        val r = withTimeout(5000) { quick.search(places.find("/workspace"), "(.*?,){15}P", null) }
        assertEquals("true", r.s("truncated")); assertTrue("seconds" in r.s("hint")!!)
        val long = async { finder.search(places.find("/workspace"), "(.*?,){15}P", null) }
        delay(100); long.cancel(CancellationException("stop"))
        withTimeout(1000) { long.join() }
    }

    @Test fun everyLimitOfTheSearchIsTold() = runBlocking {
        for (i in 1..5) put("f$i", "hit\nhit\n")
        suspend fun with(l: FindLimits) = FileFinder(sb.files, l).search(places.find("/workspace"), "hit", null)
        assertEquals("false", with(FindLimits(hits = 10)).s("truncated"))
        assertEquals("true", with(FindLimits(hits = 9)).s("truncated"))
        assertEquals("false", with(FindLimits(files = 5)).s("truncated"))
        assertEquals(8, with(FindLimits(files = 4)).paths("matches", "file").size)
        assertEquals("true", with(FindLimits(bytes = 39)).s("truncated"))
        assertEquals(0, with(FindLimits(fileBytes = 7)).paths("matches", "file").size)
    }
}
