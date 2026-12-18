package com.shlok.ezer.settings.ui

import org.junit.Rule
import com.shlok.ezer.i18n.EnglishTexts
import com.shlok.ezer.core.agent.RunProgress
import com.shlok.ezer.core.agent.TaskState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import com.shlok.ezer.settings.AccessibilityState
import com.shlok.ezer.settings.Problem
import org.junit.Test
import com.shlok.ezer.chat.ui.ChatViewModel
import com.shlok.ezer.chat.ui.Exchange
import com.shlok.ezer.chat.ui.ExchangeStatus
import com.shlok.ezer.chat.ui.StepRow
import com.shlok.ezer.ui.firstThatStarts

class StatusCopyTest {
    @get:Rule val texts = EnglishTexts()

    @Test
    fun firstThatStartsFallsBack() {
        val tried = mutableListOf<String>()
        assertTrue(firstThatStarts(listOf("channel", "app")) { tried += it; it == "app" })
        assertEquals(listOf("channel", "app"), tried)
        tried.clear()
        assertTrue(firstThatStarts(listOf("channel", "app")) { tried += it; true })
        assertEquals(listOf("channel"), tried)
        assertFalse(firstThatStarts(listOf("channel", "app")) { false })
    }

    @Test
    fun unavailableAccessibilityDistinguishesEnabledFromOff() {
        assertEquals("Ezer’s accessibility service is off. Turn on Ezer under Accessibility in system settings.", StatusCopy.accessibilityUnavailable(enabled = false))
        val enabled = StatusCopy.accessibilityUnavailable(enabled = true)
        assertTrue(enabled.contains("is enabled"))
        assertTrue(enabled.contains("off and on again"))
        assertTrue(enabled.contains("allow restricted settings"))
        assertFalse(enabled.contains("is off"))
    }

    @Test
    fun restrictedAccessibilityPointsToAppInfoInsteadOfOnlyToggling() {
        val p = Problem.Accessibility(AccessibilityState.EnabledNotRunning, restrictedSettings = true)
        assertTrue(StatusCopy.banner(p).detail.contains("Allow restricted settings"))
        val e = StatusCopy.explain(p, "14")
        assertEquals(Fix.OpenAppInfo, e.fix)
        assertTrue(e.body.contains("app info"))
        assertTrue(e.body.contains("Allow restricted settings"))
    }

    @Test
    fun lockedAccessibilityKeepsTheUnlockGuidanceEvenWhenRestricted() {
        val p = Problem.Accessibility(
            AccessibilityState.EnabledNotRunning,
            userLocked = true,
            restrictedSettings = true,
        )
        assertTrue(StatusCopy.banner(p).detail.contains("once you unlock the phone"))
        val e = StatusCopy.explain(p, "14")
        assertNull(e.fix)
        assertNull(e.action)
        assertTrue(e.body.contains("nlock the phone"))
    }

    @Test
    fun paymentLinesOnePerField() {
        assertEquals("Item: latte large cup\nAmount: ¥18\nAddress: front desk", StatusCopy.paymentLines("latte large cup", "¥18", "front desk"))
        assertEquals("Amount: ¥18", StatusCopy.paymentLines(null, "¥18", " "))
        assertNull(StatusCopy.paymentLines(null, null, null))
    }

    @Test
    fun replayAndBatchCopy() {
        assertEquals("Replaying a known route (step 2/5)", StatusCopy.progress(RunProgress.Replay(2, 5)))
        assertEquals("Running 3 steps at once", StatusCopy.progress(RunProgress.Batch(3)))
        assertEquals("collected · 12/36 · 2026-10-31", StatusCopy.progress(RunProgress.Task("collected", 12, 36, "2026-10-31")))

        val ex = Exchange("check the charge", emptyList(), ExchangeStatus.Working, live = true)
        val replaying = ChatViewModel.reduce(ex, TaskState.Running(0, "do it the usual way", progress = RunProgress.Replay(2, 5)))
        assertEquals("Replaying a known route (step 2/5)", replaying.line)
        val batching = ChatViewModel.reduce(replaying, TaskState.Running(1, "do together", "do_steps", RunProgress.Batch(3)))
        assertEquals("Running 3 steps at once", batching.line)
        assertEquals(emptyList<StepRow>(), batching.steps)
    }

    @Test
    fun headsUpCopyForEachCombination() {
        val both = Problem.AttentionLowered(attention = true, result = true)
        val b = StatusCopy.banner(both)
        assertEquals("“Needs you” notifications won’t pop up", b.title)
        assertEquals(
            "When you need to take over or approve, these notifications now land quietly in the shade and are easy to miss. The same goes for “Task results”. Tap “Turn on” and turn on “Pop on screen”.\n" +
                "Settings › Apps › Ezer › Notifications › Needs you › Pop on screen (some phones call it “Banner” or “Floating notification”)",
            b.detail,
        )
        assertEquals("Turn on", b.link)
        assertEquals(Fix.OpenAttentionChannel, StatusCopy.directFix(both))
        assertEquals(Fix.OpenAttentionChannel, StatusCopy.explain(both, "14").fix)

        val attentionOnly = StatusCopy.banner(Problem.AttentionLowered(true, false))
        assertFalse(attentionOnly.detail.contains("The same goes for"))

        val resultOnly = Problem.AttentionLowered(attention = false, result = true)
        assertEquals("“Task results” notifications won’t pop up", StatusCopy.banner(resultOnly).title)
        assertTrue(StatusCopy.banner(resultOnly).detail.contains("Notifications › Task results › Pop on screen"))
        assertEquals(Fix.OpenResultChannel, StatusCopy.directFix(resultOnly))
        val e = StatusCopy.explain(resultOnly, "14")
        assertEquals("Turn on", e.action)
        assertEquals(Fix.OpenResultChannel, e.fix)
    }
}
