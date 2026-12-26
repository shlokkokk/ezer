package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.assembly.toolDispatcher
import com.shlok.ezer.core.cap.sandbox.FakeSandbox
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.tool.ArgError
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.execute
import com.shlok.ezer.core.workspace.SandboxError
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same calls on two equal workspaces. What differs on purpose is named in [intended]. */
class FileToolsOldNewTest {
    private class New(sb: FakeSandbox) {
        private val places = FilePlaces(sb, "c"); private val reader = TextReader(sb.files); private val writer = TextWriter(sb, "c"); private val finder = FileFinder(sb.files)

        suspend fun run(tool: String, a: JsonObject): JsonObject {
            fun s(k: String) = a[k]?.jsonPrimitive?.contentOrNull
            fun i(k: String) = a[k]?.jsonPrimitive?.intOrNull
            return try {
                when (tool) {
                    "read_file" -> if ("startLine" in a || "lineCount" in a) reader.lines(places.find(s("path")!!), i("startLine") ?: 1, i("lineCount") ?: 200)
                        else reader.bytes(places.find(s("path")!!), a["offset"]?.jsonPrimitive?.longOrNull ?: 0, i("limit") ?: 65_536)
                    "write_file" -> writer.write(places.find(s("path")!!, true), s("content")!!, a["append"]?.jsonPrimitive?.booleanOrNull ?: false, s("expectedSha256"))
                    "edit_file" -> writer.edit(places.find(s("path")!!, true), s("old")!!, s("new")!!, i("count") ?: 1, s("expectedSha256"))
                    "list_files" -> finder.list(places.find(s("path") ?: "/workspace"), s("glob"), a["recursive"]?.jsonPrimitive?.booleanOrNull ?: false, i("maxEntries") ?: 200)
                    else -> finder.search(places.find(s("path") ?: "/workspace"), s("pattern")!!, s("glob"))
                }.content
            } catch (e: SandboxError) {
                buildJsonObject { put("ok", false); put("error", e.code); put("recoverable", e.recoverable) }
            } catch (_: ArgError) {
                buildJsonObject { put("ok", false); put("error", "invalid_arguments"); put("recoverable", true) }
            }
        }
    }

