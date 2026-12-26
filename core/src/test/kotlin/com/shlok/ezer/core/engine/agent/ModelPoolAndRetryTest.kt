package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.GroupStrategy
import com.shlok.ezer.core.model.MemberKey
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelPoolAndRetryTest {
    private fun fakeModel(name: String, block: suspend () -> ModelReply): ChatModel = object : ChatModel {
        override val name: String = name
        override val capabilities = Capabilities(true, true, 128_000, false)
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = block()
    }

    @Test
    fun failoverPolicyDistinguishes429And5xxFromTransient() {
        assertFalse(ModelRetry.isTransient(ModelError.Server(429)))
        assertTrue(FailoverPolicy.canFailover(ModelError.Server(429)))
        assertTrue(ModelRetry.isTransient(ModelError.Server(503)))
        assertTrue(FailoverPolicy.canFailover(ModelError.Server(503)))
        assertFalse(FailoverPolicy.canFailover(ModelError.Server(400)))
        assertTrue(ModelRetry.isTransient(ModelError.RateLimited(1_000L)))
        assertTrue(FailoverPolicy.canFailover(ModelError.RateLimited(1_000L)))
        assertFalse(FailoverPolicy.canFailover(ModelError.ContextTooLong()))
        assertFalse(FailoverPolicy.canFailover(ModelError.TaskLimitReached(100, 100)))
    }

    @Test
    fun poolCapsRetriesToOnePerMemberWhenMultipleCandidatesExist() = runBlocking {
        var primaryCalls = 0
        var backupCalls = 0
        val primary = fakeModel("primary") {
            primaryCalls++
            throw ModelError.Server(502, "bad gateway")
        }
        val backup = fakeModel("backup") {
            backupCalls++
            ModelReply(listOf(Part.Text("ok from backup")), StopReason.EndTurn, null)
        }
        val caller = ModelCaller(
            main = primary,
            fallbacks = listOf(backup),
            retryPolicy = RetryPolicy(maxRetries = 3),
            sleep = {},
        )
        val res = caller.askRouted("sys", emptyList(), emptyList())
        assertEquals(2, primaryCalls) // 1 initial + 1 retry cap
        assertEquals(1, backupCalls)
        assertEquals("backup", res.model.name)
    }

    @Test
    fun stickyTableIsAccessOrderedLru() {
        val sticky = StickyTable(limit = 2)
        val a = MemberKey("p", "a")
        val b = MemberKey("p", "b")
        val c = MemberKey("p", "c")

        sticky.put("s1", a)
        sticky.put("s2", b)
        assertEquals(a, sticky.get("s1")) // touches s1 so s2 is oldest
        sticky.put("s3", c)
        assertEquals(2, sticky.size())
        assertEquals(a, sticky.get("s1"))
        assertNull(sticky.get("s2"))
        assertEquals(c, sticky.get("s3"))
    }

    @Test
    fun stripForeignPrivateRemovesThinkingAndOpaque() {
        val msgs = listOf(
            Message(
                Role.Assistant,
                listOf(
                    Part.Thinking("secret chain", opaque = "op1"),
                    Part.ToolCall("1", "tap", "{}", opaque = "sig"),
                    Part.Text("hello"),
                ),
                Author.Ezer,
            ),
        )
        val cleaned = ForeignPrivate.stripForeignPrivate(msgs)
        assertEquals(1, cleaned.size)
        val parts = cleaned[0].parts
        assertEquals(2, parts.size)
        assertTrue(parts[0] is Part.ToolCall)
        assertNull((parts[0] as Part.ToolCall).opaque)
        assertEquals(Part.Text("hello"), parts[1])
    }

    @Test
    fun rateLimitGovernorRespectsRetryAfterAndResetsOnSuccess() {
        var now = 1_000L
        val gov = RateLimitGovernor(clock = { now })
        val wait = gov.recordRateLimit("prov", 2_500L)
        assertEquals(2_500L, wait)
        assertEquals(2_500L, gov.waitRemainingMs("prov"))
        now += 1_000L
        assertEquals(1_500L, gov.waitRemainingMs("prov"))
        gov.recordSuccess("prov")
        assertEquals(0L, gov.waitRemainingMs("prov"))
    }

    @Test
    fun groupPoolSupportsWeightedAndLeastLatency() {
        val m1 = PoolMember(MemberKey("p", "m1"), fakeModel("m1") { error("unused") }, weight = 3)
        val m2 = PoolMember(MemberKey("p", "m2"), fakeModel("m2") { error("unused") }, weight = 1)
        val health = ModelHealthRegistry()
        health.recordSuccess(m1.key, 500)
        health.recordSuccess(m2.key, 100)

        val least = GroupPool(listOf(m1, m2), GroupStrategy.LeastLatency, health = health, random = { 0.99 })
        assertEquals("m2", least.order().first().key.model)

        val weighted = GroupPool(listOf(m1, m2), GroupStrategy.Weighted)
        val firsts = (1..4).map { weighted.order().first().key.model }
        assertEquals(3, firsts.count { it == "m1" })
        assertEquals(1, firsts.count { it == "m2" })
    }

    @Test
    fun viewForStripsForeignPrivatePerMessageOnly() {
        val modelA = fakeModel("a") { ModelReply(emptyList(), StopReason.EndTurn, null) }
        val modelB = fakeModel("b") { ModelReply(emptyList(), StopReason.EndTurn, null) }
        val caller = ModelCaller(main = modelA, fallbacks = listOf(modelB))

        val msgFromA = Message(
            Role.Assistant,
            listOf(
                Part.Thinking("a-thought", opaque = "a-op"),
                Part.ToolCall("c1", "tap", "{}", opaque = "a-sig"),
                Part.Text("from A"),
            ),
            Author.Ezer,
        )
        val msgFromB = Message(
            Role.Assistant,
            listOf(
                Part.Thinking("b-thought", opaque = "b-op"),
                Part.ToolCall("c2", "tap", "{}", opaque = "b-sig"),
                Part.Text("from B"),
            ),
            Author.Ezer,
        )

        caller.noteReply(msgFromA, 10, null, producer = modelA)
        caller.noteReply(msgFromB, 10, null, producer = modelB)

        val viewForA = caller.viewFor(modelA, listOf(msgFromA, msgFromB))
        // msgFromA keeps its own Thinking and opaque for modelA
        assertEquals(3, viewForA[0].parts.size)
        assertEquals("a-sig", (viewForA[0].parts[1] as Part.ToolCall).opaque)
        // msgFromB is stripped for modelA
        assertEquals(2, viewForA[1].parts.size)
        assertNull((viewForA[1].parts[0] as Part.ToolCall).opaque)
    }

    @Test
    fun rateLimitedSleepsAtLeastGovernorBackoffWindow() = runBlocking {
        var now = 0L
        var calls = 0
        val slept = mutableListOf<Long>()
        val gov = RateLimitGovernor(clock = { now })
        // Pre-record a 4s governor cooldown on the provider
        gov.recordRateLimit("rl-model", 4_000L)

        val model = fakeModel("rl-model") {
            calls++
            if (calls == 1) {
                throw ModelError.RateLimited(retryAfterMs = 1_000L)
            }
            ModelReply(listOf(Part.Text("recovered")), StopReason.EndTurn, null)
        }
        val caller = ModelCaller(
            main = model,
            rateLimits = gov,
            retryPolicy = RetryPolicy(maxRetries = 2, taskWaitBudgetMs = 60_000L),
            clock = { now },
            sleep = { ms -> slept += ms; now += ms },
        )
        val res = caller.askRouted("sys", emptyList(), emptyList())
        assertEquals("recovered", res.reply.parts.filterIsInstance<Part.Text>().first().text)
        assertEquals(1, slept.size)
        assertTrue("Expected wait >= 4000ms, got ${slept[0]}", slept[0] >= 4_000L)
    }
}
