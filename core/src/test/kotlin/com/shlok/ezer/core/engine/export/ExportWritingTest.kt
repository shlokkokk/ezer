package com.shlok.ezer.core.engine.export

import com.shlok.ezer.core.engine.export.json.JsonExportBackend
import com.shlok.ezer.core.engine.export.markdown.MarkdownExportBackend
import com.shlok.ezer.core.export.*
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ExportWritingTest {
    private val backends = listOf(JsonExportBackend(), MarkdownExportBackend())
    private val meta = ExportMeta("c1", "Trip", 1_766_564_000_000, "1.0", "en")
    private fun asset(name: String, kind: AssetKind = AssetKind.File) = ExportAsset("asset-1", kind, name, "text/plain", 3, AssetRequest.Workspace("/workspace/secret/$name"))
    private fun answer(text: String = "x", outcome: AnswerOutcome = AnswerOutcome.Succeeded, files: List<ExportAsset> = emptyList(), i: Int = 0) =
        ExportBlock.Answer(ExportIds.answer(i), text, outcome, null, null, emptyList(), files)

    private class Counting(private val failAt: Long = Long.MAX_VALUE) : ExportSink, OutputStream() {
        var bytes = 0L
        var opened = 0
        var closed = 0
        override fun open(path: String): OutputStream = this.also { opened++ }
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) {
            if (bytes + len > failAt) throw IOException("No space left on device")
            bytes += len
        }
        override fun close() { closed++ }
    }

    @Test fun jsonHasItsPublishedShape() {
        val a = asset("a.txt")
        val document = ExportDocument(meta, listOf(
            ExportBlock.UserMessage(ExportIds.user(0), "Look \"\u2028\u0001", QuotedText(QuoteSource.Ezer, "old"), PageRef("https://e.com", "T", null), listOf(a), emptyList(), null),
            ExportBlock.SteerMessage(ExportIds.steer(0, 0), "m", null, "f"),
            ExportBlock.Answer(ExportIds.answer(0), "Done", AnswerOutcome.Unverified(null, listOf("p")), 5, null, listOf(ToolStep(1, null, "t", "{}", null, false, 12, null)), emptyList()),
            answer(outcome = AnswerOutcome.Cancelled(null)),
        ), listOf(a), listOf(ExportWarning(ExportWarning.Code.TimestampUnknown, "turn 0")))
        val item = """{ "id": "asset-1", "kind": "file", "path": "assets/a.txt", "mime": "text/plain", "bytes": 3 }"""
        val expected = """{"format":"ezer.conversation-export","version":1,"appVersion":"1.0","exportedAt":1766564000000,"language":"en","conversation":{"id":"c1","title":"Trip"},"assets":[$item],"blocks":[
            {"id":"u0","type":"user","atMs":null,"text":"Look \"\u2028\u0001","quote":{"from":"ezer","text":"old"},"page":{"url":"https://e.com","title":"T","selection":null},"attachments":[$item],"screens":[]},
            {"id":"m0-0","type":"steer","text":"m","interrupted":null,"finished":"f","assets":[]},
            {"id":"r0","type":"answer","atMs":5,"model":null,"markdown":"Done","outcome":{"status":"unverified","note":null,"unconfirmed":["p"]},"toolSteps":[{"step":1,"tool":"t","argsJson":"{}","result":null,"error":false,"durationMs":12,"model":null,"note":null}],"files":[]},
            {"id":"r0","type":"answer","atMs":null,"model":null,"markdown":"x","outcome":{"status":"cancelled","summary":null},"toolSteps":[],"files":[]}
            ],"warnings":[{"code":"timestamp_unknown","detail":"turn 0"}]}"""
        val tree = Json.parseToJsonElement(expected)
        assertEquals(Json { prettyPrint = true }.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), tree), written(document, JsonExportBackend()))
        assertEquals(0, Json.parseToJsonElement(written(ExportDocument(meta, emptyList(), emptyList()), JsonExportBackend())).jsonObject.getValue("blocks").jsonArray.size)
    }

    @Test fun nothingPointsToAFileThatIsNotThere() {
        val names = listOf("big.png", "ok.png")
        val files = names.map { asset(it, AssetKind.Image) }
        val document = ExportDocument(meta, listOf(answer(files = files)), files, listOf(ExportWarning(ExportWarning.Code.AssetTooLarge, "big.png")))
        val markdown = written(document, MarkdownExportBackend())
        assertFalse(markdown, "assets/big.png" in markdown)
        assertTrue(markdown, "- big.png\n- [ok.png](assets/ok.png)" in markdown && "> - Too large: big.png" in markdown)
        val json = written(document, JsonExportBackend())
        assertFalse(json, "assets/big.png" in json)
    }

    @Test fun aLongReasonStaysOneQuote() {
        val markdown = written(ExportDocument(meta, listOf(answer(outcome = AnswerOutcome.Failed("why\n\n- second\n\n    third"))), emptyList()), MarkdownExportBackend())
        assertTrue(markdown, "> Not done: why\n>\n> \\- second\n>\n> &#32;   third\n" in markdown)
    }

    @Test fun aFailedWriteIsAnErrorAndTheStreamIsClosed() {
        val document = ExportDocument(meta, List(200) { answer("text ".repeat(100), i = it) }, emptyList())
        for (backend in backends) for (failAt in listOf(0L, 20_000L, 60_000L)) {
            val sink = Counting(failAt)
            val seen = mutableListOf<ExportProgress>()
            try {
                runBlocking { backend.render(document, FakeSource(emptyList()), sink) { seen += it } }
                fail("no error")
            } catch (e: IOException) {
                assertEquals("No space left on device", e.message)
            }
            assertEquals(sink.opened, sink.closed)
            assertTrue("Never reported as finished", seen.none { it.done == it.total })
        }
    }

    @Test fun progressGoesUpAndEndsWhenTheFileIsClosed() {
        for (backend in backends) for (n in listOf(0, 1, 5)) {
            val sink = Counting()
            val seen = mutableListOf<Int>()
            runBlocking {
                backend.render(ExportDocument(meta, List(n) { answer(i = it) }, emptyList()), FakeSource(emptyList()), sink) {
                    assertEquals(ExportPhase.Rendering to n, it.phase to it.total)
                    if (n > 0 && it.done == n) assertEquals(1, sink.closed)
                    seen += it.done
                }
            }
            assertEquals((0..n).toList(), seen)
        }
    }

    @Test fun aVeryLongChatNeedsNoMoreMemoryThanOneTurn() {
        // 900 turns of about 80 KB each, twice the room the test allows.
        val steps = List(20) { ToolStep(it, null, "t", "a".repeat(2_000), "b", false, 0, null) }
        var alive = 0L
        val source = object : ExportSource {
            override suspend fun turns(conversationId: String) = List(900) { ExportTurnRecord(it, "hi", "Done", "succeeded", runId = "r$it", atMs = 1) }
            override suspend fun run(runId: String) = ExportRunRecord("m", 1, steps.map { it.copy(result = runId.padEnd(3_000, 'x')) })
            override suspend fun resolve(request: AssetRequest) = null
        }
        for (backend in backends) {
            val sink = Counting()
            var most = 0L
            runBlocking {
                val blocks = builder(source).open("c1", "t", ExportSelection("c1"), ExportContent(includeToolSteps = true, includeTimestamps = true))
                assertEquals(1_800, blocks.total)
                backend.write(blocks, emptyList(), sink) {
                    if (it.done % 500 == 1) {
                        System.gc()
                        alive = Runtime.getRuntime().run { totalMemory() - freeMemory() }
                        if (most == 0L) most = alive + (30L shl 20)
                        assertTrue("$alive over $most", alive < most)
                    }
                }
            }
            assertTrue("wrote ${sink.bytes}", sink.bytes > 60L shl 20)
        }
    }

    @Test fun cancellingStopsReadingAndWriting() {
        val turns = List(5_000) { turn(index = it) }
        for (backend in backends) {
            val sink = Counting()
            var last = 0
            runBlocking {
                val job = async(Job()) {
                    val blocks = builder(FakeSource(turns)).open("c1", "t", ExportSelection("c1"), ExportContent())
                    backend.write(blocks, emptyList(), sink) {
                        last = it.done
                        if (it.done == 100) coroutineContext[Job]!!.cancel()
                    }
                }
                try {
                    job.await()
                    fail("not cancelled")
                } catch (e: CancellationException) {
                    assertTrue("$last", last <= 101)
                }
            }
            assertEquals(1, sink.closed)
        }
    }

    @Test fun theStreamAndTheDocumentGiveTheSameFile() {
        val turns = List(5) { turn(com.shlok.ezer.core.engine.agent.talk.AttachmentLines.compose("t$it", listOf("/workspace/$it/a.txt" to "1 KB", "/workspace/gone$it" to "1 KB")), index = it).copy(runId = "r", steers = listOf("s")) }
        fun source() = FakeSource(turns, missing = { "gone" in it.toString() })
        val content = ExportContent(includeToolSteps = true, includeTimestamps = true)
        for (backend in backends) {
            val streamed = inFolder { root ->
                backend.write(builder(source()).open("c1", "Trip", ExportSelection("c1"), content), emptyList(), DirectoryExportSink(root)) {}
                File(root, "document.${backend.extension}").readText()
            }
            assertEquals(written(build(source(), content), backend), streamed)
        }
    }
}
