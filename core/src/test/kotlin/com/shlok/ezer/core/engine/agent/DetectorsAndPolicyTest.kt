package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectorsAndPolicyTest {
    @Test
    fun leakedToolCallDetectsAllTenMarkersAndStripsCode() {
        assertEquals(10, LeakedToolCall.MARKERS.size)
        for (marker in LeakedToolCall.MARKERS) {
            val hit = LeakedToolCall.detect("Sure $marker tap", listOf("tap", "scroll"))
            assertNotNull("Expected leak for $marker", hit)
            assertEquals(marker, hit?.marker)
            assertEquals("tap", hit?.toolName)
        }

        // Fenced and inline code must be stripped
        val fenced = "Example:\n```\n<tool_call> tap\n```\nDone."
        assertNull(LeakedToolCall.detect(fenced, listOf("tap")))

        val inline = "Use `<tool_call>` syntax only for reference."
        assertNull(LeakedToolCall.detect(inline, listOf("tap")))
    }

    @Test
    fun eachLoopDetectorFindsThreeRepeatsWithBackAndTap() {
        val detector = EachLoopDetector()
        var triggered = false
        repeat(3) {
            detector.feed(Verb.Tap, ok = true)
            triggered = detector.feed(Verb.Back, ok = true) || triggered
        }
        assertTrue(triggered)

        // Disarms on DoEach
        detector.feed(Verb.DoEach, ok = true)
        var afterDisarm = false
        repeat(3) {
            detector.feed(Verb.Tap, ok = true)
            afterDisarm = detector.feed(Verb.Back, ok = true) || afterDisarm
        }
        assertFalse(afterDisarm)
    }

    @Test
    fun newDataTrackerUsesFnv1a64AndTracksStaleLimit() {
        val h1 = NewDataTracker.fnv1a64("a")
        val h2 = NewDataTracker.fnv1a64("b")
        assertTrue(h1 != h2)

        val tracker = NewDataTracker()
        assertTrue(tracker.after(Verb.Observe, "obs", "app", "com.x", "first"))
        assertEquals(0, tracker.stale)
        repeat(NewDataTracker.LIMIT) {
            assertFalse(tracker.after(Verb.Observe, "obs", "app", "com.x", "first"))
        }
        assertTrue(tracker.exhausted)
        assertTrue(tracker.after(Verb.Tap, "obs", "app", "com.x", "second"))
        assertEquals(0, tracker.stale)
        assertFalse(tracker.exhausted)
    }

    @Test
    fun turnPolicyEmitsProgressChecksAt50And75Percent() {
        assertNull(TurnPolicy.beforeStep(TurnSnapshot(step = 5, maxSteps = 8)))
        assertNotNull(TurnPolicy.beforeStep(TurnSnapshot(step = 11, maxSteps = 20))) // used = 10 = 50%
        assertNotNull(TurnPolicy.beforeStep(TurnSnapshot(step = 16, maxSteps = 20))) // used = 15 = 75%
        assertNull(TurnPolicy.beforeStep(TurnSnapshot(step = 12, maxSteps = 20)))
        assertEquals(setOf(Verb.EndNotDone), TurnPolicy.FINAL_VERBS)
    }

    @Test
    fun answerCarryMergesMissingListRows() {
        val body = "- First item details\n- Second item details\n- Third item details"
        assertNotNull(AnswerCarry.extractBody(body))
        val merged = AnswerCarry.merge("Done!", body)
        assertTrue(merged.contains("First item details"))
        assertEquals("Here:\n$body", AnswerCarry.merge("Here:\n$body", body))
    }

    @Test
    fun replyLanguageDetectsScriptMismatch() {
        val mismatch = ReplyLanguage.mismatch(
            "Please summarize the weather today",
            "\u4ECA\u5929\u5929\u6C14\u975E\u5E38\u597D\u6E29\u5EA6\u4E8C\u5341\u4E94\u5EA6\u9002\u5408\u51FA\u884C\u548C\u6563\u6B65",
        )
        assertNotNull(mismatch)
        assertEquals(ReplyLanguage.Script.Latin, mismatch?.expected)
        assertEquals(ReplyLanguage.Script.Han, mismatch?.actual)
    }

    @Test
    fun speedFlagsParsesActiveAndIgnoresRetired() {
        val parsed = SpeedFlags.parse("batchSteps=on, tablesAtBirth=on, cacheFriendlyPrune=on, parallelTasks=on, structuredCompaction=on, lightSteps=off")
        assertTrue(parsed.batchSteps)
        assertTrue(parsed.tablesAtBirth)
        assertFalse(parsed.lightSteps)
        assertEquals(7, SpeedFlags.ACTIVE.size)
        assertEquals(3, SpeedFlags.RETIRED.size)
    }

    @Test
    fun cancellationExceptionPropagatesThroughAuxiliaryRunners() {
        val cancellingModel = object : ChatModel {
            override val name = "cancelling"
            override val capabilities = Capabilities(true, false, 32_000, false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                throw CancellationException("external cancel")
            }
        }

        val eachCancelled = try {
            runBlocking {
                EachRunner.run(sequenceOf("a", "b")) { _, _ -> throw CancellationException("each cancel") }
            }
            false
        } catch (_: CancellationException) {
            true
        }
        assertTrue("EachRunner must rethrow CancellationException", eachCancelled)

        val judgeCancelled = try {
            runBlocking { OutcomeJudge.judge(cancellingModel, "g", "a") }
            false
        } catch (_: CancellationException) {
            true
        }
        assertTrue("OutcomeJudge must rethrow CancellationException", judgeCancelled)

        val summaryCancelled = try {
            runBlocking { StopSummary.summarize(cancellingModel, "g", listOf("n1")) }
            false
        } catch (_: CancellationException) {
            true
        }
        assertTrue("StopSummary must rethrow CancellationException", summaryCancelled)

        val stagesCancelled = try {
            runBlocking { TaskStages(cancellingModel).planIfNeeded("g") }
            false
        } catch (_: CancellationException) {
            true
        }
        assertTrue("TaskStages must rethrow CancellationException", stagesCancelled)
    }
}
