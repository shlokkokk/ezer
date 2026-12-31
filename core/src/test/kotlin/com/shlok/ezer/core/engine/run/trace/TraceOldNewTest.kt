package com.shlok.ezer.core.engine.run.trace

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.BearerToken
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.tool.Verb
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import kotlin.random.Random
import com.shlok.ezer.core.engine.model.AnthropicModel as NewAnthropic
import com.shlok.ezer.core.engine.model.GeminiModel as NewGemini
import com.shlok.ezer.core.engine.model.OpenAiCompatModel as NewChat
import com.shlok.ezer.core.engine.model.ResponsesModel as NewResponses
import com.shlok.ezer.core.model.AnthropicModel as OldAnthropic
import com.shlok.ezer.core.model.GeminiModel as OldGemini
import com.shlok.ezer.core.model.OpenAiCompatModel as OldChat
import com.shlok.ezer.core.model.ResponsesModel as OldResponses
import com.shlok.ezer.core.run.trace.TraceStore as OldStore

/** The same task recorded by both, over a real connection: the same list, the same texts, the same file for other programs. */
class TraceOldNewTest {
    @get:Rule val temp = TemporaryFolder()
    private val http = OkHttpClient()
    private val sees = Capabilities(toolCalls = true, vision = true, contextTokens = 100_000, reasoning = false)

    /** One recorded task, whichever part records it. */
    private interface Recorder {
        suspend fun ask(step: Int, change: String?, messages: List<Message>, stream: Boolean): ModelReply
        fun tool(step: Int, name: String, id: String)
        fun event(e: RunEvent)
        fun end()
        fun shown(): String
    }

    private val verb: (String?) -> Verb? = { when (it) { "phone_type_text" -> Verb.TypeText; "ask_user" -> Verb.AskUser; "phone_command" -> Verb.PhoneCommand; else -> null } }

    private fun oldRecorder(dir: File, byteLimit: Int, model: ChatModel): Recorder {
        val store = OldStore(dir, byteLimit)
        val trace = store.start("task")!!
        return object : Recorder {
            override suspend fun ask(step: Int, change: String?, messages: List<Message>, stream: Boolean) =
                trace.modelCall(step, model, verb, change, messages) { if (stream) (model as StreamingChatModel).completeStreaming(RULES, messages, emptyList()) {} else model.complete(RULES, messages, emptyList()) }
            override fun tool(step: Int, name: String, id: String) = trace.toolStarted(step, name, id, T0)
            override fun event(e: RunEvent) = trace.event(e)
            override fun end() = store.finish(trace)
            override fun shown(): String {
                val archive = store.archive("task")!!
                return show(archive.rows().map { listOf(it.id, it.name, it.step, it.attempt, it.status, it.input, it.cached, it.output, it.difference, it.contextChange, it.captured, it.toolCallId) }) { body -> bytes { archive.save(it, body) } } +
                    archive.rows().joinToString("\n") { row -> pages { archive.bodyPage(row.id, it, 700)?.let { page -> page.text to page.hasMore } } }
            }
        }
    }

    private fun newRecorder(dir: File, byteLimit: Int, model: ChatModel): Recorder {
        val store = TraceStore(dir, byteLimit)
        val trace = store.start("task")!!
        return object : Recorder {
            override suspend fun ask(step: Int, change: String?, messages: List<Message>, stream: Boolean) =
                trace.modelCall(step, model, verb, change, messages) { if (stream) (model as StreamingChatModel).completeStreaming(RULES, messages, emptyList()) {} else model.complete(RULES, messages, emptyList()) }
            override fun tool(step: Int, name: String, id: String) = trace.toolStarted(step, name, id, T0)
            override fun event(e: RunEvent) = trace.event(e)
            override fun end() = store.finish(trace)
            override fun shown() = newShown(store)
        }
    }

