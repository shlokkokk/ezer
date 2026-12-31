package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.engine.phone.taskWith
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.execute
import com.shlok.ezer.core.workspace.DeviceFileEntry
import com.shlok.ezer.core.workspace.DeviceFileImport
import com.shlok.ezer.core.workspace.DeviceFilePage
import com.shlok.ezer.core.workspace.DeviceFileSearchQuery
import com.shlok.ezer.core.workspace.DeviceFileSearchResult
import com.shlok.ezer.core.workspace.DeviceFilesPort
import com.shlok.ezer.core.workspace.SandboxError
import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.core.cap.devicefiles.DeviceFilesCapability as OldCapability

/** The file tools find, copy and explain like the ones they replace. What is better now is taken out by name, nothing else may differ. */
class DeviceFilesOldNewTest {
    private class Phone(seed: Int) : DeviceFilesPort {
        val asked = ArrayList<String>()
        private val r = Random(seed)
        private fun entry() = DeviceFileEntry("n${r.nextInt(3)}", listOf("/folders/a/x", "/folders/download", "/folders/download/f.pdf", "/folders/downloads/y").random(r), r.nextBoolean(), if (r.nextBoolean()) r.nextLong(9) else null,
            writable = r.nextBoolean(), displayLocation = "Card".takeIf { r.nextBoolean() }, description = "Mine".takeIf { r.nextBoolean() }, recursive = r.nextBoolean(), identity = "SECRET")
        private fun may(what: String) {
            asked += what
            when (r.nextInt(12)) { 0 -> throw SandboxError("too_large", "The file is too large.", false); 1 -> throw SecurityException("private words"); 2 -> throw IOException("private words"); 3 -> error("a fault") }
        }
        override suspend fun list(path: String?, cursor: String?, limit: Int): DeviceFilePage { may("list $path $cursor $limit"); return DeviceFilePage(List(r.nextInt(3)) { entry() }, "next".takeIf { r.nextBoolean() }) }
        override suspend fun importFile(path: String, workspace: String): DeviceFileImport { may("copy $path $workspace"); return DeviceFileImport("/workspace/f", 7) }
        override suspend fun search(query: DeviceFileSearchQuery): DeviceFileSearchResult {
            may("$query")
            return DeviceFileSearchResult(List(r.nextInt(3)) { entry() }, r.nextInt(9), r.nextBoolean(), "time".takeIf { r.nextBoolean() }, listOf("/folders/a", "/folders/download").filter { r.nextBoolean() },
                if (r.nextBoolean()) mapOf("/folders/b" to "hidden") else emptyMap(), if (r.nextInt(3) == 0) mapOf("/folders/c" to "denied") else emptyMap())
        }
        override suspend fun updateDirectoryDescription(path: String, description: String): String { may("describe $path '$description'"); return description.trim() }
    }

