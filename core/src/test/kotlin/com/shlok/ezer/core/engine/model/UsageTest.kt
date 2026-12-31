package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.model.usage.ConversationUsage
import com.shlok.ezer.core.model.usage.UsageCounts
import com.shlok.ezer.core.model.usage.UsageKey
import com.shlok.ezer.core.model.usage.UsagePurpose
import com.shlok.ezer.core.model.usage.UsageRow
import com.shlok.ezer.core.model.usage.UsageSink
import com.shlok.ezer.core.model.usage.UsageSource
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val HOUR = 3_600_000L

class UsageTest {
    @get:Rule val folder = TemporaryFolder()
    private val file get() = folder.root.resolve("usage-v1.json")
    private val source = UsageSource("p", "Service", "m", UsagePurpose.Main)
    private val proactive = source.copy(purpose = UsagePurpose.Proactive)
    private var time = 1_000 * HOUR
    private var zone = ZoneId.of("UTC")
    private fun ledger(keepDays: Int = 400) = UsageLedger(file, { time }, 3_600_000, keepDays) { zone }

    private class Notes : UsageSink {
        val all = ArrayList<Pair<Usage?, Int>>()
        override fun record(source: UsageSource, usage: Usage?) = record(source, usage, 1)
        override fun record(source: UsageSource, usage: Usage?, httpAttempts: Int) { all += usage to httpAttempts }
    }

    @Test fun `what is written can be read, also by the old rows of seven numbers`() {
        ledger().apply { record(source, Usage(10, 5, 3)); record(source, null, 2); record(proactive.copy(model = "a\"b\\ü"), Usage(1, 1)); flush() }
        val rows = ledger().snapshot()
        assertEquals(listOf(UsageCounts(10, 5, 3, 3, 2), UsageCounts(1, 1, 0, 1, 0)), rows.rows.map { it.counts })
        assertEquals(mapOf("p" to "Service"), rows.providerNames)
        assertEquals("a\"b\\ü", rows.rows[1].key.model)
        file.writeText("""{"version":1,"names":{"p":"N"},"keys":[{"provider":"p","model":"m","purpose":"main"}],"rows":[[999,0,1,2,0,1,0],[999,0,1,2,0,1,0,1800000]]}""")
        assertEquals(listOf(UsageRow(999, UsageKey("p", "m", UsagePurpose.Main), UsageCounts(2, 4, 0, 2, 0))), ledger().snapshot().rows)
    }

    @Test fun `9_1_G a file that is cut anywhere gives what can be read and stays beside`() {
        ledger().apply { repeat(5) { time += HOUR; record(source, Usage(10, 5)) }; flush() }
        val whole = file.readText()
        val rows = Regex("\\[\\d[^\\]]*]").findAll(whole).map { it.range.last + 1 }.toList()
        assertEquals(5, rows.size)
        for (cut in 1 until whole.length) {
            folder.root.listFiles()!!.forEach { it.delete() }
            file.writeText(whole.take(cut))
            val read = ledger()
            assertEquals("cut at $cut", rows.count { it <= cut }, read.snapshot().rows.size)
            assertEquals("cut at $cut", whole.take(cut), folder.root.listFiles()!!.single { "corrupt" in it.name }.readText())
            read.record(source, Usage(1, 1)); read.flush()
            assertTrue(ledger().snapshot().rows.sumOf { it.counts.input } >= rows.count { it <= cut } * 10L + 1)
        }
    }

    @Test fun `one bad row does not cost the others`() {
        file.writeText("""{"version":1,"names":{},"keys":[{"provider":"p","model":"m","purpose":"new"},{"model":"x"}],"rows":[[1,0,1,1,0,1,0],[1,7,1,1,0,1,0],["x"],[2,1,1,1,0,1,0],[3,0,-5,1,0,1,0],[4,0,1,1,0,1,0]]}""")
        assertEquals(listOf(1L, 4L), ledger().snapshot().rows.map { it.hour })
    }

