package com.shlok.ezer.voice.cascade

import com.shlok.ezer.voice.LiveVoiceEvent
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.frontdesk.DeskBrain
import com.shlok.ezer.core.engine.frontdesk.ReplyContext
import com.shlok.ezer.core.engine.model.Pcm16
import com.shlok.ezer.voice.SpeechEvent
import com.shlok.ezer.voice.SpeechSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CascadeVoicePlannerTest {
    private class Listen(vararg texts: String) : (FeedRecorder) -> SpeechSession {
        private val queue = ArrayDeque(texts.toList())
        override fun invoke(feed: FeedRecorder): SpeechSession {
            feed.start()
            val text = queue.removeFirstOrNull() ?: ""
            return object : SpeechSession {
                val out = Channel<SpeechEvent>(Channel.UNLIMITED)
                override val events: Flow<SpeechEvent> = out.receiveAsFlow()
                override val live = false
                override fun release() { feed.stop(); out.trySend(SpeechEvent.Final(text)); out.close() }
                override fun cancel() { feed.cancel(); out.close() }
            }
        }
    }

    private class Brain(val answer: String) : DeskBrain {
        val replied = mutableListOf<String>()
        val heard = mutableListOf<String>()
        val remembered = mutableListOf<String>()
        override suspend fun reply(userText: String, ctx: ReplyContext) { replied += userText; ctx.say(answer) }
        override suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext) {}
        override suspend fun notice(text: String, ctx: ReplyContext) {}
        override fun remember(assistantText: String) { remembered += assistantText }
        override fun heard(userText: String) { heard += userText }
        override fun seed(prior: List<Turn>) {}
    }

    private class Planner(val decision: PlannedTurn) : TurnPlanner {
        val said = mutableListOf<String>()
        val prepared = mutableListOf<String>()
        override fun bind(prepare: (String) -> Unit) { prepare("prepared words."); prepared += "prepared words." }
        override suspend fun turn(heard: String) = decision
        override fun said(text: String) { said += text }
        override fun close() {}
    }

    private val synthesized = mutableListOf<String>()

    private fun TestScope.session(brain: DeskBrain, listen: Listen, planner: TurnPlanner? = null, marks: List<String> = emptyList()):
        Pair<CascadeVoiceSession, MutableList<LiveVoiceEvent>> {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val session = CascadeVoiceSession(
            brain = brain, listen = listen,
            speak = { synthesized += it; CascadeVoiceSession.PcmAudioOut(ByteArray(16_000), 16_000) },
            silenceMs = 500, bargeIn = true, dispatcher = dispatcher, clock = { testScheduler.currentTime },
            planner = planner, ignoreMarks = marks,
        )
        val events = mutableListOf<LiveVoiceEvent>()
        launch(dispatcher) { session.events.collect { events += it } }
        return session to events
    }

    private fun CascadeVoiceSession.talk() {
        val pcm = Pcm16.toBytes(tone(400)) + ByteArray(16 * 2 * 700)
        pcm.toList().chunked(640).forEach { sendPcm16(it.toByteArray()) }
    }

    private fun List<LiveVoiceEvent>.spoken() = filterIsInstance<LiveVoiceEvent.AssistantTranscript>().joinToString("") { it.delta }

    @Test
    fun `a prepared line is spoken without asking the model and both sides are remembered`() = runTest {
        val brain = Brain("model words.")
        val planner = Planner(PlannedTurn.Say("prepared words."))
        val (session, events) = session(brain, Listen("has a table"), planner)
        advanceUntilIdle()
        assertTrue("prepared words." in synthesized)
        session.talk()
        advanceUntilIdle()
        assertEquals("prepared words.", events.spoken())
        assertEquals(emptyList<String>(), brain.replied)
        assertEquals(listOf("has a table"), brain.heard)
        assertEquals(listOf("prepared words."), brain.remembered)
        assertEquals(listOf("prepared words."), planner.said)
        assertEquals(1, synthesized.count { it == "prepared words." })
        session.close()
    }

    @Test
    fun `a quiet turn says nothing but keeps what was heard`() = runTest {
        val brain = Brain("model words.")
        val (session, events) = session(brain, Listen("mm"), Planner(PlannedTurn.Quiet))
        session.talk()
        advanceUntilIdle()
        assertEquals("", events.spoken())
        assertEquals(listOf("mm"), brain.heard)
        assertEquals(emptyList<String>(), brain.replied)
        session.close()
    }

    @Test
    fun `a live turn speaks the filler then the model's reply`() = runTest {
        val brain = Brain("there is a table at 7:30.")
        val planner = Planner(PlannedTurn.Live("mm, let me look."))
        val (session, events) = session(brain, Listen("when is there a table"), planner)
        session.talk()
        advanceUntilIdle()
        assertEquals("mm, let me look.there is a table at 7:30.", events.spoken())
        assertEquals(listOf("when is there a table"), brain.replied)
        assertEquals(listOf("mm, let me look. there is a table at 7:30."), planner.said)
        session.close()
    }

    @Test
    fun `a reply that starts with the ignore mark is not spoken`() = runTest {
        val (session, events) = session(Brain("[ignore]"), Listen("Max, turn the TV down a bit"), marks = listOf("[ignore]", "[ignore]"))
        session.talk()
        advanceUntilIdle()
        assertEquals("", events.spoken())
        session.close()
    }

    @Test
    fun `replies that only look like the mark at first are still spoken`() = runTest {
        val (session, events) = session(Brain("[pause] OK."), Listen("hello"), marks = listOf("[ignore]"))
        session.talk()
        advanceUntilIdle()
        assertEquals("[pause] OK.", events.spoken())
        session.close()
    }
}