    private fun newShown(store: TraceStore): String {
        val archive = store.archive("task")!!
        return show(archive.rows().map { listOf(it.id, it.name, it.step, it.attempt, it.status, it.input, it.cached, it.output, it.difference, it.contextChange, it.captured, it.toolCallId) }) { body -> bytes { archive.save(it, body) } } +
            archive.rows().joinToString("\n") { row -> pages { archive.bodyPage(row.id, it, 700)?.let { page -> page.text to page.hasMore } } }
    }

    private fun bytes(write: (ByteArrayOutputStream) -> Unit) = ByteArrayOutputStream().also(write).toByteArray()

    private fun pages(page: (Int) -> Pair<String, Boolean>?): String {
        val text = StringBuilder()
        while (true) {
            val (more, hasMore) = page(text.length) ?: return "nothing"
            text.append(more)
            if (!hasMore) return text.toString()
        }
    }

    /** Ids and times are different every time. */
    private fun show(rows: List<List<Any?>>, save: (Boolean) -> ByteArray): String {
        val names = rows.mapIndexed { i, row -> row[0] as String to "span$i" }
        fun named(text: String) = names.fold(text) { all, (id, name) -> all.replace(id, name) }
        val packet = ExportTraceServiceRequest.parseFrom(save(false))
        val order = packet.getResourceSpans(0).getScopeSpans(0).spansList.withIndex().associate { (i, span) -> span.spanId to i }
        val spans = packet.getResourceSpans(0).getScopeSpans(0).spansList.joinToString("\n") { span ->
            "${span.name} ${span.kind} ${span.status.code} under ${order[span.parentSpanId]} flags ${span.flags} " +
                span.attributesList.map { "${it.key}=${it.value.toString().substringAfter('\n').replace('\n', ' ')}" }.sorted() + span.eventsList.map { e -> e.name + e.attributesList.map { it.value.stringValue } }
        }
        val zip = StringBuilder()
        ZipInputStream(save(true).inputStream()).use { files -> while (true) { val entry = files.nextEntry ?: break; zip.append(entry.name).append('\n'); if (entry.name != "trace.pb") zip.append(files.readBytes().decodeToString()) } }
        return rows.joinToString("\n") { named(it.toString()) } + "\n" + spans + "\n" + named(zip.toString()) + packet.getResourceSpans(0).resource + packet.getResourceSpans(0).getScopeSpans(0).scope
    }

    private class Life(seed: Int, val limited: Boolean) {
        val dice = Random(seed)
        fun <T> one(vararg from: T): T = from[dice.nextInt(from.size)]
        fun words(): String = one(
            "open the shop", "my password: hunter22 ok", "code is 482913", "https://bob:pw@a.test/x?token=abc#z", "Authorization: Basic abc\nnext", "data:image/png;base64,aGFsbG8=", "x".repeat(300),
            "line one\nline two", "PRIVATE sk-abcdefghijklmnop1234", "\"quoted\" \\ text", "ज़रूर", "a long story ".repeat(if (limited) 100 else 3_000), "",
        )
        fun result(): String = one(
            """{"ok":true,"password":"hunter2","text":"${one("a", "b")}"}""", """{"ok":false,"error":"none"}""", "plain words", """{"output":"private words","n":[1,2,{"token":"t"}]}""", """[1,"code 1234"]""", """{ "ok" : true }""",
        )
        fun arguments(): String = one("""{"text":"private"}""", "{}", """{"command":"ls -l"}""", """{ "a" : [1, 2] }""", """{"question":"which?"}""")
    }

    private fun talk(life: Life): MutableList<Message> = mutableListOf(Message(Role.User, listOf(Part.Text("goal " + life.words())), Author.User))

