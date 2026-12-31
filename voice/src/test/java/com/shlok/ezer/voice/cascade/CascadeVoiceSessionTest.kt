package com.shlok.ezer.voice.cascade

import com.shlok.ezer.voice.LiveVoiceEvent
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.frontdesk.DeskBrain
import com.shlok.ezer.core.engine.frontdesk.LlmBrain
import com.shlok.ezer.core.engine.frontdesk.ReplyContext
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.engine.model.ConversationMeter
import com.shlok.ezer.core.model.usage.ConversationUsage
import com.shlok.ezer.core.model.usage.UsagePurpose
import com.shlok.ezer.core.model.usage.UsageSink
import com.shlok.ezer.core.model.usage.UsageSource
import com.shlok.ezer.core.engine.model.metered
import com.shlok.ezer.core.engine.model.Pcm16
import com.shlok.ezer.voice.SpeechEvent
import com.shlok.ezer.voice.SpeechSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CascadeVoiceSessionTest {
    /** Recognizes every utterance as the next scripted text once released. */
    private class FakeListen(vararg texts: String) : (FeedRecorder) -> SpeechSession {
        private val queue = ArrayDeque(texts.toList())
        var started = 0
        override fun invoke(feed: FeedRecorder): SpeechSession {
            started++
            feed.start()
            val text = queue.removeFirstOrNull() ?: ""
            return object : SpeechSession {
                val out = Channel<SpeechEvent>(Channel.UNLIMITED)
                override val events: Flow<SpeechEvent> = out.receiveAsFlow()
                override val live = false
                override fun release() {
                    feed.stop()
                    out.trySend(SpeechEvent.Final(text))
                    out.close()
                }
                override fun cancel() { feed.cancel(); out.close() }
            }
        }
    }

    /** Recognizes the utterance as [text], but only when [deliver] is called after it was released. */
    private class LateListen(private val text: String) : (FeedRecorder) -> SpeechSession {
        private val out = Channel<SpeechEvent>(Channel.UNLIMITED)
        override fun invoke(feed: FeedRecorder): SpeechSession {
            feed.start()
            return object : SpeechSession {
                override val events: Flow<SpeechEvent> = out.receiveAsFlow()
                override val live = false
                override fun release() { feed.stop() }
                override fun cancel() { feed.cancel(); out.close() }
            }
        }

        fun deliver() {
            out.trySend(SpeechEvent.Final(text))
            out.close()
        }
    }

    private class ScriptBrain(val onReply: suspend (String, ReplyContext) -> Unit) : DeskBrain {
        val late = mutableListOf<JsonObject>()
        val remembered = mutableListOf<String>()
        val notices = mutableListOf<String>()
        override suspend fun reply(userText: String, ctx: ReplyContext) = onReply(userText, ctx)
        override suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext) {
            late += result
            ctx.say("Late: done.")
        }
        override suspend fun notice(text: String, ctx: ReplyContext) {
            notices += text
            ctx.say("Update: $text")
        }
        override fun remember(assistantText: String) { remembered += assistantText }
        override fun seed(prior: List<Turn>) {}
    }

    private fun TestScope.session(
        brain: DeskBrain,
        listen: (FeedRecorder) -> SpeechSession,
        bargeIn: Boolean = true,
        secondsPerPiece: Int = 1,
        synthMs: Long = 0,
        echoTailMs: Long = 0,
    ): Pair<CascadeVoiceSession, MutableList<LiveVoiceEvent>> {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val session = CascadeVoiceSession(
            brain = brain,
            listen = listen,
            speak = {
                if (synthMs > 0) kotlinx.coroutines.delay(synthMs)
                CascadeVoiceSession.PcmAudioOut(ByteArray(16_000 * 2 * secondsPerPiece), 16_000)
            },
            silenceMs = 500,
            bargeIn = bargeIn,
            dispatcher = dispatcher,
            clock = { testScheduler.currentTime },
            echoTailMs = echoTailMs,
        )
        val events = mutableListOf<LiveVoiceEvent>()
        // Collected in the test's own scope so the test clock runs it; close() ends the flow.
        launch(dispatcher) { session.events.collect { events += it } }
        return session to events
    }

    private fun CascadeVoiceSession.talk(ms: Int, silenceMs: Int = 700) {
        val pcm = Pcm16.toBytes(tone(ms)) + ByteArray(16 * 2 * silenceMs)
        pcm.toList().chunked(640).forEach { sendPcm16(it.toByteArray()) }
    }

    private fun List<LiveVoiceEvent>.kinds() = filterNot { it is LiveVoiceEvent.Audio }.map { it::class.simpleName }

    @Test
    fun `an utterance becomes a transcript, a reply and paced audio`() = runTest {
        val (session, events) = session(ScriptBrain { text, ctx -> ctx.say("You said $text. Anything else?") }, FakeListen("hello"))
        session.talk(400)
        advanceUntilIdle()
        assertEquals(
            listOf(
                "UserSpeaking", "UserSpeechEnded", "UserTranscript", "AssistantAudioStarted",
                "AssistantTranscript", "AssistantTranscript", "AssistantTextEnded", "AssistantAudioEnded",
            ),
            events.kinds(),
        )
        val transcript = events.filterIsInstance<LiveVoiceEvent.UserTranscript>().single()
        assertEquals("hello", transcript.text)
        assertTrue(transcript.isCompleteFinal && transcript.isCurrentTurn)
        assertEquals(
            listOf("You said hello.", "Anything else?"),
            events.filterIsInstance<LiveVoiceEvent.AssistantTranscript>().map { it.delta },
        )
        // Two one-second pieces at 24 kHz, 16-bit.
        assertEquals(2 * 24_000 * 2, events.filterIsInstance<LiveVoiceEvent.Audio>().sumOf { it.pcm.size })
        session.close()
    }

    @Test
    fun `talking over the reply interrupts it`() = runTest {
        val (session, events) = session(
            ScriptBrain { _, ctx -> ctx.say("One. Two. Three. Four.") }, FakeListen("first", "second"), secondsPerPiece = 4,
        )
        session.talk(400)
        advanceUntilIdle()
        assertTrue(events.any { it is LiveVoiceEvent.AssistantAudioStarted })
        events.clear()
        session.talk(600)
        advanceUntilIdle()
        val kinds = events.kinds()
        assertEquals("AssistantInterrupted", kinds.first())
        assertTrue(kinds.indexOf("UserSpeaking") > 0)
        assertEquals("second", events.filterIsInstance<LiveVoiceEvent.UserTranscript>().single().text)
        session.close()
    }

    @Test
    fun `without barge-in speech during the reply is ignored`() = runTest {
        val listen = FakeListen("first", "second")
        val (session, events) = session(
            ScriptBrain { _, ctx -> ctx.say("One. Two. Three. Four.") }, listen, bargeIn = false, secondsPerPiece = 4,
        )
        session.talk(400)
        advanceUntilIdle()
        events.clear()
        session.talk(600)
        advanceUntilIdle()
        assertFalse(events.any { it is LiveVoiceEvent.UserSpeaking || it is LiveVoiceEvent.AssistantInterrupted })
        assertEquals(1, listen.started)
        session.close()
    }

    @Test
    fun `input stays the assistant's echo until playback really ends plus the line echo tail`() = runTest {
        val listen = FakeListen("first", "second")
        val (session, _) = session(ScriptBrain { _, ctx -> ctx.say("One.") }, listen, bargeIn = false, echoTailMs = 600)
        session.talk(400)
        advanceUntilIdle()
        advanceTimeBy(2_000)
        session.playbackPending(1_000)
        session.talk(600)
        runCurrent()
        assertEquals(1, listen.started)
        advanceTimeBy(1_000 + 600 + 1)
        session.talk(600)
        runCurrent()
        assertEquals(2, listen.started)
        session.close()
    }

    @Test
    fun `the echo tail only shapes input and never reports a finished reply as interrupted`() = runTest {
        val listen = FakeListen("first", "second")
        val (session, events) = session(ScriptBrain { _, ctx -> ctx.say("One.") }, listen, echoTailMs = 600)
        session.talk(400)
        advanceUntilIdle()
        advanceTimeBy(1_200)
        events.clear()
        session.talk(600)
        runCurrent()
        assertEquals(2, listen.started)
        assertTrue(events.any { it is LiveVoiceEvent.UserSpeaking })
        assertFalse(events.any { it is LiveVoiceEvent.AssistantInterrupted })
        session.close()
    }

    @Test
    fun `tool calls surface as function calls and their results are spoken`() = runTest {
        val brain = ScriptBrain { text, ctx ->
            val result = ctx.callTool("ezer_request", JsonObject(mapOf("utterance" to JsonPrimitive(text))))
            ctx.say("Result: ${result?.get("result")?.jsonPrimitive?.content}.")
        }
        val (session, events) = session(brain, FakeListen("open the camera"))
        session.talk(400)
        advanceUntilIdle()
        val call = events.filterIsInstance<LiveVoiceEvent.FunctionCall>().single()
        assertEquals("ezer_request", call.name)
        assertEquals("open the camera", call.arguments["utterance"]?.jsonPrimitive?.content)
        assertTrue(session.sendToolResult(call.callId, JsonObject(mapOf("result" to JsonPrimitive("opened")))))
        advanceUntilIdle()
        assertEquals("Result: opened.", events.filterIsInstance<LiveVoiceEvent.AssistantTranscript>().single().delta)
        session.close()
    }

    @Test
    fun `a result that arrives after the user moved on is answered as its own turn`() = runTest {
        val waiting = CompletableDeferred<Unit>()
        val brain = ScriptBrain { text, ctx ->
            if (text == "start a task") {
                waiting.complete(Unit)
                ctx.callTool("ezer_request", JsonObject(emptyMap()))
            }
        }
        val (session, events) = session(brain, FakeListen("start a task", "thanks"))
        session.talk(400)
        advanceUntilIdle()
        val call = events.filterIsInstance<LiveVoiceEvent.FunctionCall>().single()
        session.talk(400)
        advanceUntilIdle()
        assertTrue(session.sendToolResult(call.callId, JsonObject(mapOf("result" to JsonPrimitive("done")))))
        advanceUntilIdle()
        assertEquals(1, brain.late.size)
        assertEquals("Late: done.", events.filterIsInstance<LiveVoiceEvent.AssistantTranscript>().last().delta)
        session.close()
    }

    @Test
    fun `greeting is spoken verbatim and remembered`() = runTest {
        val brain = ScriptBrain { _, _ -> }
        val (session, events) = session(brain, FakeListen())
        assertTrue(session.sendGreeting("Hello, this is Ezer."))
        advanceUntilIdle()
        assertEquals(listOf("Hello, this is Ezer."), brain.remembered)
        assertEquals("Hello, this is Ezer.", events.filterIsInstance<LiveVoiceEvent.AssistantTranscript>().single().delta)
        session.close()
    }

    @Test
    fun `callee talking before the greeting is audible does not cancel it`() = runTest {
        val brain = ScriptBrain { _, ctx -> ctx.say("Reply.") }
        val (session, events) = session(brain, FakeListen("hey"), synthMs = 3_000)
        assertTrue(session.sendGreeting("Hello, this is Ezer."))
        runCurrent()
        session.talk(400)
        advanceUntilIdle()
        assertFalse(events.any { it is LiveVoiceEvent.AssistantInterrupted })
        val said = events.filterIsInstance<LiveVoiceEvent.AssistantTranscript>().map { it.delta }
        assertEquals(listOf("Hello, this is Ezer.", "Reply."), said)
        session.close()
    }

    @Test
    fun `a reply that is ready while the greeting is still playing does not cut it off`() = runTest {
        val brain = ScriptBrain { _, ctx -> ctx.say("Reply.") }
        val listen = LateListen("hey")
        val (session, events) = session(brain, listen, secondsPerPiece = 4, synthMs = 1_000)
        assertTrue(session.sendGreeting("Hello, this is Ezer."))
        runCurrent()
        session.talk(400)
        advanceTimeBy(1_500)
        assertTrue(events.any { it is LiveVoiceEvent.AssistantAudioEnded })
        listen.deliver()
        advanceUntilIdle()
        assertEquals("hey", events.filterIsInstance<LiveVoiceEvent.UserTranscript>().single().text)
        assertFalse(
            "the reply must not interrupt the greeting that is still playing",
            events.any { it is LiveVoiceEvent.AssistantInterrupted },
        )
        val said = events.filterIsInstance<LiveVoiceEvent.AssistantTranscript>().map { it.delta }
        assertEquals(listOf("Hello, this is Ezer.", "Reply."), said)
        events.clear()
        session.talk(600)
        runCurrent()
        assertEquals("AssistantInterrupted", events.kinds().first())
        session.close()
    }

    @Test
    fun `talking over the greeting interrupts it`() = runTest {
        val brain = ScriptBrain { _, ctx -> ctx.say("Reply.") }
        val (session, events) = session(brain, FakeListen("hold on"), secondsPerPiece = 4)
        assertTrue(session.sendGreeting("Hello, this is Ezer."))
        advanceTimeBy(1_000)
        assertTrue(events.any { it is LiveVoiceEvent.AssistantAudioEnded })
        events.clear()
        session.talk(600)
        advanceUntilIdle()
        val kinds = events.kinds()
        assertEquals("AssistantInterrupted", kinds.first())
        assertTrue(kinds.indexOf("UserSpeaking") > 0)
        assertEquals("hold on", events.filterIsInstance<LiveVoiceEvent.UserTranscript>().single().text)
        session.close()
    }

    @Test
    fun `muted input never opens a turn`() = runTest {
        val listen = FakeListen("x")
        val (session, events) = session(ScriptBrain { _, _ -> }, listen)
        session.setMuted(true)
        session.talk(400)
        advanceUntilIdle()
        assertEquals(0, listen.started)
        assertTrue(events.isEmpty())
        session.close()
    }

    @Test
    fun `noticeWaitsForCurrentReply`() = runTest {
        val midway = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val brain = ScriptBrain { _, ctx ->
            ctx.say("One. ")
            midway.complete(Unit)
            resume.await()
            ctx.say("Two.")
        }
        val (session, events) = session(brain, FakeListen("hello"))
        session.talk(400)
        advanceUntilIdle()
        assertTrue(midway.isCompleted)
        assertTrue(session.sendNotice("The booking is done."))
        advanceUntilIdle()
        assertTrue(brain.notices.isEmpty())
        resume.complete(Unit)
        advanceUntilIdle()
        assertFalse(events.any { it is LiveVoiceEvent.AssistantInterrupted })
        assertEquals(listOf("The booking is done."), brain.notices)
        assertEquals(
            listOf("One.", "Two.", "Update: The booking is done."),
            events.filterIsInstance<LiveVoiceEvent.AssistantTranscript>().map { it.delta.trim() },
        )
        session.close()
    }

    @Test
    fun `a cue goes to the brain as a note and is answered in its own words`() = runTest {
        val brain = ScriptBrain { _, _ -> }
        val (session, events) = session(brain, FakeListen())
        assertTrue(session.sendCue("Owner replied seven."))
        advanceUntilIdle()
        assertEquals(listOf("Owner replied seven."), brain.notices)
        assertEquals("Update: Owner replied seven.", events.filterIsInstance<LiveVoiceEvent.AssistantTranscript>().joinToString("") { it.delta }.trim())
        session.close()
    }

    @Test
    fun `a notice with nothing being said starts right away`() = runTest {
        val brain = ScriptBrain { _, _ -> }
        val (session, events) = session(brain, FakeListen())
        assertTrue(session.sendNotice("Started."))
        advanceUntilIdle()
        assertEquals("Update: Started.", events.filterIsInstance<LiveVoiceEvent.AssistantTranscript>().single().delta)
        session.close()
    }

    @Test
    fun `a notice waits while the user is still speaking`() = runTest {
        val brain = ScriptBrain { text, ctx -> ctx.say("You said $text.") }
        val (session, events) = session(brain, FakeListen("hello"))
        session.talk(400, silenceMs = 0)
        advanceUntilIdle()
        assertTrue(session.sendNotice("The booking is done."))
        advanceUntilIdle()
        assertTrue(brain.notices.isEmpty())
        session.talk(0, silenceMs = 700)
        advanceUntilIdle()
        assertEquals(
            listOf("You said hello.", "Update: The booking is done."),
            events.filterIsInstance<LiveVoiceEvent.AssistantTranscript>().map { it.delta.trim() },
        )
        session.close()
    }

    @Test
    fun `a notice cut off by barge-in reports it was not spoken, queued ones wait`() = runTest {
        val brain = ScriptBrain { _, _ -> }
        val (session, _) = session(brain, FakeListen("wait"), secondsPerPiece = 4)
        val ends = mutableListOf<Pair<String, Boolean>>()
        assertTrue(session.sendNotice("First. Second. Third.") { ends += "first" to it })
        assertTrue(session.sendNotice("Later.") { ends += "later" to it })
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf("First. Second. Third."), brain.notices)
        session.talk(600)
        advanceUntilIdle()
        assertEquals(listOf("first" to false, "later" to true), ends)
        session.close()
    }

    @Test
    fun `a greeting prepared ahead is played without synthesizing again`() = runTest {
        val synthesized = mutableListOf<String>()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val session = CascadeVoiceSession(
            brain = ScriptBrain { _, _ -> }, listen = FakeListen(),
            speak = { synthesized += it; CascadeVoiceSession.PcmAudioOut(ByteArray(16_000 * 2), 16_000) },
            silenceMs = 500, bargeIn = true, dispatcher = dispatcher, clock = { testScheduler.currentTime },
        )
        val events = mutableListOf<LiveVoiceEvent>()
        launch(dispatcher) { session.events.collect { events += it } }
        session.prepareSpeech("Hello. Is now a good time?")
        advanceUntilIdle()
        assertEquals(listOf("Hello.", "Is now a good time?"), synthesized)
        assertTrue(session.sendGreeting("Hello. Is now a good time?"))
        advanceUntilIdle()
        assertEquals(2, synthesized.size)
        assertEquals(listOf("Hello.", "Is now a good time?"), events.filterIsInstance<LiveVoiceEvent.AssistantTranscript>().map { it.delta })
        assertEquals(2 * 24_000 * 2, events.filterIsInstance<LiveVoiceEvent.Audio>().sumOf { it.pcm.size })
        session.close()
    }

    @Test
    fun `with streaming speech the first piece streams and the rest are synthesized ahead`() = runTest {
        val streamed = mutableListOf<String>()
        val synthesized = mutableListOf<String>()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val session = CascadeVoiceSession(
            brain = ScriptBrain { _, ctx -> ctx.say("One. Two. Three.") }, listen = FakeListen("hi"),
            speak = { synthesized += it; CascadeVoiceSession.PcmAudioOut(ByteArray(16_000 * 2), 16_000) },
            silenceMs = 500, bargeIn = true, dispatcher = dispatcher, clock = { testScheduler.currentTime },
            speakStream = { piece ->
                kotlinx.coroutines.flow.flow {
                    streamed += piece
                    repeat(2) { emit(CascadeVoiceSession.PcmAudioOut(ByteArray(16_000), 16_000)) }
                }
            },
        )
        val events = mutableListOf<LiveVoiceEvent>()
        launch(dispatcher) { session.events.collect { events += it } }
        session.talk(400)
        advanceUntilIdle()
        assertEquals(listOf("One."), streamed)
        assertEquals(listOf("Two.", "Three."), synthesized)
        assertEquals(listOf("One.", "Two.", "Three."), events.filterIsInstance<LiveVoiceEvent.AssistantTranscript>().map { it.delta })
        assertEquals(3 * 24_000 * 2, events.filterIsInstance<LiveVoiceEvent.Audio>().sumOf { it.pcm.size })
        session.close()
    }

    @Test
    fun `a notice spoken to the end reports it was spoken`() = runTest {
        val (session, _) = session(ScriptBrain { _, _ -> }, FakeListen())
        val ends = mutableListOf<Boolean>()
        assertTrue(session.sendNotice("Done.") { ends += it })
        advanceUntilIdle()
        assertEquals(listOf(true), ends)
        session.close()
    }

    @Test
    fun `closing the call ends unspoken notices as not spoken`() = runTest {
        val midway = CompletableDeferred<Unit>()
        val brain = ScriptBrain { _, ctx -> midway.complete(Unit); kotlinx.coroutines.awaitCancellation() }
        val (session, _) = session(brain, FakeListen("hello"))
        session.talk(400)
        advanceUntilIdle()
        val ends = mutableListOf<Boolean>()
        assertTrue(session.sendNotice("Queued.") { ends += it })
        session.close()
        advanceUntilIdle()
        assertEquals(listOf(false), ends)
    }

    @Test
    fun `typed text is answered like an utterance`() = runTest {
        val brain = ScriptBrain { text, ctx -> ctx.say("You typed $text.") }
        val (session, events) = session(brain, FakeListen())
        assertTrue(session.sendUserText("hello"))
        advanceUntilIdle()
        assertEquals("You typed hello.", events.filterIsInstance<LiveVoiceEvent.AssistantTranscript>().single().delta)
        session.close()
    }

    @Test
    fun `metered brain inside session records tokens and latest request when meter is supplied`() = runTest {
        var totals = ConversationUsage()
        val meter = ConversationMeter { change -> totals = change(totals) }
        val model = object : StreamingChatModel {
            override val name = "voice-main"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 16_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = error("unused")
            override suspend fun completeStreaming(
                system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
            ): ModelReply {
                onText("Hi there.")
                return ModelReply(listOf(Part.Text("Hi there.")), StopReason.EndTurn, Usage(90, 10, 45, cacheReported = true))
            }
        }.metered(UsageSource("p1", "Provider", "voice-main", UsagePurpose.Main), UsageSink { _, _ -> })
        val dispatcher = StandardTestDispatcher(testScheduler)
        val session = CascadeVoiceSession(
            brain = LlmBrain(model, "You are Ezer", emptyList()),
            listen = FakeListen("hello"),
            speak = { CascadeVoiceSession.PcmAudioOut(ByteArray(16_000 * 2), 16_000) },
            silenceMs = 500,
            bargeIn = true,
            dispatcher = dispatcher,
            clock = { testScheduler.currentTime },
            meter = meter,
        )
        session.talk(400)
        advanceUntilIdle()
        assertEquals(90L, totals.input)
        assertEquals(10L, totals.output)
        assertEquals(45L, totals.cached)
        assertEquals("voice-main", totals.latest?.model)
        assertEquals(1, totals.latest?.step)
        assertTrue(totals.latest!!.instructions > 0)
        assertTrue(totals.latest!!.dialogue > 0)
        session.close()
    }
}
