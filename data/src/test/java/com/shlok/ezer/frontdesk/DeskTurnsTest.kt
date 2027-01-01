package com.shlok.ezer.frontdesk

import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.DeskTurnSink
import com.shlok.ezer.chat.DeskTurns
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.talk.DeskTurn
import com.shlok.ezer.core.engine.frontdesk.DeskBrain
import com.shlok.ezer.core.engine.frontdesk.DeskLedger
import com.shlok.ezer.core.engine.frontdesk.DeskTaskPort
import com.shlok.ezer.core.engine.frontdesk.DeskToolExecutor
import com.shlok.ezer.core.engine.frontdesk.DispatchOutcome
import com.shlok.ezer.core.engine.frontdesk.ReplyContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class DeskTurnsTest {
    @get:Rule val tmp = TemporaryFolder()

    private open class NoPort : DeskTaskPort {
        override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?): DispatchOutcome = DispatchOutcome.Failed("none")
        override fun state(taskId: String): StateFlow<TaskState>? = null
        override fun queuePosition(taskId: String): Int? = null
        override fun steer(taskId: String, words: String) = false
        override fun answer(taskId: String, words: String) = false
        override fun cancel(taskId: String) = false
    }

    private class SaysBrain(val words: String) : DeskBrain {
        val seeded = mutableListOf<List<Turn>>()
        override suspend fun reply(userText: String, ctx: ReplyContext) { ctx.say(words) }
        override suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext) {}
        override suspend fun notice(text: String, ctx: ReplyContext) {}
        override fun remember(assistantText: String) {}
        override fun seed(prior: List<Turn>) { seeded += prior }
    }

    private fun TestScope.turns(store: ConversationStore, port: DeskTaskPort = NoPort()) = DeskTurns(
        store, { id, words -> DeskToolExecutor(port, DeskLedger(), words, { 0L }, id) }, { _, _ -> },
        backgroundScope, StandardTestDispatcher(testScheduler),
    )

    @Test fun externalWriteFailureIsVisibleWithoutLosingLocalUiFallback() = runTest {
        val line = turns(ConversationStore(tmp.newFile())).line("c")
        val turn = Turn("question", "answer", DeskTurn.STATUS, via = "Claude")
        val failure = runCatching { line.persist(turn) }.exceptionOrNull()
        assertEquals(true, failure is java.io.IOException)
        line.persist(turn.copy(via = null))
    }

    @Test fun externalPersistOfDeletedConversationFailsWhileChatPersistStaysSilent() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn("old words", "old reply", DeskTurn.STATUS))
        val turns = turns(store)
        runCurrent()
        val line = turns.line("c")
        store.delete("c")
        val external = Turn("question", "answer", DeskTurn.STATUS, via = "Claude")
        val failure = runCatching { line.persist(external) }.exceptionOrNull()
        assertTrue(failure is java.io.IOException)
        line.persist(external.copy(via = null))
        assertTrue(store.turns("c").isEmpty())
    }

    @Test fun everyEntryGetsTheSameLineSoOneConversationHasOneQueue() = runTest {
        val turns = turns(ConversationStore(tmp.newFolder()))
        assertSame(turns.line("c"), turns.line("c"))
        assertSame(turns.line("c").queue, turns.line("c").queue)
    }

    @Test fun wordsFromAnotherAssistantAreStoredWithWhereTheyCameFrom() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn("at Ezer said in", "good", DeskTurn.STATUS))
        val line = turns(store).line("c")
        val brain = SaysBrain("OK,I will check.")
        val outcome = line.queue.withLock { line.reply(brain, "compare three robot vacuums for me", "desk-1", 5L, object : DeskTurnSink {}, via = "Claude") }
        assertEquals("OK,I will check.", outcome.spoken)
        val saved = store.turns("c").single { it.runId == "desk-1" }
        assertEquals("Claude", saved.via)
        assertEquals("compare three robot vacuums for me", saved.userText)
        assertEquals("OK,I will check.", saved.outcome)
        assertEquals(listOf("at Ezer said in"), brain.seeded.single().map { it.userText })
    }

    
    private class RoundsBrain(val rounds: List<String>) : DeskBrain {
        override suspend fun reply(userText: String, ctx: ReplyContext) {
            rounds.forEachIndexed { i, words -> if (i > 0) ctx.nextRound(); if (words.isNotEmpty()) ctx.say(words) }
        }
        override suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext) {}
        override suspend fun notice(text: String, ctx: ReplyContext) {}
        override fun remember(assistantText: String) {}
        override fun seed(prior: List<Turn>) {}
    }

    @Test fun endlessTextIsNeitherShownNorSaved() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val line = turns(store).line("c")
        val live = mutableListOf<String>()
        val sink = object : DeskTurnSink { override suspend fun said(now: String) { live += now } }
        line.queue.withLock { line.reply(SaysBrain("I'll send it now. -in-progress" + "-in".repeat(200)), "send hi to Sam", "d1", 1L, sink) }
        assertEquals("I'll send it now.", live.last())
        assertEquals("I'll send it now.", store.turns("c").single().outcome)
    }

    @Test fun aTurnKeepsTheWordsOfTheLastRoundThatSpoke() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val line = turns(store).line("c")
        val live = mutableListOf<String>()
        val sink = object : DeskTurnSink { override suspend fun said(now: String) { live += now } }
        suspend fun turn(id: String, vararg rounds: String) =
            line.queue.withLock { line.reply(RoundsBrain(rounds.toList()), "look at my profile", id, 1L, sink) }.spoken
        assertEquals("already started:o'clock“me”go to the profile,read nickname and stats.", turn("d1", "I will carry on from here.", "", "already started:o'clock“me”go to the profile,read nickname and stats."))
        assertEquals("good,I will check.", turn("d2", "good,I will check.", ""))
        assertEquals("already started:o'clock“me”go to the profile,read nickname and stats.", store.turns("c").single { it.runId == "d1" }.outcome)
        assertEquals("already started:o'clock“me”go to the profile,read nickname and stats.", live[1])
    }

    private class BreaksOff(val starts: Boolean) : DeskBrain {
        override suspend fun reply(userText: String, ctx: ReplyContext) {
            ctx.say("I will open it.")
            if (starts) ctx.callTool(com.shlok.ezer.core.engine.frontdesk.DeskTools.DISPATCH, buildJsonObject {
                put("words", JsonPrimitive("open it")); put("title", JsonPrimitive("Open it"))
            })
            throw com.shlok.ezer.core.model.ModelError.RateLimited(null)
        }
        override suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext) {}
        override suspend fun notice(text: String, ctx: ReplyContext) {}
        override fun remember(assistantText: String) {}
        override fun seed(prior: List<Turn>) {}
    }

    /** The user saw "couldn't reply" under work that was running. */
    @Test fun aReplyThatBreaksOffFailsOnlyWhenNoWorkWasStarted() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val port = object : NoPort() {
            override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?) = DispatchOutcome.Started("t1")
        }
        val line = turns(store, port).line("c")
        val sink = object : DeskTurnSink {}
        val started = line.queue.withLock { line.reply(BreaksOff(starts = true), "open it", "d1", 1L, sink) }
        assertEquals(1, started.tasks.size)
        assertEquals(null, started.failure)
        assertEquals(null, DeskTurn.failure(store.turns("c").single { it.runId == "d1" }))
        val nothing = line.queue.withLock { line.reply(BreaksOff(starts = false), "open it", "d2", 2L, sink) }
        assertTrue(nothing.failure!!.isNotBlank())
    }

    @Test fun deletingAConversationDropsLateRepliesAndStartsAFreshLineWhenTheIdIsReused() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn("old words", "old reply", DeskTurn.STATUS))
        val turns = turns(store)
        runCurrent()
        val stale = turns.line("c")
        assertEquals(0L, stale.epoch)

        store.delete("c")
        val fresh = turns.line("c")
        assertNotSame(stale, fresh)
        assertTrue(fresh.epoch > stale.epoch)
        stale.persist(Turn("late reply", "old", DeskTurn.STATUS))
        assertTrue(store.turns("c").isEmpty())

        store.append("c", Turn("scheduled result", "Good morning", "succeeded"), runEpoch = store.epoch("c"))
        stale.persist(Turn("late reply", "old", DeskTurn.STATUS))
        fresh.persist(Turn("new words", "new reply", DeskTurn.STATUS))
        assertEquals(listOf("scheduled result", "new words"), store.turns("c").map { it.userText })
        assertSame(fresh, turns.line("c"))
    }
}