    private fun plain(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.filterKeys { it !in setOf("message", "hint", "mtime", "moreTools", "networkNote") }.mapValues { plain(it.value) })
        is JsonArray -> JsonArray(e.map(::plain))
        else -> e
    }

    private fun sorted(o: JsonObject, list: String) = JsonObject(o.mapValues { (k, v) -> if (k == list) JsonArray((v as JsonArray).sortedBy { it.toString() }) else v })

    private fun fill(ws: File) {
        ws.mkdirs()
        File(ws, "sub/deep").mkdirs()
        val texts = mapOf("a.txt" to "one\ntwo\nthree\n", "crlf.txt" to "a\r\nb\r\nc", "empty" to "", "u.txt" to "ä€😀x\nä", "sub/deep/x.kt" to "val two = 2\ntwo two\n", "sub/b.txt" to "Two\n\n\n", "h" to "no end", "a-b" to "one")
        for ((n, t) in texts) File(ws, n).writeText(t)
        File(ws, "bin").writeBytes(byteArrayOf(1, 0, 2)); File(ws, "latin").writeBytes(byteArrayOf(0x63, 0xE9.toByte(), 0x0A)); File(ws, "p.png").writeBytes(byteArrayOf(-119, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0))
        Files.createSymbolicLink(File(ws, "ln").toPath(), File("a.txt").toPath()); Files.createSymbolicLink(File(ws, "gone").toPath(), Files.createTempDirectory("outside").also { Files.writeString(it.resolve("hosts"), "x") }); Files.createSymbolicLink(File(ws, "sub/up").toPath(), File("..").toPath())
    }

    private fun call(r: Random): Pair<String, JsonObject> {
        val path = listOf("a.txt", "a.txt", "crlf.txt", "empty", "u.txt", "u.txt", "sub/deep/x.kt", "sub/b.txt", "h", "bin", "latin", "p.png", "ln", "gone/hosts", "sub", "nope", "../x", "sub/../a.txt", "new/n1", "/workspace", "a.txt/b", "sub/up/a.txt", "/opt/ezer/skills/x").random(r)
        val some = listOf("two", "one", "\n", "ä", "€", "a", "", "x\ny").random(r)
        val tool = listOf("read_file", "read_file", "read_file", "write_file", "edit_file", "list_files", "search_files").random(r)
        return tool to buildJsonObject {
            fun maybe(block: () -> Unit) { if (r.nextBoolean()) block() }
            when (tool) {
                "read_file" -> { put("path", path); if (r.nextBoolean()) { maybe { put("offset", r.nextInt(0, 20)) }; maybe { put("limit", r.nextInt(1, 20)) } } else { put("startLine", r.nextInt(1, 6)); maybe { put("lineCount", r.nextInt(1, 5)) } } }
                "write_file" -> { put("path", path); put("content", some); maybe { put("append", true) }; if (r.nextInt(5) == 0) put("expectedSha256", sha256("one".toByteArray())) }
                "edit_file" -> { put("path", path); put("old", some.ifEmpty { "t" }); put("new", listOf("", "two", "Z").random(r)); maybe { put("count", r.nextInt(1, 4)) } }
                "list_files" -> { maybe { put("path", listOf("sub", "/workspace", path).random(r)) }; maybe { put("recursive", true) }; maybe { put("glob", listOf("*.txt", "**/*.kt", "sub/*", "{a,h}*", "**/deep/**", "?", "[a").random(r)) } }
                else -> { put("pattern", listOf("two", "^a", "[ä€]", "(", "b$", "o.e", "(?i)TWO", "zzz").random(r)); maybe { put("path", listOf("sub", path).random(r)) }; maybe { put("glob", listOf("*.txt", "**/*.kt", "[a").random(r)) } }
            }
        }
    }

    /** Why the two answers may differ, or null. */
    private fun intended(tool: String, args: JsonObject, old: JsonObject, new: JsonObject): String? {
        val (was, now) = listOf(old, new).map { it["error"]?.jsonPrimitive?.contentOrNull }
        return when {
            was == "operation_failed" && now == "invalid_arguments" && "[a" in args.toString() -> "a bad file pattern is told as such"
            tool == "read_file" && "limit" in args && was == null && now == null && args["limit"]!!.jsonPrimitive.intOrNull!! < 4 -> "a step smaller than a character goes on anyway"
            tool == "edit_file" && was == "not_text" && now == "not_text" -> "editing a picture says that it is one"
            tool == "read_file" && was == "not_text" && old["type"]!!.jsonPrimitive.content == "image/png" && now == null -> "a text that is called .png is read as text"
            was == "invalid_arguments" && now == "path_outside_workspace" -> "of two mistakes the path is told first"
            else -> null
        }
    }

    @Test fun theSameCallsGiveTheSameAnswersAndTheSameFiles() = runBlocking {
        val seen = HashMap<String, Int>(); val wrong = ArrayList<String>()
        for (seed in 0 until 60) {
            val r = Random(seed)
            val a = FakeSandbox(); val b = FakeSandbox()
            fill(a.workspaceDir("c")); fill(b.workspaceDir("c"))
            val old = toolDispatcher(FakeScreen(), false, sandbox = a, workspace = { "c" }); val new = New(b)
            repeat(40) {
                val (tool, args) = call(r)
                fun ready(o: JsonObject) = plain(o).jsonObject.let { sorted(it, if (tool == "search_files") "matches" else "entries") }
                val was = ready(old.execute(Part.ToolCall("1", tool, args.toString())).content); val now = ready(new.run(tool, args))
                if (was != now) intended(tool, args, was, now)?.let { seen.merge(it, 1, Int::plus) } ?: wrong.add("$tool $args\n  old $was\n  new $now")
            }
            fun files(ws: File) = ws.walkTopDown().onEnter { !Files.isSymbolicLink(it.toPath()) }.filter { it.isFile && !Files.isSymbolicLink(it.toPath()) }.associate { it.relativeTo(ws).path to it.readBytes().toList() }
            if (files(a.workspaceDir("c")) != files(b.workspaceDir("c"))) wrong += "seed $seed: the files differ"
        }
        assertTrue("${wrong.size} differences:\n" + wrong.distinct().take(40).joinToString("\n"), wrong.isEmpty())
        assertEquals("the list of intended differences is right", 5, seen.size)
        Unit
    }
}