    private val values = mapOf(
        "path" to listOf("\"/folders/a\"", "\"/folders/download\"", "\"/folders/download/f.pdf\"", "\"/folders/with blank \"", "\"\"", "7", "null", "\"${"p".repeat(4_097)}\""),
        "paths" to listOf("[\"/folders/a\",\"/folders/b \"]", "[\"\"]", "[3]", "\"/folders/a\"", "null", "[${(1..65).joinToString { "\"/f\"" }}]"),
        "cursor" to listOf("\"c\"", "\" \"", "null"), "limit" to listOf("1", "100", "0", "101", "\"5\"", "\"x\""), "name" to listOf("\"bill\"", "\"\"", "\"${"n".repeat(256)}\""), "extension" to listOf("\".pdf\"", "[]"),
        "modified_after" to listOf("\"5\"", "\"900\"", "\"-1\"", "\"soon\"", "5"), "modified_before" to listOf("\"800\"", "\"5\"", "\"9999999999999999999\""),
        "max_depth" to listOf("0", "10", "11"), "max_entries" to listOf("1", "5001"), "timeout_ms" to listOf("1", "0", "2.5"), "description" to listOf("\"Bills\"", "\"\"", "\" \"", "null", "4", "\"${"d".repeat(501)}\""),
    )

    private fun shape(t: AgentTool) = listOf(t.name, t.verb, t.label, t.risk, t.capability, t.batchable, t.routable, t.offScreen, t.approvalRisk, t.concurrency, t.composite, t.entry, t.logged, t.wideTarget, t.sandboxCallable, t.def.description, t.def.spec().parametersJsonSchema).joinToString("\n")

    private suspend fun ToolDispatcher.call(name: String, args: String): ToolExecution = execute(Part.ToolCall("c", name, args))

    /** What is told now and was not before: folders among the finds, finds beside a folder that failed, and which value of a search is wrong. */
    private fun facts(name: String, r: ToolExecution): Map<String, Any?> {
        val c = r.content
        val better = name == "search_device_files"
        return c.filterKeys { it != "moreTools" }.mapValues { (k, v) ->
            when {
                better && k == "entries" -> JsonArray((v as JsonArray).map { JsonObject(it.jsonObject - "isDirectory") })
                k == "entries" -> (v as JsonArray).map { it.jsonObject.toMap() }
                better && k == "ok" && "failed" in c -> null
                better && k == "message" && c["error"] == JsonPrimitive("invalid") -> null
                else -> v
            }
        } + ("next" to r.followUpTools)
    }

    @Test fun everyRequestIsAnsweredAsBefore() = runTest {
        val names = DeviceFilesGroup.tools.map { it.name }
        val seen = HashMap<String, Int>()
        val r = Random(11)
        repeat(6_000) { n ->
            val (before, now) = Phone(n) to Phone(n)
            val (was, tools) = OldCapability(before) { "chat-1" } to DeviceFilesCapability(now) { "chat-1" }
            if (n == 0) assertEquals(was.tools().map(::shape), tools.tools().map(::shape))
            val tool = tools.tools().random(r)
            val args = tool.def.props.keys.filter { it in tool.def.required && r.nextInt(9) > 0 || r.nextInt(5) == 0 }.joinToString(",", "{", if (r.nextInt(30) == 0) ",\"other\":1}" else "}") { "\"$it\":${(values.getValue(it).take(2) + values.getValue(it)).random(r)}" }.replace("{,", "{")
            val (a, b) = taskWith(was).call(tool.name, args) to taskWith(tools).call(tool.name, args)
            assertEquals("${tool.name} $args", facts(tool.name, a), facts(tool.name, b))
            assertEquals("${tool.name} $args", before.asked, now.asked)
            assertTrue(b.content.toString(), "SECRET" !in b.content.toString() && "private words" !in b.content.toString())
            seen.merge("${tool.name} ${b.content["error"]?.jsonPrimitive?.content ?: "ok"}", 1, Int::plus)
        }
        for (name in names) for (end in listOf("ok", "invalid_arguments", "too_large", "device_access_denied", "device_file_io", "operation_failed")) assertTrue("$name $end $seen", (seen["$name $end"] ?: 0) > 5)
    }

    /** A wrong value once came back as a file that could not be opened, so the same search was tried again. */
    @Test fun aWrongValueIsNamed() = runTest {
        val task = taskWith(DeviceFilesCapability(Phone(1)) { "w" })
        for ((args, field) in listOf("""{"max_depth":40}""" to "max_depth", """{"paths":"x"}""" to "paths", """{"modified_after":"soon"}""" to "modified_after", """{"modified_after":"99999999999999999999"}""" to "modified_after", """{"modified_after":"9","modified_before":"1"}""" to "modified_after")) {
            val r = task.call("search_device_files", args).content
            assertTrue("$r", field in r["message"]!!.jsonPrimitive.content && r["error"]!!.jsonPrimitive.content.startsWith("invalid"))
        }
    }

    @Test fun whatWasFoundCountsAlthoughAFolderFailed() = runTest {
        suspend fun ok(found: DeviceFileSearchResult) = taskWith(DeviceFilesCapability(object : DeviceFilesPort by Phone(1) { override suspend fun search(query: DeviceFileSearchQuery) = found }) { "w" }).call("search_device_files", "{}").content["ok"]
        val denied = mapOf("/folders/c" to "denied")
        assertEquals(JsonPrimitive(true), ok(DeviceFileSearchResult(emptyList(), 1, false, searched = listOf("/folders/a"), failed = denied)))
        assertEquals(JsonPrimitive(false), ok(DeviceFileSearchResult(emptyList(), 0, false, failed = denied)))
        assertEquals(JsonPrimitive(true), ok(DeviceFileSearchResult(emptyList(), 0, false)))
    }
}