    private fun answer(kind: Int, life: Life, whole: Boolean): MockResponse {
        fun json(text: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(text)
        if (!whole) return when (life.dice.nextInt(3)) {
            0 -> json("""{"error":{"message":"bad thing token=abc sk-abcdefghijklmnop1234","type":"x"}}""").setResponseCode(life.one(400, 401, 500, 429))
            1 -> json("<html>no</html>").setResponseCode(502)
            else -> json("""{"error":{"message":"${"long words ".repeat(if (life.limited) 100 else 4_000)}"}}""").setResponseCode(500)
        }
        val said = life.one("fine", "code 123456 for you", "see https://a.test/?q=1", "word ".repeat(if (life.limited) 300 else 9_000))
        val input = life.dice.nextInt(1, 5_000)
        val call = life.dice.nextBoolean()
        return json(when (kind) {
            0 -> """{"choices":[{"message":{"role":"assistant","content":"$said"${if (call) ""","tool_calls":[{"id":"c9","type":"function","function":{"name":"phone_type_text","arguments":"{\"text\":\"private\"}"}}]""" else ""}},"finish_reason":"${if (call) "tool_calls" else "stop"}"}],"usage":{"prompt_tokens":$input,"completion_tokens":3${life.one("", ",\"prompt_tokens_details\":{\"cached_tokens\":7}")}}}"""
            1 -> """{"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"$said"}]}${if (call) """,{"type":"function_call","call_id":"c9","name":"tap","arguments":"{}"}""" else ""}],"usage":{"input_tokens":$input,"input_tokens_details":{"cached_tokens":0},"output_tokens":3}}"""
            2 -> """{"content":[{"type":"text","text":"$said"}${if (call) """,{"type":"tool_use","id":"c9","name":"ask_user","input":{"q":"x"}}""" else ""}],"stop_reason":"${if (call) "tool_use" else "end_turn"}","usage":{"input_tokens":$input,"cache_read_input_tokens":20,"output_tokens":3}}"""
            else -> """{"candidates":[{"content":{"parts":[{"text":"$said"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":$input,"candidatesTokenCount":3,"cachedContentTokenCount":0}}"""
        })
    }

    private suspend fun live(seed: Int, kind: Int, server: MockWebServer, recorder: Recorder, log: MutableList<String>) {
        val life = Life(seed, seed % 5 == 0)
        val messages = talk(life)
        var step = 0
        repeat(life.dice.nextInt(1, 7)) {
            step++
            if (life.dice.nextInt(12) == 0) recorder.event(RunEvent.State(T0, "tools_opened", ""))
            repeat(6) { server.enqueue(answer(kind, life, whole = true)) }
            if (life.dice.nextInt(4) == 0) { drain(server); repeat(6) { server.enqueue(answer(kind, Life(seed * 31 + step, seed % 5 == 0), whole = false)) } }
            val outcome = try { recorder.ask(step, life.one(null, null, "history_rewritten folded=2"), messages.toList(), life.dice.nextBoolean()).stopReason.toString() } catch (e: ModelError) { e::class.simpleName!! }
            drain(server)
            log += outcome
            val id = "call_$step"
            val tool = life.one("phone_type_text", "phone_command", "ask_user", "tap", "my tool!")
            if (life.dice.nextInt(5) > 0) recorder.tool(step, tool, id)
            if (life.dice.nextInt(6) > 0) recorder.event(RunEvent.ToolResult(T0 + 50, step, tool, life.result().let { if (life.dice.nextInt(5) == 0) it.take(12) else it }, null, null, durationMs = 40, callId = life.one(id, id, null), source = life.one("model", "model", "app")))
            if (life.dice.nextInt(5) == 0) messages.removeAt(life.dice.nextInt(messages.size)) else {
                messages += Message(Role.Assistant, listOf(Part.Text(life.words()), Part.ToolCall(id, tool, life.arguments())), Author.Ezer)
                messages += Message(Role.Tool, listOf(Part.ToolResult(id, life.result(), false)) + if (life.dice.nextInt(3) == 0) listOf(Part.Image("aGFsbG8" + life.dice.nextInt(9), width = 20, height = 30)) else emptyList(), Author.Ezer)
            }
            if (messages.isEmpty() || messages.first().role != Role.User) { messages.clear(); messages += talk(life) }
        }
        if (life.dice.nextInt(6) > 0) recorder.event(RunEvent.TaskEnded(T0, life.one("succeeded", "failed", "cancelled"), ""))
        recorder.end()
    }

    private fun drain(server: MockWebServer) { server.dispatcher = okhttp3.mockwebserver.QueueDispatcher() }

    @Test fun aTaskIsRecordedTheSame() = runBlocking {
        val seen = HashMap<String, Int>()
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/").toString().trimEnd('/')
            val old = listOf(OldChat(url, "key", "chat", sees, http), OldResponses(url, BearerToken.fixed("key"), "resp", sees, http), OldAnthropic(url, "key", "claude", sees, http), OldGemini(url, "key", "gem ini", sees, http))
            val new = listOf(NewChat(url, "key", "chat", sees, http), NewResponses(url, BearerToken.fixed("key"), "resp", sees, http), NewAnthropic(url, "key", "claude", sees, http), NewGemini(url, "key", "gem ini", sees, http))
            for (seed in 0 until 240) {
                val kind = seed % 4
                val limit = if (seed % 5 == 0) Random(seed).nextInt(500, 90_000) else 8 * 1024 * 1024
                val before = oldRecorder(temp.newFolder(), limit, old[kind])
                val folder = temp.newFolder()
                val now = newRecorder(folder, limit, new[kind])
                val oldLog = mutableListOf<String>()
                val newLog = mutableListOf<String>()
                live(seed, kind, server, before, oldLog)
                live(seed, kind, server, now, newLog)
                if (oldLog != newLog) { seen.merge("model differs", 1, Int::plus); continue }
                val shown = now.shown()
                val shownBefore = before.shown()
                // The old rules for secrets ran out of depth at a long value and ended the recording.
                if ("capture_error" in shownBefore && "capture_error" !in shown) { seen.merge("old gave up", 1, Int::plus); continue }
                if (seed % 5 == 0) assertEquals("task $seed", shownBefore, shown) else assertEquals("task $seed", shortened(shownBefore), shortened(shown))
                // Traces of the old app stay readable, and an older app reads new ones.
                assertEquals("task $seed read by the old part", shown, oldShown(OldStore(folder)))
                for (word in listOf("partial", "truncated", "run_cancelled", "unfinished_spans", "block_size_limit", "run_body_limit", "append ", "removed ", "same", "[attachment]", "http.response.status_code", "execute_tool other", "\"sha256\""))
                    if (word in shown) seen.merge(word, 1, Int::plus)
            }
        }
        println("traces: $seen")
        assertTrue("$seen", (seen["model differs"] ?: 0) < 12 && (seen["old gave up"] ?: 0) < 80 && seen.size > 10)
    }

    /** A long text ends at another word than before, its end mark is not cut any more, and a call behind it is kept. */
    private fun shortened(shown: String) = shown.replace(Regex("(?:word word word|a long story a long|long words long)[^\\n]*(?:\\n(?:\\{\"type\":\"function_call\"[^\\n]*\\n)?\\n?\\[truncated])?"), "LONG")

    private fun oldShown(store: OldStore): String {
        val archive = store.archive("task")!!
        return show(archive.rows().map { listOf(it.id, it.name, it.step, it.attempt, it.status, it.input, it.cached, it.output, it.difference, it.contextChange, it.captured, it.toolCallId) }) { body -> bytes { archive.save(it, body) } } +
            archive.rows().joinToString("\n") { row -> pages { archive.bodyPage(row.id, it, 700)?.let { page -> page.text to page.hasMore } } }
    }

    private companion object {
        const val T0 = 1_780_000_000_000L
        const val RULES = "You are an assistant. token=abc"
    }
}
