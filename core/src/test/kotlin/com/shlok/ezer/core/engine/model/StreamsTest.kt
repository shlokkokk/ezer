package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.StopReason
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class StreamsTest {
    private val odd = "a\u00e9\uD83D\uDE00\u4e2d z"

    private fun read(bytes: ByteArray, vararg cuts: Int): List<String> {
        val seen = ArrayList<String>()
        // Each read gives one packet.
        val packets = ArrayDeque<ByteArray>().apply { var from = 0; for (cut in cuts + bytes.size) { add(bytes.copyOfRange(from, cut)); from = cut } }
        val source = object : okio.Source {
            override fun read(sink: Buffer, byteCount: Long): Long {
                val next = packets.removeFirstOrNull() ?: return -1
                sink.write(next)
                return next.size.toLong()
            }
            override fun timeout() = okio.Timeout.NONE
            override fun close() = Unit
        }
        StreamEvents(source.buffer(), Silence(0) { 0 }, {}, { ModelError.Network(it) }).forEach { seen += it; false }
        return seen
    }

    @Test fun `7_1 a letter split at any byte stays whole`() {
        val bytes = "data: $odd\r\n\r\ndata:x\rdata: y\r\rdata: last".toByteArray()
        for (cut in 1 until bytes.size) assertEquals(listOf(odd, "x\ny", "last"), read(bytes, cut))
    }

    @Test fun `7_2 an emoji in two halves is right in the end`() = with(Service.Chat) {
        answers(events("""{"choices":[{"delta":{"content":"a\ud83d"}}]}""", """{"choices":[{"delta":{"content":"\ude00b"}}]}""", """{"choices":[{"finish_reason":"stop"}]}""", "[DONE]"))
        assertEquals("a\uD83D\uDE00b", ask().text)
    }

    @Test fun `7_3 7_4 comments, other fields, a byte order mark and a missing last line change nothing`() {
        assertEquals(listOf("a\n b", "", "c").filter { it.isNotEmpty() }, read("\uFEFFdata:a\ndata:  b\n: note\nevent: x\nid: 1\n\n\n\ndata:\n\nretry: 5\ndata: c".toByteArray()))
    }

    @Test fun `7_5 a finish without an end mark is complete, 7_6 no finish is a cut`() = everyService {
        val all = service.said("hello")
        val finish = service.half("hello").size
        for (count in all.indices) {
            answers(events(all.take(count)))
            if (count > finish) assertEquals("hello", ask().text) else assertTrue(fails() is ModelError.StreamCut)
        }
    }

    @Test fun `8_5 a stream that breaks at any byte is cut or complete, never half`() = everyService {
        val body = service.said("hello").joinToString("") { "data: $it\n\n" }
        for (cut in 0..body.length step 7) {
            answers(stream(body.take(cut)))
            val reply = runCatching { ask() }
            val error = reply.exceptionOrNull()
            assertTrue("$cut $error", reply.getOrNull()?.text == "hello" || error is ModelError.StreamCut || (error is ModelError.BadResponse && error.inStream))
        }
    }

    @Test fun `7_7 the end mark ends the reply although the line stays open`() = everyService {
        answers(events(service.said("done")).setHeader("Content-Length", 1_000_000))
        val start = System.nanoTime()
        assertEquals("done", ask().text)
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 3_000)
    }

    @Test fun `9_3_8 a complete reply survives a line that breaks afterwards`() = with(Service.Chat) {
        val body = service.said("done").take(2).joinToString("") { "data: $it\n\n" }
        answers(stream(body).setHeader("Content-Length", body.length + 100).setSocketPolicy(SocketPolicy.DISCONNECT_AT_END))
        assertEquals("done", ask().text)
    }

    @Test fun `7_7 Gemini waits for the numbers after the finish, but not for ever`() = with(Service.Gemini) {
        val finish = """{"candidates":[{"content":{"parts":[{"text":"x"}]},"finishReason":"STOP"}]}"""
        answers(events(finish, """{"usageMetadata":{"promptTokenCount":9}}"""), events(finish))
        assertEquals(9, ask().usage?.inputTokens)
        assertEquals(null, ask().usage)
    }

    @Test fun `7_8 a web page is no reply and is not tried again`() = everyService {
        for (stream in listOf(true, false)) {
            answers(MockResponse().setHeader("Content-Type", "text/html").setBody("<html>data: x</html>"))
            assertEquals(false, (fails(stream = stream) as ModelError.BadResponse).inStream)
        }
        assertEquals(2, server.requestCount)
    }

    @Test fun `7_8 a broken event may be tried again`() = everyService {
        for (bad in listOf("{oops", "[DONE]", "7")) {
            answers(events(bad))
            assertTrue((fails() as ModelError.BadResponse).inStream)
        }
    }

    @Test fun `7_13 whole and stream are both read, whatever was asked and whatever type is named`() = everyService {
        for (stream in listOf(true, false)) for (type in listOf("application/json", "text/event-stream", "text/plain")) {
            answers(events(service.said("one")).setHeader("Content-Type", type), json("\n \n" + service.whole("two")).setHeader("Content-Type", type))
            assertEquals("one", ask(stream = stream).text)
            shown.clear()
            assertEquals("two", ask(stream = stream).text)
            assertEquals(if (stream) listOf("two") else emptyList<String>(), shown)
        }
    }

    @Test fun `7_15 only signs of life end after twice the read timeout`() = everyService({
        val time = AtomicLong()
        Options(outside = testOutside(elapsed = { time.getAndAdd(100) }))
    }) {
        for (start in listOf("", "data: ${service.said("half")[0]}\n\n")) for (life in listOf(": ping\n\n", "\n\n", "data:\n\n")) {
            answers(stream(start + life.repeat(500)))
            assertTrue(((fails() as ModelError.Network).cause) is SocketTimeoutException)
        }
    }

    @Test fun `7_15 a read timeout of zero waits for ever`() {
        var time = 0L
        val silence = Silence(0) { time }
        time = Long.MAX_VALUE
        silence.check()
    }

    @Test fun `9_1_A an empty error field is no error`() = everyService {
        for (empty in listOf("null", "\"\"", "{}", "false", """{"code":null,"message":null}""")) {
            val all = service.said("fine")
            answers(events(listOf("""{"error":$empty,""" + all[0].drop(1)) + all.drop(1)), json("""{"error":$empty,""" + service.whole("fine").drop(1)))
            assertEquals("fine", ask().text)
            assertEquals("fine", ask(stream = false).text)
        }
    }

    @Test fun `9_2_17 a long reply in many pieces takes linear time and shows it all`() = with(Service.Chat, Options(outside = Outside())) {
        val piece = "<b>words ` 20 letters"
        val event = "data: {\"choices\":[{\"delta\":{\"content\":${quoted(piece)}}}]}\n\n"
        answers(stream(event.repeat(50_000) + "data: {\"choices\":[{\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"))
        val start = System.nanoTime()
        assertEquals(piece.length * 50_000, ask().text.length)
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 5_000)
        assertEquals(piece.length * 50_000, shown.last().length)
    }

    @Test fun `the preview only grows and ends with the whole text`() = everyService {
        answers(events(service.said("one two")))
        ask()
        assertEquals("one two", shown.last())
        shown.zipWithNext { a, b -> assertTrue(b.startsWith(a) && b.length > a.length) }
    }

    @Test fun `an exception of the listener reaches the caller as it is`() = everyService {
        for (own in listOf(IllegalStateException("mine"), java.io.IOException("mine"))) {
            answers(events(service.said("x")))
            val seen = runCatching { kotlinx.coroutines.runBlocking { model.completeStreaming("", hello, emptyList()) { throw own } } }.exceptionOrNull()
            assertEquals(own.javaClass, seen?.javaClass)
            assertEquals("mine", seen?.message)
        }
    }

    @Test fun `7_16 later Anthropic numbers win, missing ones stay`() = with(Service.Anthropic) {
        answers(events("""{"type":"message_start","message":{"usage":{"input_tokens":3,"cache_read_input_tokens":4,"output_tokens":1}}}""",
            """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"input_tokens":5,"output_tokens":9}}""", """{"type":"message_stop"}"""))
        val usage = ask().usage!!
        assertEquals(listOf(9, 9, 4), listOf(usage.inputTokens, usage.outputTokens, usage.cachedInputTokens))
    }

    @Test fun `a context window that is full counts as cut`() = with(Service.Anthropic) {
        answers(json("""{"content":[],"stop_reason":"model_context_window_exceeded"}"""))
        assertEquals(StopReason.MaxTokens, ask(stream = false).stopReason)
    }

    @Test fun `a finish without an end mark is waited on only shortly when the line stays open`() = everyService {
        val all = service.said("done")
        val upToFinish = if (service == Service.Gemini) listOf(all[0], """{"candidates":[{"finishReason":"STOP"}]}""") else all.take(service.half("done").size + 1)
        answers(events(upToFinish).setHeader("Content-Length", 1_000_000))
        val start = System.nanoTime()
        assertEquals("done", ask().text)
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 4_000)
    }

    /** Gives [size] bytes without holding them. */
    private fun endless(size: Long, letter: Char) = object : okio.Source {
        private val chunk = ByteArray(8192) { letter.code.toByte() }
        private var left = size
        override fun read(sink: Buffer, byteCount: Long): Long {
            if (left <= 0) return -1
            sink.write(chunk)
            left -= chunk.size
            return chunk.size.toLong()
        }
        override fun timeout() = okio.Timeout.NONE
        override fun close() = Unit
    }

    @Test fun `one line and one event of a stream have a largest size`() {
        fun size(source: okio.BufferedSource): Any? = runCatching {
            var seen = 0
            StreamEvents(source, Silence(0) { 0 }, {}, { ModelError.Network(it) }).forEach { seen = it.length; false }
            seen
        }.getOrElse { it }
        assertTrue(size(endless(1L shl 40, 'x').buffer()) is ModelError.BadResponse)
        assertEquals(1_000_000, size(Buffer().writeUtf8("data:${"x".repeat(1_000_000)}")))
        val line = "data:${"x".repeat(1_000_000)}\n"
        val lines = Buffer().apply { repeat(20) { writeUtf8(line) } }
        assertTrue(size(lines) is ModelError.BadResponse)
    }

    @Test fun `a whole answer has a largest size`() = with(Service.Chat) {
        val body = Buffer().writeUtf8("{\"a\":\"").also { b -> val chunk = ByteArray(1 shl 20) { 'x'.code.toByte() }; repeat(65) { b.write(chunk) } }
        answers(MockResponse().setHeader("Content-Type", "application/json").setBody(body))
        assertEquals("The reply is too large", (fails(stream = false) as ModelError.BadResponse).message.orEmpty().substringAfterLast(": "))
    }

    @Test fun `a whole Gemini answer without a finish reason has ended`() = with(Service.Gemini) {
        answers(json("""{"candidates":[{"content":{"parts":[{"text":"x"}]}}]}"""), json("""{"candidates":[{"content":{"parts":[{"functionCall":{"name":"tap","args":{}}}]}}]}"""))
        assertEquals(StopReason.EndTurn, ask(stream = false).stopReason)
        assertEquals(StopReason.ToolUse, ask(stream = false).stopReason)
    }
}
