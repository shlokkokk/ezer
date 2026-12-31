package com.shlok.ezer.core.engine.run.trace

import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelProtocol
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.run.record.RunEvent
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest
import io.opentelemetry.proto.trace.v1.Span
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.random.Random
import com.shlok.ezer.core.run.trace.TraceStore as OldStore

class TraceFilesTest {
    @get:Rule val temp = TemporaryFolder()

    private object Model : ChatModel {
        override val name = "m"
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 1_000, reasoning = false)
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply = error("not asked")
    }

    private fun RunTrace.requests(step: Int) = Requests(step.toLong(), Model, TraceText { null }, emptyList(), null, null)
    private fun RunTrace.Requests.send(vararg input: JsonElement) = sending(1, ModelProtocol.Responses, "a.test", buildJsonObject { put("input", JsonArray(input.toList())) })
    private fun said(text: String) = ModelReply(listOf(Part.Text(text)), StopReason.EndTurn, null)

    private fun TraceArchive.exported(): List<Span> =
        ExportTraceServiceRequest.parseFrom(ByteArrayOutputStream().also { save(it, false) }.toByteArray()).getResourceSpans(0).getScopeSpans(0).spansList
    private fun Span.word(key: String) = fact(key)?.stringValue
    private fun Span.reasons() = fact(Facts.PARTIAL_REASONS)?.arrayValue?.valuesList?.map { it.stringValue }
    private fun Span.missing() = eventsList.associate { event -> event.attributesList.associate { it.key to it.value.stringValue }.let { it.getValue("ezer.block.path") to it.getValue("ezer.truncation.reason") } }
    private fun File.bytes() = walkTopDown().filter { it.isFile }.sumOf { it.length() }

    @Test fun everythingThatIsMissingIsNamedAlsoForTracesOfOlderVersions() {
        val dir = temp.newFolder()
        val store = TraceStore(dir)
        val trace = store.start("case")!!
        val long = "private-body ".repeat(3_000)
        var deep: JsonElement = JsonPrimitive("leaf")
        repeat(40) { deep = JsonArray(listOf(deep)) }
        trace.requests(7).run {
            send(JsonPrimitive("short"), JsonPrimitive(long), deep)
            received("""{"usage":{"input_tokens":50,"output_tokens":1}}""")
            end("ok", said(long))
        }
        trace.event(RunEvent.TaskEnded(1, "succeeded", ""))
        store.finish(trace)
        val (task, request) = store.archive("case")!!.exported()
        assertEquals("partial", task.word(Facts.STATUS))
        assertEquals("succeeded", task.word(Facts.OUTCOME))
        assertEquals(setOf(Cut.BLOCK_SIZE, Cut.NESTING), task.reasons()!!.toSet())
        assertEquals(mapOf("input[1]" to Cut.BLOCK_SIZE, "input[2]" to Cut.NESTING, "response" to Cut.BLOCK_SIZE), request.missing())
        assertFalse("private-body" in request.toString())

        fun strip(file: File, key: String) = Span.parseFrom(file.readBytes()).toBuilder().let { span ->
            span.removeAttributes(span.attributesList.indexOfFirst { it.key == key })
            file.writeBytes(span.build().toByteArray())
        }
        val id = request.spanId.hex()
        strip(File(dir, "case/root.pb"), Facts.VERSION)
        strip(File(dir, "case/spans/$id.pb"), Facts.REPLY_CUT)
        val manifest = File(dir, "case/requests/$id.json")
        manifest.writeText(JsonArray(Json.parseToJsonElement(manifest.readText()).jsonArray.map { JsonObject(it.jsonObject - "reason") }).toString())
        fun both() = TraceStore(dir).archive("case")!!.exported().also { new ->
            val old = ByteArrayOutputStream().also { OldStore(dir).archive("case")!!.save(it, false) }.toByteArray()
            assertEquals(ExportTraceServiceRequest.parseFrom(old).getResourceSpans(0).getScopeSpans(0).spansList, new)
        }
        assertEquals(mapOf("input[1]" to "block_limit", "input[2]" to "block_limit", "response" to "block_limit"), both()[1].missing())
        manifest.writeText("no list")
        assertEquals(mapOf("request_manifest" to "manifest_unreadable", "response" to "block_limit"), both()[1].missing())
        File(dir, "case/requests/$id.reply").writeText("[truncated]")
        assertEquals("run_body_limit", both()[1].missing()["response"])
    }

    @Test fun aStoppedRecordingSaysWhereAndTakesNothingMore() {
        val dir = temp.newFolder()
        val store = TraceStore(dir, byteLimit = 300)
        val trace = store.start("limited")!!
        val requests = trace.requests(3)
        requests.send(JsonPrimitive("long ".repeat(100)))
        requests.received("""{"usage":{"input_tokens":50}}""")
        requests.end("ok", said("late"))
        trace.toolStarted(4, "tap", "c", 1)
        assertTrue(store.recording("limited"))
        store.finish(trace)
        assertFalse(store.recording("limited"))
        val (task, request) = store.archive("limited")!!.exported()
        assertEquals("truncated", request.word(Facts.STATUS))
        assertNull(request.fact(Facts.INPUT))
        assertEquals(listOf(Cut.RUN_SIZE, 3L, "input[0]"), listOf(task.word(Facts.STOP_REASON), task.fact(Facts.STOPPED_STEP)!!.intValue, task.word(Facts.STOPPED_BLOCK)))
        assertEquals("input[0]\n\n[truncated]\n\n", store.archive("limited")!!.bodyPage(request.spanId.hex())!!.text)

        val other = store.start("stopped")!!
        store.stopAll()
        other.requests(1).send()
        assertEquals("recording_disabled", store.archive("stopped")!!.exported().single().word(Facts.STOP_REASON))
        for (id in listOf("../limited", "older-run", "", "a/b", "x".repeat(81))) assertNull(id, store.archive(id))
        assertNull("an id counts once", store.start("limited"))
    }

    @Test fun aFullStoreKeepsTheReason() {
        val dir = temp.newFolder()
        val store = TraceStore(dir, storageLimitBytes = 2_000)
        val trace = store.start("full")!!
        trace.requests(4).send(JsonPrimitive("a".repeat(3_000)))
        store.finish(trace)
        val task = store.archive("full")!!.exported().first()
        assertEquals(listOf("storage_limit"), task.reasons())
        assertEquals(4L, task.fact(Facts.STOPPED_STEP)!!.intValue)
        assertEquals("input[0]", task.word(Facts.STOPPED_BLOCK))
        assertTrue(dir.bytes() <= 2_000)
    }

    @Test fun oldTracesMakeRoomButNotThoseInUse() {
        val dir = temp.newFolder()
        val store = TraceStore(dir)
        for (i in 1..15) {
            store.finish(store.start("run$i")!!)
            File(dir, "run$i").setLastModified(1_700_000_000_000L + i)
        }
        File(dir, "run1/blocks/old").writeBytes(ByteArray(8_192))
        val again = TraceStore(dir)
        again.setStorageLimit(dir.bytes() - 1)
        assertNull(again.archive("run1"))
        assertEquals(14, dir.listFiles()!!.size)
        val live = again.start("live")!!
        again.setStorageLimit(1_100)
        assertNotNull(again.archive("live"))
        assertNull(again.start("extra"))
        again.finish(live)
        assertTrue(dir.bytes() <= 1_100)
    }

    @Test fun aFolderNobodyCanWriteStopsNothing() {
        val file = temp.newFile()
        assertNull(TraceStore(File(file, "traces")).start("a"))
        val dir = temp.newFolder()
        val store = TraceStore(dir)
        val trace = store.start("gone")!!
        File(dir, "gone").walkBottomUp().forEach { it.delete() }
        trace.requests(1).run { send(JsonPrimitive("a")); end("ok", said("b")) }
        store.finish(trace)
        assertNull(store.archive("gone"))
    }

    /** Both parts on the same calls: the same room, the same traces left. */
    @Test fun roomIsCountedAsBefore() {
        for (seed in 0 until 300) {
            val dice = Random(seed)
            val limit = dice.nextLong(1_500, 60_000)
            val oldDir = temp.newFolder()
            val newDir = temp.newFolder()
            val old = com.shlok.ezer.core.run.trace.TraceDisk(oldDir, limit)
            val new = TraceDisk(newDir, limit)
            val running = ArrayList<String>()
            var clock = 1_700_000_000_000L
            val oldLog = ArrayList<Any>()
            val newLog = ArrayList<Any>()
            fun <T : Any> both(work: (File, Boolean) -> T) {
                for ((dir, log, isNew) in listOf(Triple(oldDir, oldLog, false), Triple(newDir, newLog, true))) log += try { work(dir, isNew) } catch (e: IOException) { e::class.simpleName + ((e as? TraceDiskFull)?.block ?: (e as? com.shlok.ezer.core.run.trace.TraceDiskFull)?.block) }
            }
            repeat(40) { turn ->
                val id = "t${dice.nextInt(12)}"
                clock += 10
                when (dice.nextInt(8)) {
                    0, 1 -> { both { dir, isNew -> if (isNew) new.open(File(dir, id)) else old.open(File(dir, id)) }; if (oldLog.last() == true) running += id }
                    2 -> running.removeFirstOrNull()?.let { done -> both { dir, isNew -> if (isNew) new.close(File(dir, done)) else old.close(File(dir, done)); 1 }; for (dir in listOf(oldDir, newDir)) File(dir, done).setLastModified(clock) }
                    3 -> dice.nextLong(1_200, 60_000).let { limit -> both { _, isNew -> if (isNew) new.setLimit(limit) else old.setLimit(limit); 1 } }
                    else -> running.randomOrNull(dice)?.let { into ->
                        val name = listOf("root.pb", "a", "b", "c").random(dice)
                        val bytes = ByteArray(dice.nextInt(0, if (name == "root.pb") 900 else 9_000))
                        both { dir, isNew -> File(dir, into).let { if (isNew) new.write(it, File(it, name), bytes, "block$turn") else old.write(it, File(it, name), bytes, "block$turn") }; 1 }
                    }
                }
                fun files(dir: File) = dir.walkTopDown().filter { it.isFile }.map { it.relativeTo(dir).path to it.length() }.toList().sortedBy { it.first }
                assertEquals("$seed $turn", oldLog, newLog)
                assertEquals("$seed $turn", files(oldDir), files(newDir))
            }
        }
    }

    @Test fun aDeletedTraceIsGoneAlsoWhileItIsWritten() {
        val dir = temp.newFolder()
        val store = TraceStore(dir)
        store.finish(store.start("done"))
        val open = store.start("open")!!
        listOf("done", "open", "never-there", "../${dir.name}").forEach(store::delete)
        assertEquals(emptyList<String>(), dir.list()!!.toList())
        assertFalse(store.recording("open"))
        store.finish(open)
        assertNotNull("the same task may be recorded again", store.start("open"))
    }
}
