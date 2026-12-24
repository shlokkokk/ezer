package com.shlok.ezer.task.ui

import com.shlok.ezer.core.run.record.PlaybackMark
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.record.RunRecordStore
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TaskReportViewModelTest {
    @get:Rule val texts = EnglishStrings()
    @get:Rule val tmp = TemporaryFolder()
    private val store by lazy { RunRecordStore(tmp.root, { null }, 30, { 1_760_000_000_000L }) { it } }

    @Test fun reportPreservesFullMarkdownAndOutcome() {
        val answer = "## result\n" + "full answer".repeat(200) + "\n| train number | fare |\n| --- | --- |\n| G6042 | 302 |"
        val h = store.open("look up tickets")
        h.event(RunEvent.TaskStarted(1, "look up tickets", "m"))
        h.event(RunEvent.TaskEnded(2001, "succeeded", answer))
        h.event(RunEvent.OutcomeJudged(2002, "partial", "some trains were not found"))
        h.close()
        val report = TaskReportViewModel(store, h.runId).load()!!
        assertEquals(answer, report.answer)
        assertEquals("Only partly done", report.header.outcome)
        assertTrue(report.playback.isEmpty())
        assertEquals(241, TaskReportViewModel.excerpt(answer).length)
        assertEquals("short answer", TaskReportViewModel.excerpt("short answer"))
    }

    
    @Test fun excerptIsNotCutInsideAnEmoji() {
        assertEquals("x".repeat(239) + "…", TaskReportViewModel.excerpt("x".repeat(239) + "🎉also"))
        assertEquals("x".repeat(238) + "🎉", TaskReportViewModel.excerpt("x".repeat(238) + "🎉"))
    }

    @Test fun preservesBeforeAfterAndBatchActionsInTheSameStep() {
        val events = listOf(
            RunEvent.TaskPlayback(1, 4, "phone_tap", "a", 10, 11, PlaybackMark("tap", 900, 50)),
            RunEvent.TaskPlayback(2, 4, "phone_swipe", "b", 12, null, PlaybackMark("swipe", 500, 800, 500, 300), source = "batch"),
            RunEvent.Media(3, 11, 4, null),
        )
        val steps = TaskReportViewModel.playbackSteps(events)
        assertEquals(2, steps.size)
        assertEquals(listOf(PlaybackFrame(10, false), PlaybackFrame(11, true)), steps[0].frames)
        assertEquals(listOf(PlaybackFrame(12, false)), steps[1].frames)
        assertEquals("swipe", steps[1].mark!!.kind)
    }

    @Test fun legacyRecordsNeverInventMarkersOrDuplicateBeforeAfter() {
        val steps = TaskReportViewModel.playbackSteps(listOf(
            RunEvent.Media(1, 8, 2, "com.x"), RunEvent.Media(2, 8, 2, "com.x"), RunEvent.Media(3, 9, 2, "com.x"),
        ))
        assertEquals(2, steps.size)
        assertTrue(steps.all { it.legacy && it.mark == null && it.frames.size == 1 && it.frames.single().after == null })
    }

    @Test fun invalidOrFailedMarkersAreHiddenAndMissingRecordsAreExplicit() {
        val steps = TaskReportViewModel.playbackSteps(listOf(
            RunEvent.TaskPlayback(1, 1, "phone_tap", "a", 10, 11, PlaybackMark("tap", -1, 50)),
            RunEvent.TaskPlayback(2, 2, "phone_tap", "b", 12, 13, PlaybackMark("tap", 500, 50), succeeded = false),
            RunEvent.TaskPlayback(3, 3, "phone_tap", "c", null, 14, PlaybackMark("tap", 500, 50)),
        ))
        assertTrue(steps.all { it.mark == null })
        assertNull(TaskReportViewModel(store, "../../other").load())
        val h = store.open("failure test")
        h.event(RunEvent.TaskEnded(2, "failed", "request limited")); h.close()
        val r = TaskReportViewModel(store, h.runId).load()!!
        assertEquals("request limited", r.answer)
        assertNotEquals("it worked", r.header.outcome)
        assertNull(TaskReportViewModel(store, h.runId).screen(12))
    }
    @Test fun launchWithoutBeforeFrameAndUnavailableFilesNeverCreateBlankPlaybackItems() {
        val h = store.open("tasks with real records")
        h.media(2, byteArrayOf(1)); h.media(4, byteArrayOf(2))
        h.event(RunEvent.TaskPlayback(1, 1, "phone_launch_app", "a", null, 2))
        h.event(RunEvent.TaskPlayback(2, 2, "phone_tap", "b", 3, 4, PlaybackMark("tap", 500, 500)))
        h.event(RunEvent.TaskEnded(3, "succeeded", "done")); h.close()
        val r = TaskReportViewModel(store, h.runId).load()!!
        assertEquals(listOf(2, 4), r.frames.map { it.frame.screenshotId })
        assertEquals(1, r.missingFrames)
        assertTrue(r.frames.all { it.mark == null })
        assertEquals("Final recorded page", r.pages.single().title)
    }

    @Test fun keyPagesRequireAnswerEvidenceAndExactCallAssociation() {
        val steps = listOf(
            PlaybackStep(1, "phone_clear_text", 1, 2, callId = "clear"),
            PlaybackStep(2, "phone_tap", 3, 4, callId = "read"),
            PlaybackStep(2, "phone_tap", 5, 6, callId = "other"),
        )
        val frames = steps.flatMapIndexed { i, s -> s.frames.map { ReplayFrame(i, it, null) } }
        val events = listOf(
            RunEvent.Observed(1, 1, "cleared the input box", id = 1),
            RunEvent.Activity(2, 1, "act", "phone_clear_text", obsIds = listOf(1), callId = "clear"),
            RunEvent.Observed(3, 2, "author\nQianhai Stone Park reaches its best citywalk period\nunrelated body", id = 2),
            RunEvent.Activity(4, 2, "act", "phone_tap", obsIds = listOf(2), callId = "read"),
            RunEvent.Observed(5, 2, "Qianhai Stone Park reaches its best citywalk period", id = 3),
            RunEvent.Activity(6, 2, "act", "phone_tap", obsIds = listOf(3), callId = "read"),
        )
        val pages = TaskReportViewModel.keyPages(events, "recommend“Qianhai Stone Park reaches its best citywalk period”this note.", steps, frames)
        assertEquals(listOf(ReportPage("Qianhai Stone Park reaches its best citywalk period", 1, 4)), pages)
        assertEquals(listOf(0, 1), TaskReportViewModel.stages(steps, frames, pages).map { it.stepIndex })
        assertTrue(TaskReportViewModel.FRAME_DURATION_MS >= 2400)
    }

    /** The report lists pages by screenshot, and a list with the same key twice closes the app. */
    @Test fun twoFindingsOnOneScreenshotAreOnePage() {
        val steps = listOf(PlaybackStep(1, "phone_tap", 1, 2, callId = "read"))
        val frames = steps.flatMapIndexed { i, s -> s.frames.map { ReplayFrame(i, it, null) } }
        val events = listOf(
            RunEvent.Observed(1, 1, "Train leaves at nine in the morning", id = 1),
            RunEvent.Observed(2, 1, "Ticket price is five hundred rupees", id = 2),
            RunEvent.Activity(3, 1, "act", "phone_tap", obsIds = listOf(1, 2), callId = "read"),
        )
        val answer = "Train leaves at nine in the morning. Ticket price is five hundred rupees."
        val pages = TaskReportViewModel.keyPages(events, answer, steps, frames)
        assertEquals(listOf(2), pages.map { it.screenshotId })
    }
}
