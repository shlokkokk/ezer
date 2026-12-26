package com.shlok.ezer.core.engine.run

import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.engine.run.trace.BodyPart
import com.shlok.ezer.core.engine.run.trace.LocalSpan
import com.shlok.ezer.core.engine.run.trace.TraceCall
import com.shlok.ezer.core.engine.run.trace.TraceDisk
import com.shlok.ezer.core.engine.run.trace.TracePayload
import com.shlok.ezer.core.engine.run.trace.TraceStore
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.InferenceProtocol
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RedactionAndTraceTest {
    @Test
    fun redactorMasksSecretsOtpsAndAskUserAnswers() {
        val raw = "key=sk-1234567890abcdefghij bearer Bearer abcdefghij12345678 otp is 482910"
        val clean = Redactor.text(raw)
        assertFalse(clean.contains("sk-1234567890abcdefghij"))
        assertFalse(clean.contains("abcdefghij12345678"))
        assertFalse(clean.contains("482910"))
        assertTrue(clean.contains(Redactor.MASK))

        val askResult = Redactor.result(Verb.AskUser, buildJsonObject { put("answer", "my secret pin 9999") })
        assertEquals("(user's answer, not recorded)", (askResult["answer"] as JsonPrimitive).content)

        val typeArgs = Redactor.args(Verb.TypeText, """{"text":"hunter2","ref":"e1"}""", secret = true)
        assertFalse(typeArgs.contains("hunter2"))
        assertTrue(typeArgs.contains("e1"))

        val net = Redactor.network(
            url = "https://example.com/api?token=abc123&ok=1",
            body = "x".repeat(40),
            headers = mapOf("Authorization" to "Bearer secret12345", "Accept" to "application/json"),
        )
        assertFalse(net.url.contains("abc123"))
        assertEquals(Redactor.MASK, net.headers["Authorization"])
        assertEquals("application/json", net.headers["Accept"])
    }

    @Test
    fun tracePayloadRedactsThinkingImagesAndSecretsAndClips() {
        val payload = buildJsonObject {
            put("model", "gpt-test")
            put("api_key", "sk-secretsecretsecretsecret")
            put("messages", buildJsonArray {
                add(buildJsonObject { put("type", "thinking"); put("thinking", "private chain") })
                add(buildJsonObject { put("type", "image_url"); put("url", "data:image/png;base64,AAAA") })
                add(buildJsonObject { put("role", "user"); put("content", "call https://user:pass@example.com/x?token=zzz") })
            })
        }
        val blocks = TracePayload.blocks(payload, emptyList(), { null }, InferenceProtocol.Chat)
        val joined = blocks.joinToString("\n") { it.text }
        assertFalse(joined.contains("private chain"))
        assertFalse(joined.contains("sk-secret"))
        assertFalse(joined.contains("user:pass"))
        assertFalse(joined.contains("token=zzz"))
        assertTrue(joined.contains("[image]"))
        assertTrue(joined.contains("[redacted]"))

        val huge = "a".repeat(TracePayload.MAX_BLOCK + 100)
        val err = TracePayload.errorBody(huge)
        assertEquals(TracePayload.MAX_BLOCK, err.text.length)
        assertNotNull(err.truncation)

        val reply = TracePayload.reply(
            ModelReply(listOf(Part.Thinking("hidden"), Part.Text("hello")), StopReason.EndTurn, null),
            { null },
        )
        assertFalse(reply.text.contains("hidden"))
        assertTrue(reply.text.contains("hello"))
    }

    @Test
    fun traceDiskValidatesRunIdAndEvictsOldestSkippingActive() {
        assertTrue(TraceDisk.RUN_ID.matches("run_1-ok"))
        assertFalse(TraceDisk.RUN_ID.matches("../escape"))
        assertFalse(TraceDisk.RUN_ID.matches("bad space"))

        val root = Files.createTempDirectory("trace-disk-test").toFile()
        try {
            val disk = TraceDisk(root, limitBytes = 2500L)
            val oldDir = File(root, "old").apply { mkdirs() }
            val oldFile = File(oldDir, "root.pb").apply { writeBytes(ByteArray(1200)) }
            oldDir.setLastModified(1_000L)

            val activeDir = File(root, "active").apply { mkdirs() }
            assertTrue(disk.open(activeDir))
            disk.write(activeDir, File(activeDir, "root.pb"), ByteArray(1500), "root.pb")

            // Old inactive run must be evicted to stay within limit.
            assertFalse(oldFile.exists())
            assertTrue(File(activeDir, "root.pb").isFile)
            disk.close(activeDir)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun traceStoreRecordsAndExportsSpanArchive() {
        val dir = Files.createTempDirectory("trace-store-test").toFile()
        try {
            val store = TraceStore(dir)
            assertNull(store.start("../bad"))
            val trace = store.start("run-1")!!
            assertTrue(store.recording("run-1"))
            val span = LocalSpan(LocalSpan.newTraceId(), "step", step = 1L)
                .setAttribute(LocalSpan.ATTR_RUN_ID, "run-1")
                .setAttribute(LocalSpan.ATTR_CAPTURED, true)
            assertTrue(span.snapshot().attributesCount >= 2)
            store.finish(trace)
            assertFalse(store.recording("run-1"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun redactorDoesNotBisectLongDigitStringsNearCodeWord() {
        val input = "otp reference 12345678901234567890"
        val clean = Redactor.text(input)
        assertTrue("Long number should not be bisected: $clean", clean.contains("12345678901234567890"))
    }

    @Test
    fun tracePayloadRedactsCamelCaseHiddenFields() {
        val payload = buildJsonObject {
            put("reasoningContent", "secret thought 1")
            put("thoughtSignature", "secret sig 2")
            put("encryptedContent", "secret enc 3")
        }
        val blocks = TracePayload.blocks(payload, emptyList(), { null }, InferenceProtocol.Chat)
        val joined = blocks.joinToString("\n") { it.text }
        assertFalse(joined.contains("secret thought 1"))
        assertFalse(joined.contains("secret sig 2"))
        assertFalse(joined.contains("secret enc 3"))
        assertTrue(joined.contains("[redacted]"))
    }

    @Test
    fun traceArchiveBodyPageRejectsInvalidBlobIds() {
        val dir = Files.createTempDirectory("trace-blob-test").toFile()
        try {
            val store = TraceStore(dir)
            val trace = store.start("run-blob")!!
            val secret = File(dir, "secret.txt").apply { writeText("TOP_SECRET") }
            assertTrue(secret.isFile)
            trace.archive.writeBody(
                "s1",
                listOf(BodyPart(path = "bad", blob = "../../secret.txt")),
            )
            val page = trace.archive.bodyPage("s1")
            assertFalse(page.text.contains("TOP_SECRET"))
            store.finish(trace)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun runTraceBeginAndEndAreThreadSafeUnderConcurrency() = runBlocking {
        val dir = Files.createTempDirectory("trace-conc-test").toFile()
        val dummyModel = object : ChatModel {
            override val name: String = "dummy"
            override val capabilities: Capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 16_000, reasoning = false)
            override suspend fun complete(
                systemPrompt: String,
                messages: List<Message>,
                tools: List<ToolSpec>,
            ): ModelReply = ModelReply(listOf(Part.Text("ok")), StopReason.EndTurn, null)
        }
        try {
            val store = TraceStore(dir)
            val trace = store.start("run-conc")!!
            coroutineScope {
                (1..12).map { i ->
                    async {
                        val call = TraceCall(trace, i, dummyModel)
                        val span = trace.begin(
                            call,
                            buildJsonObject { put("i", i) },
                            emptyList(),
                            i.toLong(),
                            "p",
                            InferenceProtocol.Chat,
                        )
                        trace.httpStatus(span, 200)
                        trace.end(span, "stop", 1, 1, 0)
                    }
                }.awaitAll()
            }
            assertEquals(12, trace.archive.rows().size)
            store.finish(trace)
        } finally {
            dir.deleteRecursively()
        }
    }
}
