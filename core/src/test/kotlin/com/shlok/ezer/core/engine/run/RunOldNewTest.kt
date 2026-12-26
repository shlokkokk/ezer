package com.shlok.ezer.core.engine.run

import com.shlok.ezer.core.engine.run.record.LegacyEvents as NewLegacyEvents
import com.shlok.ezer.core.engine.run.record.RunEvent as NewRunEvent
import com.shlok.ezer.core.engine.run.record.RunSummary as NewRunSummary
import com.shlok.ezer.core.run.ChannelCommands as OldChannelCommands
import com.shlok.ezer.core.run.ChannelMarkup as OldChannelMarkup
import com.shlok.ezer.core.run.ChannelPairing as OldChannelPairing
import com.shlok.ezer.core.run.ChannelText as OldChannelText
import com.shlok.ezer.core.run.ResourceScope as OldResourceScope
import com.shlok.ezer.core.run.record.LegacyEvents as OldLegacyEvents
import com.shlok.ezer.core.run.record.RunEvent as OldRunEvent
import com.shlok.ezer.core.run.record.RunSummary as OldRunSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class RunOldNewTest {
    @Test
    fun channelCommandsMatchOldBehavior() {
        val rng = Random(42)
        val samples = listOf(
            "stop", " STOP ", "stop task", "cancel", "cancel task", "stop all", "/stop", "/cancel",
            "1", " 1 ", "\u0661", "\u06F1", "2", "yes", "stop please", "", "   ", "hello",
        )
        for (i in 0 until 200) {
            val s = samples[rng.nextInt(samples.size)]
            assertEquals("isStop($s)", OldChannelCommands.isStop(s), ChannelCommands.isStop(s))
            assertEquals("isApproval($s)", OldChannelCommands.isApproval(s), ChannelCommands.isApproval(s))
        }
    }

    @Test
    fun channelPairingMatchesOldBehavior() {
        assertEquals(OldChannelPairing.ALPHABET, ChannelPairing.ALPHABET)
        assertEquals(OldChannelPairing.COMMAND, ChannelPairing.COMMAND)
        assertEquals(OldChannelPairing.CODE_LENGTH, ChannelPairing.CODE_LENGTH)
        assertEquals(OldChannelPairing.TELEGRAM_CODE_LENGTH, ChannelPairing.TELEGRAM_CODE_LENGTH)
        assertEquals(OldChannelPairing.START, ChannelPairing.START)

        val rng = Random(1337)
        repeat(200) {
            val len = if (rng.nextBoolean()) 6 else 9
            val code = ChannelPairing.generate(len, rng)
            assertEquals(len, code.length)
            assertEquals(OldChannelPairing.command(code), ChannelPairing.command(code))
            val inputs = listOf("!pair $code", "/pair $code", "pair $code", "PAIR $code", "!pair 000", "hello", "/start $code", "/start")
            for (input in inputs) {
                assertEquals("parse($input)", OldChannelPairing.parse(input), ChannelPairing.parse(input))
                assertEquals("isPairing($input)", OldChannelPairing.isPairingCommand(input), ChannelPairing.isPairingCommand(input))
                assertEquals("matches($input)", OldChannelPairing.matches(input, code), ChannelPairing.matches(input, code))
                assertEquals("startPayload($input)", OldChannelPairing.startPayload(input), ChannelPairing.startPayload(input))
                assertEquals("isStart($input)", OldChannelPairing.isStartCommand(input), ChannelPairing.isStartCommand(input))
            }
        }
    }

    @Test
    fun channelTextSplitMatchesOldForRandomInputs() {
        val rng = Random(99)
        val pieces = listOf("word ", "sentence. ", "line\n", "para\n\n", "😀 ", "naïve ", "abc")
        repeat(150) {
            val text = buildString { repeat(rng.nextInt(1, 25)) { append(pieces[rng.nextInt(pieces.size)]) } }
            val maxLen = rng.nextInt(10, 60)
            val old = OldChannelText.split(text, maxLen, keepIndent = false)
            val new = ChannelText.split(text, maxLen, keepIndent = false)
            assertEquals("split mismatch for maxLen=$maxLen text=$text", old, new)
        }
        val slack = "a < b & c > d\n> quote <tag>"
        assertEquals(
            OldChannelText.format(slack, OldChannelMarkup.SlackMrkdwn),
            ChannelText.format(slack, ChannelMarkup.SlackMrkdwn),
        )
    }

    @Test
    fun legacyEventsAndRunSummaryMatchOld() {
        val jsons = listOf(
            """{"type":"screen_text","atMs":1,"step":1,"names":["hi"]}""",
            """{"type":"screen_saved","atMs":2,"mediaId":3,"step":1,"place":"p"}""",
            """{"type":"observed","atMs":3,"step":1,"text":"ok"}""",
        )
        for (raw in jsons) {
            val el = Json.parseToJsonElement(raw)
            assertEquals(OldLegacyEvents.upgrade(el), NewLegacyEvents.upgrade(el))
        }

        val oldSum = OldRunSummary("r1", "", startedAtMs = 0L)
            .with(OldRunEvent.TaskStarted(10L, "goal", "m"))
            .with(OldRunEvent.ModelReply(20L, 2, "t", tool = null, argsJson = null, inputTokens = 5, outputTokens = 3, cachedTokens = 1))
            .with(OldRunEvent.TaskEnded(30L, "succeeded", "ok"))
        val newSum = NewRunSummary("r1", "", startedAtMs = 0L)
            .with(NewRunEvent.TaskStarted(10L, "goal", "m"))
            .with(NewRunEvent.ModelReply(20L, 2, "t", inputTokens = 5, outputTokens = 3, cachedTokens = 1))
            .with(NewRunEvent.TaskEnded(30L, "succeeded", "ok"))
        assertEquals(oldSum.goal, newSum.goal)
        assertEquals(oldSum.steps, newSum.steps)
        assertEquals(oldSum.inputTokens, newSum.inputTokens)
        assertEquals(oldSum.outputTokens, newSum.outputTokens)
        assertEquals(oldSum.cachedTokens, newSum.cachedTokens)
        assertEquals(oldSum.endedAtMs, newSum.endedAtMs)
        assertEquals(oldSum.outcome, newSum.outcome)
    }

    @Test
    fun resourceScopeLifoOrderMatchesOld() = runBlocking {
        val oldOrder = ArrayList<Int>()
        val newOrder = ArrayList<Int>()
        val oldScope = OldResourceScope()
        val newScope = ResourceScope()
        for (i in 1..5) {
            oldScope.acquire(Dispatchers.Unconfined, { oldOrder.add(it) }) { i }
            newScope.acquire(Dispatchers.Unconfined, { newOrder.add(it) }) { i }
        }
        oldScope.close()
        newScope.close()
        assertEquals(oldOrder, newOrder)
    }
}
