package com.shlok.ezer.core.engine.run.record

import com.shlok.ezer.core.run.record.PlaybackMark
import com.shlok.ezer.core.run.record.RunMetrics
import com.shlok.ezer.core.run.record.RunStats
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.tool.Verb
import kotlin.random.Random
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RunSummaryOldNewTest {
    @Test fun manyRunsAddUpAsBefore() = repeat(3_000) { seed ->
        val r = Random(seed)
        fun ms() = r.nextLong(100_000)
        val runs = List(r.nextInt(8)) {
            RunMetrics(totalMs = ms(), firstFeedbackMs = ms().takeIf { r.nextBoolean() }, modelCalls = r.nextInt(30), inputTokens = ms(), outputTokens = ms(),
                modelMs = ms(), observeMs = ms(), actMs = ms(), outcome = listOf("succeeded", "failed", "unverified", RunMetrics.UNFINISHED).random(r),
                judged = listOf(null, "partial", "done").random(r))
        }
        assertEquals("$seed", RunStats.of(runs), RunSummary.of(runs))
    }

    @Test fun touchesAreDrawnWhereTheyWere() {
        var drawn = 0
        repeat(60_000) { seed ->
            val r = Random(seed)
            fun any(): JsonElement = when (r.nextInt(12)) {
                0 -> JsonNull
                1 -> JsonPrimitive("500")
                2 -> JsonPrimitive(listOf(-1, 1000, 0, 999).random(r))
                3 -> JsonArray(listOf(JsonPrimitive(3)))
                4 -> JsonPrimitive(1.5)
                else -> JsonPrimitive(r.nextInt(1000))
            }
            val args = JsonObject(buildMap {
                for (k in listOf("x", "y")) if (r.nextBoolean()) put(k, any())
                for (k in listOf("startX", "startY", "endX", "endY")) if (r.nextInt(9) > 0) put(k, any())
                if (r.nextInt(9) > 0) put("direction", listOf<JsonElement>(JsonPrimitive("up"), JsonPrimitive("down"), JsonPrimitive("left"), JsonPrimitive("right"), JsonPrimitive("in"), JsonNull).random(r))
                if (r.nextBoolean()) put("amount", if (r.nextInt(5) == 0) any() else JsonPrimitive(r.nextInt(0, 22)))
            })
            val verb = listOf(Verb.Tap, Verb.Swipe, Verb.Scroll, Verb.Observe).random(r)
            val left = r.nextInt(900); val top = r.nextInt(2_000)
            val element = if (r.nextInt(4) == 0) null else UiElement("@e1", "Button", "Go", left + 30, top + 20, listOf(left, top, left + 60, top + 40), null, true, false, false)
            val screen = if (r.nextInt(4) == 0) null else ScreenSnapshot("s1", null, emptyList(), 1080, 2400)
            val old = PlaybackMark.of(verb, args, element, screen)
            assertEquals("$seed $verb $args", old, TouchMarks.of(verb, args, element, screen))
            if (old != null) drawn++
        }
        assertTrue("$drawn", drawn > 15_000)
    }
}
