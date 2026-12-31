package com.shlok.ezer.core.engine.device.oldtests

import com.shlok.ezer.core.device.*
import com.shlok.ezer.core.device.access.*
import com.shlok.ezer.core.device.adb.*
import com.shlok.ezer.core.device.shell.*
import com.shlok.ezer.core.engine.device.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HelperRestoreTest {
    private val ezer = CommandQuoting.accessibilityService("com.shlok.ezer")
    private val other = "com.example.reader/.ReaderService"
    private val yes = RestoreWish(revive = true, accessibility = true)

    @Test
    fun wishFollowsCapsuleModeTasksAndAccessibility() {
        assertTrue(RestoreWishEngine.of(capsuleAlways = true, taskRunning = false, accessibilityWanted = true, accessibilityOn = false).revive)
        assertTrue(RestoreWishEngine.of(capsuleAlways = false, taskRunning = true, accessibilityWanted = true, accessibilityOn = false).revive)
        val accessibility = RestoreWishEngine.of(capsuleAlways = false, taskRunning = false, accessibilityWanted = true, accessibilityOn = true)
        assertTrue(accessibility.revive)
        assertTrue(accessibility.accessibility)
        assertEquals(RestoreWish.NONE, RestoreWishEngine.of(capsuleAlways = false, taskRunning = false, accessibilityWanted = true, accessibilityOn = false))
    }

    @Test
    fun accessibilityOnlyWhenWantedAndOn() {
        assertTrue(RestoreWishEngine.of(true, false, accessibilityWanted = true, accessibilityOn = true).accessibility)
        assertFalse(RestoreWishEngine.of(true, false, accessibilityWanted = false, accessibilityOn = true).accessibility)
        assertFalse(RestoreWishEngine.of(true, false, accessibilityWanted = true, accessibilityOn = false).accessibility)
    }

    @Test
    fun flagsRoundTrip() {
        for (w in listOf(RestoreWish.NONE, yes, RestoreWish(true, false), RestoreWish(false, true))) {
            assertEquals(w, RestoreWishEngine.fromFlags(w.flags))
        }
        assertEquals(0, RestoreWish.NONE.flags)
        assertEquals(RestoreWish.REVIVE or RestoreWish.ACCESSIBILITY, yes.flags)
    }

    @Test
    fun senderSendsOnNewShellOrChangedWish() {
        val sent = mutableListOf<Pair<String, RestoreWish>>()
        val sender = RestoreWishSenderEngine<String> { s, w -> sent += s to w; true }
        val a = "helper-a"
        sender.update(null, yes)
        assertTrue("No helper, no handoff", sent.isEmpty())
        sender.update(a, yes)
        sender.update(a, yes)
        assertEquals(listOf(a to yes), sent)
        sender.update(a, RestoreWish.NONE)
        assertEquals(a to RestoreWish.NONE, sent.last())
        val b = String(charArrayOf('h'))
        sender.update(b, RestoreWish.NONE)
        assertEquals(3, sent.size)
        sender.update(null, RestoreWish.NONE)
        sender.update(b, RestoreWish.NONE)
        assertEquals(4, sent.size)
    }

    @Test
    fun senderRetriesAfterFailure() {
        var ok = false
        var calls = 0
        val sender = RestoreWishSenderEngine<String> { _, _ -> calls++; ok }
        sender.update("h", yes)
        ok = true
        sender.update("h", yes)
        sender.update("h", yes)
        assertEquals("A failed handoff does not count, retry next time; once delivered, do not repeat", 2, calls)
    }

    @Test
    fun policyDoesNotRestoreForceStopButRecoversAfterManualLaunch() {
        val p = HelperRestorePolicyEngine()
        assertEquals(HelperRestorePolicyEngine.Decision.ForceStopped, p.decide(yes, appBack = false, now = 1_000, forceStopped = true))
        assertTrue("A force stop does not use up crash-recovery attempts", p.report(1_000).empty)
        assertEquals(HelperRestorePolicyEngine.Decision.Restore, p.decide(yes, appBack = false, now = 2_000, forceStopped = false))
    }

    @Test
    fun policyRestoresOnlyWhenWantedAndAppNotBack() {
        val p = HelperRestorePolicyEngine()
        assertEquals(HelperRestorePolicyEngine.Decision.NotWanted, p.decide(RestoreWish.NONE, appBack = false, now = 1_000))
        assertEquals(HelperRestorePolicyEngine.Decision.AppBack, p.decide(yes, appBack = true, now = 1_000))
        assertTrue("Never pulled", p.report(1_000).empty)
        assertEquals(HelperRestorePolicyEngine.Decision.Restore, p.decide(yes, appBack = false, now = 2_000))
        assertEquals(HelperRestorePolicyEngine.Report(2_000, 1, 0), p.report(2_000))
    }

    @Test
    fun policyBacksOffWithinWindowThenAllowsAgain() {
        val p = HelperRestorePolicyEngine(maxAttempts = 3, windowMs = 600_000)
        repeat(3) { assertEquals(HelperRestorePolicyEngine.Decision.Restore, p.decide(yes, false, now = 10_000L + it * 30_000)) }
        assertEquals(HelperRestorePolicyEngine.Decision.BackedOff, p.decide(yes, false, now = 100_000))
        assertEquals(HelperRestorePolicyEngine.Report(70_000, 3, 100_000), p.report(100_000))
        assertEquals(HelperRestorePolicyEngine.Decision.Restore, p.decide(yes, false, now = 610_000))
        assertEquals(3, p.report(610_000).recent)
        assertEquals(0, p.report(10 * 600_000L).recent)
    }

    @Test
    fun policyIgnoresClockGoingBack() {
        val p = HelperRestorePolicyEngine(maxAttempts = 1, windowMs = 600_000)
        assertEquals(HelperRestorePolicyEngine.Decision.Restore, p.decide(yes, false, now = 500_000))
        assertEquals(HelperRestorePolicyEngine.Decision.Restore, p.decide(yes, false, now = 600_001 + 500_000))
        assertEquals(HelperRestorePolicyEngine.Decision.BackedOff, p.decide(yes, false, now = 900_000))
    }

    @Test
    fun accessibilityCommandsAppendWithoutDuplicates() {
        assertEquals(
            listOf("settings put secure enabled_accessibility_services '$other:$ezer'", "settings put secure accessibility_enabled 1"),
            AccessibilityListOps.restore(other, ezer),
        )
        assertEquals(
            listOf("settings put secure enabled_accessibility_services '$ezer'", "settings put secure accessibility_enabled 1"),
            AccessibilityListOps.restore("null", ezer),
        )
        assertEquals(listOf(CommandQuoting.ENABLE_ACCESSIBILITY), AccessibilityListOps.restore("$ezer:$other", ezer))
        assertEquals(
            listOf(CommandQuoting.ENABLE_ACCESSIBILITY),
            AccessibilityListOps.restore("com.shlok.ezer/com.shlok.ezer.a11y.EzerAccessibilityService", ezer),
        )
    }

    @Test
    fun startCheckClassifiesLoss() {
        val removed = A11yObservation(enabled = false, connected = false)
        val unbound = A11yObservation(enabled = true, connected = false)
        val fine = A11yObservation(enabled = true, connected = true)
        assertEquals(A11yLoss.Removed, A11yStartCheckEngine.loss(removed, connectedSoon = false, expected = true))
        assertEquals(A11yLoss.Removed, A11yStartCheckEngine.loss(removed, connectedSoon = true, expected = true))
        assertEquals(A11yLoss.Unbound, A11yStartCheckEngine.loss(unbound, connectedSoon = false, expected = true))
        assertNull("The system bound it by itself within seconds", A11yStartCheckEngine.loss(unbound, connectedSoon = true, expected = true))
        assertNull(A11yStartCheckEngine.loss(fine, connectedSoon = true, expected = true))
        assertNull("Never connected (not set up yet) does not count", A11yStartCheckEngine.loss(removed, connectedSoon = false, expected = false))
    }
}
