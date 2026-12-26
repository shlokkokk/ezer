package com.shlok.ezer.core.engine.run.record

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LegacyAndMetricsTest {
    @Test
    fun legacyEventsUpgradeScreenTextAndScreenSaved() {
        val old1 = Json.parseToJsonElement("""{"type":"screen_text","atMs":1,"step":1,"names":["hi"]}""")
        val up1 = LegacyEvents.upgrade(old1).jsonObject
        assertEquals("observed", up1["type"]?.jsonPrimitive?.content)
        assertEquals("hi", up1["text"]?.jsonPrimitive?.content)

        val old2 = Json.parseToJsonElement("""{"type":"screen_saved","atMs":2,"mediaId":7,"step":1,"place":"app"}""")
        val up2 = LegacyEvents.upgrade(old2).jsonObject
        assertEquals("media", up2["type"]?.jsonPrimitive?.content)

        val current = Json.parseToJsonElement("""{"type":"media","atMs":3}""")
        assertEquals(current, LegacyEvents.upgrade(current))
    }

    @Test
    fun modelCallsAndMetricsDecodeLegacyDeepSeekCost() {
        val metricsJson = """{"runId":"r1","deepSeekCost":{"min":"0.01","max":"0.02","partial":false,"currency":"USD"}}"""
        val decoded = RunMetricsStore.JSON.decodeFromString(RunMetrics.serializer(), metricsJson)
        assertEquals("r1", decoded.runId)
        assertNotNull(decoded.cost)
        assertEquals("0.01", decoded.cost?.min)
        assertEquals("USD", decoded.cost?.currency)

        val callsJson = """{"type":"model_calls","atMs":42,"calls":3,"unreported":0,"inputTokens":100,"outputTokens":50,"cachedTokens":10,"deepSeekCost":{"min":"0.02","max":"0.03","partial":true,"currency":"USD"}}"""
        val decodedEvent = RunMetricsStore.JSON.decodeFromString(RunEvent.serializer(), callsJson) as RunEvent.ModelCalls
        assertEquals(3, decodedEvent.calls)
        assertNotNull(decodedEvent.cost)
        assertEquals("0.02", decodedEvent.cost?.min)
        assertTrue(decodedEvent.cost?.partial == true)
    }

    @Test
    fun runMetricsStoreEnforcesKeepAndAtomicUpdate() {
        val dir = Files.createTempDirectory("metrics-test").toFile()
        try {
            val store = RunMetricsStore(dir, keep = 3)
            for (i in 1..5) {
                store.append(RunMetrics(runId = "r$i", goal = "g$i", outcome = "succeeded"))
            }
            assertEquals(listOf("r3", "r4", "r5"), store.all().map { it.runId })
            assertEquals(listOf("r4", "r5"), store.recent(2).map { it.runId })
            assertEquals(setOf("r3", "r5"), store.byIds(setOf("r3", "r5", "missing")).keys)

            store.update("r4") { it.copy(outcome = "failed", failKind = "model") }
            assertEquals("failed", store.byIds(setOf("r4"))["r4"]?.outcome)
            assertTrue(File(dir, RunMetricsStore.FILE_NAME).isFile)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun runSummaryFoldsEventsInOrder() {
        var s = RunSummary(id = "r1", goal = "find price", startedAtMs = 0L)
        s = s.with(RunEvent.TaskStarted(100L, "find price", "m1", origin = "ui", stepLimit = 10))
        s = s.with(RunEvent.Criteria(110L, listOf("c1"), emptyList()))
        s = s.with(RunEvent.ModelReply(120L, 1, "thinking", inputTokens = 10, outputTokens = 5, cachedTokens = 2))
        s = s.with(RunEvent.ModelReply(130L, 3, "done", inputTokens = 20, outputTokens = 8, cachedTokens = 4))
        s = s.with(RunEvent.Verifier(140L, "pass", "{}"))
        s = s.with(RunEvent.OutcomeJudged(150L, "done"))
        s = s.with(RunEvent.TaskEnded(160L, "succeeded", "10 USD"))

        assertEquals("find price", s.goal)
        assertEquals(3, s.steps)
        assertEquals(30, s.inputTokens)
        assertEquals(13, s.outputTokens)
        assertEquals(6, s.cachedTokens)
        assertEquals("pass", s.verdict)
        assertEquals("done", s.judged)
        assertEquals(160L, s.endedAtMs)
    }

    @Test
    fun helperStepsMarksWorkedApprovalAsDoneByHelper() {
        val seen = ArrayList<RunEvent>()
        val helper = HelperSteps(object : RunSink {
            override fun event(event: RunEvent) { seen.add(event) }
        })
        helper.event(RunEvent.Approval(1L, 2, "helper", "tap", "Send", "rule", "high", false, "allowed"))
        helper.event(RunEvent.ToolResult(2L, 2, "tap", """{"ok":true}"""))

        assertEquals(3, seen.size)
        val last = seen.last() as RunEvent.Approval
        assertEquals(HelperSteps.DONE, last.decision)

        val malformed = ArrayList<RunEvent>()
        val helper2 = HelperSteps(object : RunSink {
            override fun event(event: RunEvent) { malformed.add(event) }
        })
        helper2.event(RunEvent.Approval(1L, 3, "helper", "tap", "Send", "rule", "high", false, "allowed"))
        helper2.event(RunEvent.ToolResult(2L, 3, "tap", "not-json"))
        assertEquals(2, malformed.size)
    }

    @Test
    fun eventTruncationLimitsAreExact() {
        val longField = "x".repeat(RunEvent.MAX_FIELD + 5)
        assertTrue(RunEvent.truncateField(longField).endsWith("…(truncated)"))
        assertEquals(RunEvent.MAX_FIELD, RunEvent.truncateField("x".repeat(RunEvent.MAX_FIELD)).length)

        val longResult = "y".repeat(RunEvent.MAX_RESULT + 10)
        assertTrue(RunEvent.truncateResult(longResult).contains("${longResult.length} chars"))
    }
}
