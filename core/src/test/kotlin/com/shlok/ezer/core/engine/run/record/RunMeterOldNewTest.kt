package com.shlok.ezer.core.engine.run.record

import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunMetrics
import com.shlok.ezer.core.run.record.StepTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class RunMeterOldNewTest {
    private fun <T> Random.maybe(value: () -> T): T? = if (nextInt(4) == 0) null else value()

    /** A record with everything that can stand in one, also what should not. [oneCallAStep]: no two calls of the model share a step. */
    private fun record(r: Random, oneCallAStep: Boolean): List<RunEvent> {
        var at = r.nextLong(0, 5_000)
        val out = mutableListOf<RunEvent>()
        if (r.nextInt(12) > 0) out += RunEvent.TaskStarted(at, "goal ".repeat(r.nextInt(30)), "m")
        repeat(r.nextInt(12)) { n ->
            val step = if (oneCallAStep) n + 1 else r.nextInt(1, 5)
            at += r.nextLong(-50, 4_000)
            if (r.nextBoolean()) out += RunEvent.ModelReply(at, step, "t", "x", "{}", r.maybe { r.nextInt(9_000) }, r.maybe { r.nextInt(900) }, r.maybe { r.nextInt(900) },
                r.nextLong(-5, 3_000), role = listOf(null, "light", "main", "light_rejected").random(r), retryWaitMs = r.nextLong(-5, 500), repliedAtMs = r.maybe { at - r.nextLong(0, 900) })
            if (r.nextInt(5) > 0) {
                val call = listOf("c$step", "", null).random(r)
                val inner = List(if (r.nextInt(3) == 0) r.nextInt(1, 4) else 0) { listOf("c$step.${it + 1}", "s$it", null).random(r) }
                for (id in inner) done(r, out, at, step, id, listOf("batch", "script").random(r))
                done(r, out, at, step, call, listOf("model", "model", "replay").random(r))
            }
            if (r.nextInt(15) == 0) out += RunEvent.OutcomeJudged(at, listOf("done", "partial", "not_possible").random(r))
            if (r.nextInt(15) == 0) out += RunEvent.ModelCalls(at, r.nextInt(9), 0, r.nextLong(999), r.nextLong(999), 0, httpCalls = r.maybe { 4 })
            if (r.nextInt(15) == 0) out += RunEvent.TaskEnded(at, listOf("succeeded", "failed", "unverified").random(r), "a", r.maybe { "steps" })
            if (r.nextInt(30) == 0) out += RunEvent.TaskStarted(at, "again", "m")
        }
        return out
    }

    private fun done(r: Random, out: MutableList<RunEvent>, at: Long, step: Int, call: String?, source: String) {
        out += RunEvent.ToolResult(at, step, "t", "{}", null, null, r.nextLong(-5, 2_000), r.nextLong(-5, 700), source = source, callId = call,
            timing = r.maybe { StepTiming(settleMs = r.nextLong(90), readMs = r.nextLong(90), ocrMs = r.nextLong(90)) })
        r.maybe { listOf("observe", "act", "other").random(r) }?.let { out += RunEvent.Activity(at, step, it, "t", source = source, callId = call) }
    }

    @Test fun `the numbers of a run are the ones they were`() {
        var some = 0
        repeat(20_000) { seed ->
            val events = record(Random(seed), oneCallAStep = true)
            val now = RunMeter.of(events, "r$seed")
            assertEquals("$seed", RunMetrics.of(events, "r$seed"), now)
            if (now != null && now.observeMs > 0 && now.actMs > 0) some++
        }
        assertTrue("$some", some > 5_000)
    }

    /** Before, what one of them did inside was counted for the other one too. */
    @Test fun `two calls in one step each count what they did themselves`() {
        fun call(id: String, ms: Long, source: String = "model") = RunEvent.ToolResult(9_000, 1, "t", "{}", null, null, ms, 0, source = source, callId = id)
        val events = listOf(
            RunEvent.TaskStarted(0, "g", "m"),
            call("c1.1", 400, "batch"), RunEvent.Activity(5, 1, "observe", "t", source = "batch", callId = "c1.1"),
            call("c1", 1_000), RunEvent.Activity(5, 1, "act", "t", callId = "c1"),
            call("c2", 700), RunEvent.Activity(5, 1, "act", "t", callId = "c2"),
        )
        val m = RunMeter.of(events)!!
        assertEquals(400L to 1_300L, m.observeMs to m.actMs)
    }
}
