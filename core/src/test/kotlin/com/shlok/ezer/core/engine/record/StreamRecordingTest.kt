package com.shlok.ezer.core.engine.record

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.engine.model.OpenAiCompatModel
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.Usage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class StreamRecordingTest {
    @get:Rule val temp = TemporaryFolder()

    private val caps = Capabilities(toolCalls = true, vision = false, contextTokens = 32_000, reasoning = false)
    private val hello = listOf(Message(Role.User, listOf(Part.Text("hi")), Author.User))

    private class Stream(override val capabilities: Capabilities, val say: suspend ((String) -> Unit) -> ModelReply) : StreamingChatModel {
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = say {}
        override suspend fun completeStreaming(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit) = say(onText)
    }

    /** What the caller of a model sees: the pieces, then a reply or an error. */
    private data class Seen(val pieces: List<String>, val reply: ModelReply?, val error: String?)

    private suspend fun ask(model: ChatModel): Seen {
        val pieces = mutableListOf<String>()
        return try {
            Seen(pieces, (model as StreamingChatModel).completeStreaming("s", hello, emptyList(), pieces::add), null)
        } catch (e: ModelError) {
            Seen(pieces, null, "${e::class.simpleName} ${e.message}")
        }
    }

    private fun recordingOf(elapsed: () -> Long = { 0L }, use: (RunRecorder) -> Unit): Recording {
        val file = File(temp.newFolder(), "run.jsonl")
        RunRecorder(file, "stream", elapsed = elapsed).use(use)
        return Recording.read(file)
    }

    private fun answer(text: String, stop: StopReason = StopReason.EndTurn) = ModelReply(if (text.isEmpty()) emptyList() else listOf(Part.Text(text)), stop, null)

    /** Records what [say] does and checks that the replay shows the same. */
    private fun same(say: suspend ((String) -> Unit) -> ModelReply): Seen {
        lateinit var live: Seen
        val recording = recordingOf { tape -> runBlocking { live = ask(tape.model("main") { Stream(caps, say) }) } }
        val replay = RunReplay(recording)
        assertEquals(live, runBlocking { ask(replay.model("main")) })
        replay.finish()
        return live
    }

    private fun event(data: String) = "data: $data\n\n"

    /** The same through a real model connection. */
    private fun sameOverHttp(response: MockResponse): Seen = MockWebServer().use { server ->
        server.enqueue(response.setHeader("Content-Type", "text/event-stream"))
        server.start()
        lateinit var live: Seen
        val recording = recordingOf { tape ->
            val model = tape.model("main") { OpenAiCompatModel(server.url("/v1").toString().trimEnd('/'), "k", "m", caps, OkHttpClient()) }
            runBlocking { live = ask(model) }
        }
        val replay = RunReplay(recording)
        assertEquals(live, runBlocking { ask(replay.model("main")) })
        replay.finish()
        live
    }

    @Test fun aReplyCutInTheMiddleOfACharacterOnTheWay() {
        val body = event("""{"choices":[{"delta":{"content":"Grüße 😀"}}]}""") + event("""{"choices":[{"delta":{"content":" 你好"},"finish_reason":"stop"}]}""") + event("[DONE]")
        val seen = sameOverHttp(MockResponse().setBody(body).throttleBody(3, 1, TimeUnit.MILLISECONDS))
        assertEquals(listOf("Grüße 😀", "Grüße 😀 你好"), seen.pieces)
    }

    @Test fun aPieceThatEndsWithHalfACharacter() {
        val half = "Hi \uD83D"
        val seen = same { show -> show(half); show("Hi 😀"); answer("Hi 😀") }
        assertEquals(listOf(half, "Hi 😀"), seen.pieces)
    }

    @Test fun toolArgumentsArriveInPieces() {
        val seen = sameOverHttp(MockResponse().setBody(
            event("""{"choices":[{"delta":{"content":"Look","tool_calls":[{"index":0,"id":"c1","function":{"name":"phone_","arguments":"{\"re"}}]}}]}""") +
                event("""{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"name":"tap","arguments":"f\":\"@e1\"}"}}]},"finish_reason":"tool_calls"}]}""") + event("[DONE]")))
        assertEquals(listOf(Part.Text("Look"), Part.ToolCall("c1", "phone_tap", """{"ref":"@e1"}""")), seen.reply!!.parts)
    }

    @Test fun twoToolCallsAtOnce() {
        val seen = sameOverHttp(MockResponse().setBody(
            event("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"wait","arguments":"{}"}},{"index":1,"id":"c2","function":{"name":"phone_back","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}""") +
                event("[DONE]")))
        assertEquals(listOf("wait", "phone_back"), seen.reply!!.parts.map { (it as Part.ToolCall).name })
    }

    @Test fun aReplyWithoutAnEndMarker() {
        val seen = sameOverHttp(MockResponse().setBody(event("""{"choices":[{"delta":{"content":"Half of"}}]}""")))
        assertEquals(listOf("Half of"), seen.pieces)
        assertTrue("$seen", seen.error.orEmpty().startsWith("StreamCut"))
    }

    @Test fun anEmptyReply() {
        val seen = same { answer("") }
        assertEquals(Seen(emptyList(), ModelReply(emptyList(), StopReason.EndTurn, null), null), seen)
    }

    @Test fun anErrorAfterSomeText() {
        val seen = same { show -> show("The answer"); show("The answer is"); throw ModelError.Server(503, "busy") }
        assertEquals(listOf("The answer", "The answer is"), seen.pieces)
        assertTrue(seen.error!!, "503" in seen.error!! && "busy" in seen.error!!)
    }

    @Test fun textThatStartsAgain() {
        assertEquals(listOf("One", "", "Two"), same { show -> show("One"); show(""); show("Two"); answer("Two") }.pieces)
    }

    @Test fun everythingOfAReplyIsKept() {
        val parts = listOf(Part.Thinking("think", "sig"), Part.Text("a"), Part.ToolCall("c", "wait", "{\"broken", "opaque"))
        assertEquals(ModelReply(parts, StopReason.MaxTokens, Usage(10, 5, 3, 2, true)), same { ModelReply(parts, StopReason.MaxTokens, Usage(10, 5, 3, 2, true)) }.reply)
    }

    @Test fun aVerySlowReplyKeepsItsWaitingTimes() = runTest {
        val file = File(temp.newFolder(), "run.jsonl")
        RunRecorder(file, "slow", elapsed = { currentTime }).use { tape ->
            ask(tape.model("main") { Stream(caps) { show -> delay(200_000); show("One"); delay(400_000); show("One two"); delay(5); answer("One two") } })
        }
        val paced = RunReplay(Recording.read(file), pace = true)
        val began = currentTime
        assertEquals(listOf("One", "One two"), ask(paced.model("main")).pieces)
        assertEquals(600_005L, currentTime - began)
        val fast = currentTime
        ask(RunReplay(Recording.read(file)).model("main"))
        assertEquals(0L, currentTime - fast)
    }

    @Test fun stoppingInTheMiddle() = runTest {
        val file = File(temp.newFolder(), "run.jsonl")
        RunRecorder(file, "stopped").use { tape ->
            val job = launch { ask(tape.model("main") { Stream(caps) { show -> show("Let me"); awaitCancellation() } }) }
            runCurrent()
            job.cancel()
            job.join()
        }
        val recording = Recording.read(file)

        val replay = RunReplay(recording)
        val pieces = mutableListOf<String>()
        var stopped = false
        val job = launch {
            try { (replay.model("main") as StreamingChatModel).completeStreaming("s", hello, emptyList(), pieces::add) } catch (e: CancellationException) { stopped = true; throw e }
        }
        runCurrent()
        job.cancel()
        job.join()
        assertTrue(stopped)
        assertEquals(listOf("Let me"), pieces)
        replay.finish()

        val patient = RunReplay(recording, stopWaitMs = 1_000)
        val message = mismatch { ask(patient.model("main")) }
        assertTrue(message, "nobody stopped it" in message)
    }

    private suspend fun mismatch(run: suspend () -> Unit): String =
        try { run(); throw IllegalStateException("No difference was found") } catch (e: ReplayMismatch) { e.message!! }
}