    @Test fun `7_54 a day may begin inside an hour`() {
        zone = ZoneId.of("Asia/Kolkata")
        // Midnight there is half past six in the evening here.
        time = Instant.parse("2026-03-01T18:20:00Z").toEpochMilli()
        val one = ledger()
        one.record(proactive, Usage(100, 0))
        assertEquals(100, one.proactiveTokensToday())
        time += 20 * 60_000
        assertEquals(0, one.proactiveTokensToday())
        one.record(proactive, Usage(7, 0)); one.record(source, Usage(1_000, 0))
        assertEquals(7, one.proactiveTokensToday())
        assertEquals(1, one.proactiveCallsToday())
        assertEquals("still one bar", 1, one.snapshot().rows.count { it.key.purpose == UsagePurpose.Proactive })
        one.flush()
        assertEquals(7, ledger().proactiveTokensToday())
        zone = ZoneId.of("UTC")
        assertEquals("another zone, another day", 107, one.proactiveTokensToday())
    }

    @Test fun `old hours go and every record is seen`() {
        val one = ledger(keepDays = 1)
        one.record(source, Usage(1, 1))
        val before = one.version.value
        time += 26 * HOUR
        one.record(source.copy(providerId = "q", providerName = "Q"), Usage(1, 1))
        assertTrue(one.version.value > before)
        one.flush()
        assertEquals(mapOf("q" to "Q"), ledger().snapshot().providerNames)
    }

    @Test fun `a file that cannot be read now is not written over`() {
        file.mkdirs()
        val one = ledger()
        one.record(source, Usage(5, 0)); one.flush()
        assertTrue(file.isDirectory)
        file.delete()
        one.record(source, Usage(5, 0)); one.flush()
        assertEquals(10, ledger().snapshot().rows.single().counts.input)
    }

    @Test fun `7_52 every request counts, also the one that is stopped`() = runBlocking {
        val sink = Notes()
        var saved = ConversationUsage()
        val tally = RunUsageTally()
        val everything = ConversationMeter { change -> saved = change(saved) } + tally
        Fake(Service.Chat).use { fake ->
            fake.answers(json("""{"error":{"message":"Unknown parameter: 'max_tokens'"}}""", 400), json(Service.Chat.whole("x")))
            withContext(everything) { fake.model.metered(source, sink).complete("S", hello, emptyList()) }
            assertEquals(listOf<Pair<Usage?, Int>>(null to 2), sink.all)
            fake.answers(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            repeat(2) { fake.request() }
            val job = async(everything) { fake.model.metered(source, sink).complete("S", hello, emptyList()) }
            withContext(kotlinx.coroutines.Dispatchers.IO) { fake.request() }
            job.cancelAndJoin()
            assertEquals(null to 1, sink.all.last())
        }
        assertEquals(3, tally.event(0).httpCalls)
        assertTrue(saved.partial)
    }

    @Test fun `7_52 a call that never left counts nothing`() = runBlocking {
        val sink = Notes()
        Fake(Service.Chat, Options(headers = mapOf("x" to "\n"))).use { fake ->
            assertTrue(runCatching { fake.model.metered(source, sink).complete("S", hello, emptyList()) }.isFailure)
        }
        assertTrue(sink.all.isEmpty())
    }

    @Test fun `7_53 a broken answer was paid, a refused call was not`() = runBlocking {
        val tally = RunUsageTally(limit = 1_000_000)
        Fake(Service.Chat).use { fake ->
            fake.answers(json("{}", 401))
            withContext(tally) { runCatching { fake.model.metered(source, Notes()).complete("S", hello, emptyList()) } }
            assertEquals(0, tally.spent)
            fake.answers(events(Service.Chat.half("abc")))
            withContext(tally) { runCatching { (fake.model.metered(source, Notes()) as StreamingChatModel).completeStreaming("S", hello, listOf(tap)) {} } }
            assertTrue("${tally.spent}", tally.spent > 5)
        }
    }

    private class Plain(val reply: suspend () -> ModelReply) : ChatModel {
        override val name = "plain"
        override val capabilities: Capabilities = testCaps
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = reply()
    }

    @Test fun `8_12 the limit holds, also when the service reports nothing`() = runBlocking {
        val tally = RunUsageTally(limit = 100)
        var calls = 0
        val model = Plain { calls++; ModelReply(listOf(text("x".repeat(400))), StopReason.EndTurn, null) }.metered(source, Notes())
        val error = withContext(tally) { runCatching { repeat(5) { model.complete("S", hello, emptyList()) } }.exceptionOrNull() }
        assertTrue("$error", error is ModelError.TaskLimitReached)
        assertEquals(1, calls)
    }

    @Test fun `7_55 a counter that breaks does not break the call`() = runBlocking {
        val sink = object : UsageSink {
            override fun record(source: UsageSource, usage: Usage?) = error("full")
            override fun record(source: UsageSource, usage: Usage?, httpAttempts: Int) = error("full")
        }
        val reply = ModelReply(listOf(text("x")), StopReason.EndTurn, Usage(1, 1))
        val model = Plain { reply }.metered(source, sink)
        assertSame(reply, withContext(ConversationMeter { error("full") }) { model.complete("S", hello, emptyList()) })
        val forbidden = IllegalStateException("no")
        assertSame(forbidden, runCatching { Plain { reply }.metered(source, sink) { throw forbidden }.complete("S", hello, emptyList()) }.exceptionOrNull())
    }

    @Test fun `only the main call shows what fills the window`() = runBlocking {
        var saved = ConversationUsage()
        val meter = ConversationMeter { change -> saved = change(saved) }
        val model = Plain { ModelReply(emptyList(), StopReason.EndTurn, Usage(100, 1, 50, cacheReported = true)) }.metered(source, Notes())
        withContext(meter) { model.complete("S", hello, emptyList()) }
        assertNull(saved.latest)
        withContext(meter + ConversationMeter.MainRequest(4)) { model.complete("System", hello + Message(com.shlok.ezer.core.model.Role.User, listOf(text(com.shlok.ezer.core.engine.agent.context.ContextBuilder.envelope(com.shlok.ezer.core.engine.agent.context.ContextKind.RuntimeState, "s", "now"))), com.shlok.ezer.core.model.Author.Ezer), listOf(tap)) }
        val latest = saved.latest!!
        assertEquals(4, latest.step)
        assertEquals(0.5, saved.cacheRate!!, 0.0)
        assertTrue("$latest", latest.runtime > 0 && latest.instructions > 0 && latest.dialogue > 0)
    }

    @Test fun `the daily budget by tokens and by calls`() {
        assertNull(ProactiveBudget.exhausted(199_999, 799, 200_000))
        assertEquals(ProactiveBudget.Limit.Tokens, ProactiveBudget.exhausted(200_000, 0, 200_000))
        assertEquals(ProactiveBudget.Limit.Calls, ProactiveBudget.exhausted(0, 800, 200_000))
        assertEquals(ProactiveBudget.Limit.Tokens, ProactiveBudget.triageExhausted(160_000, 0, 200_000))
        assertEquals(200L, ProactiveBudget.callLimit(10_000))
        for (odd in listOf(null, 0L, -1L, 9_999L, 100_000_001L)) assertEquals(ProactiveBudget.DEFAULT_DAILY_LIMIT, ProactiveBudget.limitOf(odd))
        val error = failure { ProactiveBudget.check(0, 200_000, 800) } as ModelError.ProactiveBudgetExceeded
        assertTrue(error.byCalls)
        assertNull(TaskLimit.saved(0))
        assertEquals(100_000L, TaskLimit.saved(100_000))
    }
}
