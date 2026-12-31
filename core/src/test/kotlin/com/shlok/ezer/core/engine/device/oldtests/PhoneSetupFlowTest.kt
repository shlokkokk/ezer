package com.shlok.ezer.core.engine.device.oldtests

import com.shlok.ezer.core.device.*
import com.shlok.ezer.core.device.access.*
import com.shlok.ezer.core.device.adb.*
import com.shlok.ezer.core.device.shell.*
import com.shlok.ezer.core.engine.device.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSetupFlowTest {
    private val fresh = SetupInputs(developerOptions = false, wirelessDebugging = false, status = BuiltinShellStatus.NotPaired, usbDebugging = false, accessibility = false)
    private val switchesOn = fresh.copy(developerOptions = true, usbDebugging = true, accessibility = true, wirelessDebugging = true)

    private fun SetupView.markList() = SetupStep.entries.map { marks.getValue(it) }

    @Test
    fun walksTheStepsInOrderAsSettingsChange() {
        val v1 = SetupFlowModel.view(fresh)
        assertEquals(SetupPhase.Guide, v1.phase)
        assertEquals(SetupStep.DeveloperOptions, v1.current)
        assertEquals(listOf(StepMark.Current, StepMark.Todo, StepMark.Todo, StepMark.Todo, StepMark.Todo, StepMark.Todo), v1.markList())

        val v2 = SetupFlowModel.view(fresh.copy(developerOptions = true))
        assertEquals(SetupStep.UsbDebugging, v2.current)
        assertEquals(listOf(StepMark.Done, StepMark.Current, StepMark.Todo, StepMark.Todo, StepMark.Todo, StepMark.Todo), v2.markList())

        val v2a = SetupFlowModel.view(fresh.copy(developerOptions = true, usbDebugging = true))
        assertEquals(SetupStep.Accessibility, v2a.current)
        assertEquals(listOf(StepMark.Done, StepMark.Done, StepMark.Current, StepMark.Todo, StepMark.Todo, StepMark.Todo), v2a.markList())

        val v2b = SetupFlowModel.view(fresh.copy(developerOptions = true, usbDebugging = true, accessibility = true))
        assertEquals(SetupStep.WirelessDebugging, v2b.current)
        assertEquals(listOf(StepMark.Done, StepMark.Done, StepMark.Done, StepMark.Current, StepMark.Todo, StepMark.Todo), v2b.markList())

        val v3 = SetupFlowModel.view(switchesOn)
        assertEquals(SetupStep.PairingCode, v3.current)
        assertTrue(v3.autoRead)
        assertFalse(v3.portFound)
        assertTrue(SetupFlowModel.view(switchesOn.copy(discovery = PairingDiscovery.Found(37000))).portFound)

        val v4 = SetupFlowModel.view(switchesOn.copy(status = BuiltinShellStatus.Connecting))
        assertEquals(SetupPhase.Working, v4.phase)
        assertNull(v4.current)
        assertEquals(listOf(StepMark.Done, StepMark.Done, StepMark.Done, StepMark.Done, StepMark.Done, StepMark.Current), v4.markList())

        val v5 = SetupFlowModel.view(switchesOn.copy(status = BuiltinShellStatus.Running))
        assertEquals(SetupPhase.Success, v5.phase)
        assertTrue(v5.markList().all { it == StepMark.Done })
    }

    @Test
    fun accessibilityComesFirstOnlyWhenEzerCanHelp() {
        assertEquals(SetupStep.entries, SetupFlowModel.view(fresh).order)
        assertEquals(SetupStep.DeveloperOptions, SetupFlowModel.view(fresh.copy(accessibilityConfirmationPending = true)).current)

        val assist = fresh.copy(accessibilityFirst = true, accessibilityConfirmationPending = true)
        val first = SetupFlowModel.view(assist)
        assertEquals(SetupStep.Accessibility, first.order.first())
        assertEquals(SetupStep.Accessibility, first.current)
        assertFalse(first.canConfirmAccessibility)
        val on = SetupFlowModel.view(assist.copy(accessibility = true))
        assertEquals(SetupStep.Accessibility, on.current)
        assertTrue(on.canConfirmAccessibility)
        val confirmed = SetupFlowModel.view(assist.copy(accessibility = true, accessibilityConfirmationPending = false))
        assertEquals(SetupStep.DeveloperOptions, confirmed.current)
        assertEquals(StepMark.Done, confirmed.marks.getValue(SetupStep.Accessibility))
        assertEquals(StepMark.Todo, confirmed.marks.getValue(SetupStep.UsbDebugging))

        val skipped = SetupFlowModel.view(assist.copy(accessibilityConfirmationPending = false, accessibilitySkipped = true))
        assertEquals(SetupStep.DeveloperOptions, skipped.current)
        assertEquals(StepMark.Skipped, skipped.marks.getValue(SetupStep.Accessibility))
    }

    @Test
    fun everyStepCanBePassedByHandWhenDetectionReadsOff() {
        var i = fresh
        assertEquals(SetupStep.DeveloperOptions, SetupFlowModel.view(i).current)
        i = i.copy(confirmed = i.confirmed + SetupStep.DeveloperOptions)
        assertEquals(SetupStep.UsbDebugging, SetupFlowModel.view(i).current)
        i = i.copy(confirmed = i.confirmed + SetupStep.UsbDebugging)
        assertEquals(SetupStep.Accessibility, SetupFlowModel.view(i).current)
        i = i.copy(accessibilitySkipped = true)
        assertEquals(SetupStep.WirelessDebugging, SetupFlowModel.view(i).current)
        i = i.copy(confirmed = i.confirmed + SetupStep.WirelessDebugging)
        val pairing = SetupFlowModel.view(i)
        assertEquals(SetupStep.PairingCode, pairing.current)
        assertEquals(SetupPhase.Guide, pairing.phase)
        assertEquals(listOf(StepMark.Done, StepMark.Done, StepMark.Skipped, StepMark.Done, StepMark.Current, StepMark.Todo), pairing.markList())
        assertEquals(SetupPhase.Success, SetupFlowModel.view(i.copy(status = BuiltinShellStatus.Running)).phase)
        assertEquals(SetupPhase.Working, SetupFlowModel.view(i.copy(status = BuiltinShellStatus.Connecting)).phase)
    }

    @Test
    fun confirmedStepStaysPassedAndDetectionStillTicksTheRest() {
        val v = SetupFlowModel.view(switchesOn.copy(developerOptions = false, confirmed = setOf(SetupStep.DeveloperOptions)))
        assertEquals(SetupStep.PairingCode, v.current)
        assertEquals(StepMark.Done, v.marks[SetupStep.DeveloperOptions])
        assertEquals(StepMark.Done, v.marks[SetupStep.UsbDebugging])
        assertEquals(SetupStep.UsbDebugging, SetupFlowModel.view(switchesOn.copy(usbDebugging = false, confirmed = setOf(SetupStep.DeveloperOptions))).current)
        assertEquals(true, SetupFlowModel.detected(SetupStep.UsbDebugging, switchesOn))
        assertNull(SetupFlowModel.detected(SetupStep.WirelessDebugging, switchesOn.copy(wirelessDebugging = null)))
        assertNull(SetupFlowModel.detected(SetupStep.PairingCode, switchesOn))
    }

    @Test
    fun confirmedWirelessButHelperReadsItOffPointsBackInsteadOfSpinning() {
        val i = SetupInputs(true, false, BuiltinShellStatus.WirelessDebuggingOff, confirmed = setOf(SetupStep.WirelessDebugging))
        val v = SetupFlowModel.view(i)
        assertEquals(SetupPhase.Failed, v.phase)
        assertEquals(SetupStep.Connect, v.current)
        assertEquals(StepMark.Failed, v.marks[SetupStep.Connect])
        assertNull(v.failure)
        assertEquals(SetupSuspect(SetupStep.WirelessDebugging, unreadable = false), v.suspect)
        assertEquals(SetupPhase.Working, SetupFlowModel.view(i.copy(wirelessDebugging = true)).phase)
        assertEquals(SetupSuspect(SetupStep.WirelessDebugging, unreadable = true), SetupFlowModel.view(i.copy(wirelessDebugging = null)).suspect)
    }

    @Test
    fun connectionFailurePointsAtTheMostLikelyEarlierStep() {
        val connect = BuiltinShellStatus.Failed(BuiltinShellFailure.ConnectFailed)
        val dev = SetupFlowModel.view(switchesOn.copy(developerOptions = false, confirmed = setOf(SetupStep.DeveloperOptions), status = connect))
        assertEquals(SetupPhase.Failed, dev.phase)
        assertEquals(SetupSuspect(SetupStep.DeveloperOptions, unreadable = false), dev.suspect)
        val off = SetupFlowModel.view(switchesOn.copy(wirelessDebugging = false, confirmed = setOf(SetupStep.WirelessDebugging), status = connect))
        assertEquals(SetupSuspect(SetupStep.WirelessDebugging, unreadable = false), off.suspect)
        assertEquals(SetupSuspect(SetupStep.WirelessDebugging, unreadable = true), SetupFlowModel.view(switchesOn.copy(wirelessDebugging = null, status = connect)).suspect)
        val closed = BuiltinShellStatus.Failed(BuiltinShellFailure.PairingWindowClosed)
        assertEquals(SetupStep.WirelessDebugging, SetupFlowModel.view(switchesOn.copy(wirelessDebugging = null, status = closed)).suspect?.step)
        assertNull(SetupFlowModel.view(switchesOn.copy(status = connect)).suspect)
        assertNull(SetupFlowModel.view(switchesOn.copy(wirelessDebugging = null, status = BuiltinShellStatus.Failed(BuiltinShellFailure.WrongCode))).suspect)
        assertNull(SetupFlowModel.view(switchesOn.copy(wirelessDebugging = null, status = BuiltinShellStatus.Failed(BuiltinShellFailure.HelperStartFailed))).suspect)
    }

    @Test
    fun anyEarlierStepCanBeRevisited() {
        val atPairing = switchesOn
        val back = SetupFlowModel.view(atPairing.copy(revisit = SetupStep.UsbDebugging))
        assertEquals(SetupPhase.Guide, back.phase)
        assertEquals(SetupStep.UsbDebugging, back.current)
        assertTrue(back.revisiting)
        assertEquals(listOf(StepMark.Done, StepMark.Current, StepMark.Done, StepMark.Done, StepMark.Todo, StepMark.Todo), back.markList())
        assertFalse(SetupFlowModel.view(atPairing).revisiting)
        val failed = SetupFlowModel.view(atPairing.copy(status = BuiltinShellStatus.Failed(BuiltinShellFailure.HelperStartFailed), revisit = SetupStep.WirelessDebugging))
        assertEquals(SetupStep.WirelessDebugging, failed.current)
        assertNull(failed.failure)
        assertEquals(StepMark.Failed, failed.marks[SetupStep.Connect])
        assertEquals(SetupStep.PairingCode, SetupFlowModel.view(atPairing.copy(status = BuiltinShellStatus.Failed(BuiltinShellFailure.HelperStartFailed), revisit = SetupStep.PairingCode)).current)
        assertEquals(SetupStep.PairingCode, SetupFlowModel.view(atPairing.copy(revisit = SetupStep.Connect)).current)
        assertEquals(SetupPhase.Working, SetupFlowModel.view(atPairing.copy(status = BuiltinShellStatus.Connecting, revisit = SetupStep.DeveloperOptions)).phase)
        assertEquals(SetupPhase.Success, SetupFlowModel.view(atPairing.copy(status = BuiltinShellStatus.Running, revisit = SetupStep.DeveloperOptions)).phase)
        assertEquals(SetupStep.DeveloperOptions, SetupFlowModel.view(atPairing.copy(developerOptions = false, revisit = SetupStep.WirelessDebugging)).current)
    }

    @Test
    fun accessibilityCanBeSkippedAndPairingFallsBackToTheNotification() {
        val off = switchesOn.copy(accessibility = false)
        assertEquals(SetupStep.Accessibility, SetupFlowModel.view(off).current)
        val skipped = SetupFlowModel.view(off.copy(accessibilitySkipped = true))
        assertEquals(SetupStep.PairingCode, skipped.current)
        assertFalse(skipped.autoRead)
        assertEquals(StepMark.Skipped, skipped.marks[SetupStep.Accessibility])
        val laterOn = SetupFlowModel.view(switchesOn.copy(accessibilitySkipped = true))
        assertTrue(laterOn.autoRead)
        assertEquals(StepMark.Done, laterOn.marks[SetupStep.Accessibility])
        assertTrue(SetupFlowModel.view(switchesOn.copy(status = BuiltinShellStatus.Failed(BuiltinShellFailure.WrongCode))).autoRead)
    }

    @Test
    fun restrictedSettingsHintOnlyAtTheAccessibilityStep() {
        val off = switchesOn.copy(accessibility = false, restrictedSettings = true)
        assertTrue(SetupFlowModel.view(off).showAppInfo)
        assertFalse(SetupFlowModel.view(off.copy(restrictedSettings = false)).showAppInfo)
        assertFalse(SetupFlowModel.view(off.copy(accessibility = true)).showAppInfo)
        assertFalse(SetupFlowModel.view(off.copy(developerOptions = false)).showAppInfo)
    }

    @Test
    fun usbDebuggingOffBlocksSetupButNotARunningHelper() {
        val v = SetupFlowModel.view(switchesOn.copy(usbDebugging = false, status = BuiltinShellStatus.Connecting))
        assertEquals(SetupStep.UsbDebugging, v.current)
        assertEquals(SetupPhase.Guide, v.phase)
        assertEquals(SetupPhase.Success, SetupFlowModel.view(switchesOn.copy(usbDebugging = false, status = BuiltinShellStatus.Running)).phase)
    }

    @Test
    fun turningASwitchOffGoesBackToThatStep() {
        val v = SetupFlowModel.view(SetupInputs(true, false, BuiltinShellStatus.WirelessDebuggingOff))
        assertEquals(SetupStep.WirelessDebugging, v.current)
        val f = SetupFlowModel.view(SetupInputs(false, true, BuiltinShellStatus.Failed(BuiltinShellFailure.ConnectFailed)))
        assertEquals(SetupStep.DeveloperOptions, f.current)
        assertEquals(SetupPhase.Guide, f.phase)
    }

    @Test
    fun pairedAndSwitchOnMeansConnectingEvenIfStatusLags() {
        val v = SetupFlowModel.view(SetupInputs(true, true, BuiltinShellStatus.WirelessDebuggingOff))
        assertEquals(SetupPhase.Working, v.phase)
    }

    @Test
    fun unreadableWirelessSwitchDoesNotBlock() {
        assertEquals(SetupStep.PairingCode, SetupFlowModel.view(SetupInputs(true, null, BuiltinShellStatus.NotPaired)).current)
        assertEquals(SetupStep.WirelessDebugging, SetupFlowModel.view(SetupInputs(true, null, BuiltinShellStatus.WirelessDebuggingOff)).current)
        assertEquals(SetupPhase.Success, SetupFlowModel.view(SetupInputs(true, null, BuiltinShellStatus.Running)).phase)
    }

    @Test
    fun failuresLandOnTheStepTheUserMustRedo() {
        val wrong = SetupFlowModel.view(SetupInputs(true, true, BuiltinShellStatus.Failed(BuiltinShellFailure.WrongCode)))
        assertEquals(SetupPhase.Failed, wrong.phase)
        assertEquals(SetupStep.PairingCode, wrong.current)
        assertEquals(StepMark.Failed, wrong.marks[SetupStep.PairingCode])
        assertEquals(BuiltinShellFix.RePair, wrong.failure?.fix)

        val revoked = SetupFlowModel.view(SetupInputs(true, true, BuiltinShellStatus.Failed(BuiltinShellFailure.AuthorizationRevoked)))
        assertEquals(SetupStep.PairingCode, revoked.current)

        val helper = SetupFlowModel.view(SetupInputs(true, true, BuiltinShellStatus.Failed(BuiltinShellFailure.HelperStartFailed)))
        assertEquals(SetupStep.Connect, helper.current)
        assertEquals(StepMark.Done, helper.marks[SetupStep.PairingCode])
        assertEquals(BuiltinShellFix.Retry, helper.failure?.fix)

        assertEquals(BuiltinShellFix.OpenWifi, BuiltinShellStatus.Failed(BuiltinShellFailure.NoWifi).fix)
    }

    @Test
    fun repairWhileRunningStaysOnPairingStepAndFinishesAfterNewPairing() {
        val running = SetupInputs(true, true, BuiltinShellStatus.Running, repair = true, discovery = PairingDiscovery.Found(4000))
        val waiting = SetupFlowModel.view(running)
        assertEquals(SetupPhase.Guide, waiting.phase)
        assertEquals(SetupStep.PairingCode, waiting.current)
        assertTrue(waiting.portFound)
        assertTrue(waiting.autoRead)
        assertEquals(BuiltinShellStatus.NotPaired, SetupFlowModel.effectiveStatus(BuiltinShellStatus.Running, repair = true))
        assertEquals(BuiltinShellStatus.Connecting, SetupFlowModel.effectiveStatus(BuiltinShellStatus.Connecting, repair = true))
        assertEquals(SetupPhase.Working, SetupFlowModel.view(running.copy(status = BuiltinShellStatus.Connecting)).phase)
        assertEquals(SetupPhase.Success, SetupFlowModel.view(running.copy(repair = false)).phase)
        assertEquals(BuiltinShellStatus.Running, SetupFlowModel.effectiveStatus(BuiltinShellStatus.Running, repair = false))
    }

    @Test
    fun asksForNotificationsOnlyAtThePairingStep() {
        val off = fresh.copy(notificationsAllowed = false)
        assertFalse(SetupFlowModel.view(off).needsNotifications)
        assertTrue(SetupFlowModel.view(off.copy(developerOptions = true, usbDebugging = true, accessibility = true, wirelessDebugging = true)).needsNotifications)
    }

    @Test
    fun pairingStepSaysWhatIsWrongWithTheNotification() {
        val pairing = fresh.copy(developerOptions = true, usbDebugging = true, accessibility = false, accessibilitySkipped = true, wirelessDebugging = true)
        assertEquals(SetupStep.PairingCode, SetupFlowModel.view(pairing).current)
        assertNull(SetupFlowModel.view(pairing).notifyIssue)
        val off = SetupFlowModel.view(pairing.copy(notificationsAllowed = false, pairingChannel = PairingChannelHealth.Off))
        assertEquals(PairingNotifyIssue.NotificationsOff, off.notifyIssue)
        val channelOff = SetupFlowModel.view(pairing.copy(pairingChannel = PairingChannelHealth.Off))
        assertEquals(PairingNotifyIssue.ChannelOff, channelOff.notifyIssue)
        assertTrue(channelOff.needsNotifications)
        val lowered = SetupFlowModel.view(pairing.copy(pairingChannel = PairingChannelHealth.Lowered))
        assertEquals(PairingNotifyIssue.NotHeadsUp, lowered.notifyIssue)
        assertFalse(lowered.needsNotifications)
        assertNull(SetupFlowModel.view(fresh.copy(pairingChannel = PairingChannelHealth.Off)).notifyIssue)
        val failed = SetupFlowModel.view(pairing.copy(status = BuiltinShellStatus.Failed(BuiltinShellFailure.WrongCode), pairingChannel = PairingChannelHealth.Off))
        assertEquals(PairingNotifyIssue.ChannelOff, failed.notifyIssue)
    }

    @Test
    fun pairingCodeNormalization() {
        assertEquals("123456", PairingCodeParser.normalize("123456"))
        assertEquals("123456", PairingCodeParser.normalize(" 123 456 "))
        assertEquals("123456", PairingCodeParser.normalize("123-456"))
        assertEquals("123456", PairingCodeParser.normalize("\uFF11\uFF12\uFF13\uFF14\uFF15\uFF16"))
        assertEquals("123456", PairingCodeParser.normalize("\uFF11\uFF12\uFF13\u3000\uFF14\uFF15\uFF16"))
        assertEquals("123456", PairingCodeParser.normalize("123\uFF0D456"))
        assertEquals("123456", PairingCodeParser.normalize("12–34—56"))
        assertNull(PairingCodeParser.normalize(""))
        assertNull(PairingCodeParser.normalize("123 45"))
        assertNull(PairingCodeParser.normalize("12345"))
        assertNull(PairingCodeParser.normalize("1234567"))
        assertNull(PairingCodeParser.normalize("12a456"))
        assertEquals(37123, PairingCodeParser.port(" 37123 "))
        assertNull(PairingCodeParser.port("0"))
        assertNull(PairingCodeParser.port("70000"))
    }

    @Test
    fun fakeControlDrivesStatus() = runTest {
        val fake = FakeBuiltinShellControl(pairingResult = BuiltinShellStatus.Failed(BuiltinShellFailure.WrongCode))
        fake.startDiscovery()
        assertEquals(PairingDiscovery.Searching, fake.pairingDiscovery.value)
        fake.startPairing("123456", 40000)
        assertEquals(BuiltinShellStatus.Failed(BuiltinShellFailure.WrongCode), fake.status.value)
        fake.retry()
        assertEquals(BuiltinShellStatus.Running, fake.status.value)
        fake.unpair()
        assertEquals(BuiltinShellStatus.NotPaired, fake.status.value)
        assertEquals(listOf("discover", "pair 123456 40000", "retry", "unpair"), fake.calls)
    }

    private val atWireless = switchesOn.copy(wirelessDebugging = false)

    @Test
    fun usbFallbackIsHiddenInTheNormalFlow() {
        listOf(
            fresh, fresh.copy(developerOptions = true), atWireless, switchesOn,
            switchesOn.copy(discovery = PairingDiscovery.Found(37000)),
            switchesOn.copy(status = BuiltinShellStatus.Connecting),
            switchesOn.copy(status = BuiltinShellStatus.Running),
            switchesOn.copy(status = BuiltinShellStatus.Failed(BuiltinShellFailure.WrongCode)),
            switchesOn.copy(status = BuiltinShellStatus.Failed(BuiltinShellFailure.NoWifi)),
        ).forEach { assertFalse(it.toString(), SetupFlowModel.view(it).usbFallback) }
        assertFalse(SetupFlowModel.view(atWireless.copy(stalledMs = SetupFlowModel.STALL_MS - 1)).usbFallback)
    }

    @Test
    fun usbFallbackWhenTheSystemHasNoWirelessDebugging() {
        assertTrue(SetupFlowModel.view(atWireless.copy(wirelessMissing = true)).usbFallback)
        assertFalse(SetupFlowModel.view(fresh.copy(wirelessMissing = true)).usbFallback)
        assertFalse(SetupFlowModel.view(switchesOn.copy(wirelessMissing = true, status = BuiltinShellStatus.Running)).usbFallback)
    }

    @Test
    fun usbFallbackWhenTheUserCannotFindIt() {
        assertTrue(SetupFlowModel.view(atWireless.copy(usbAsked = true)).usbFallback)
        assertTrue(SetupFlowModel.view(switchesOn.copy(usbAsked = true, status = BuiltinShellStatus.Connecting)).usbFallback)
        assertFalse(SetupFlowModel.view(atWireless.copy(usbAsked = true, revisit = SetupStep.DeveloperOptions)).usbFallback)
    }

    @Test
    fun usbFallbackAfterStallingWhereTheSystemShouldAnswer() {
        val stalled = SetupFlowModel.STALL_MS
        assertEquals(SetupStep.WirelessDebugging, SetupFlowModel.stallPoint(SetupFlowModel.view(atWireless)))
        assertTrue(SetupFlowModel.view(atWireless.copy(stalledMs = stalled)).usbFallback)
        assertEquals(SetupStep.PairingCode, SetupFlowModel.stallPoint(SetupFlowModel.view(switchesOn)))
        assertTrue(SetupFlowModel.view(switchesOn.copy(stalledMs = stalled)).usbFallback)
        val found = switchesOn.copy(discovery = PairingDiscovery.Found(37000))
        assertNull(SetupFlowModel.stallPoint(SetupFlowModel.view(found)))
        assertFalse(SetupFlowModel.view(found.copy(stalledMs = stalled)).usbFallback)
        val connecting = switchesOn.copy(status = BuiltinShellStatus.Connecting)
        assertEquals(SetupStep.Connect, SetupFlowModel.stallPoint(SetupFlowModel.view(connecting)))
        assertTrue(SetupFlowModel.view(connecting.copy(stalledMs = stalled)).usbFallback)
        assertNull(SetupFlowModel.stallPoint(SetupFlowModel.view(fresh)))
        assertFalse(SetupFlowModel.view(fresh.copy(stalledMs = stalled * 10)).usbFallback)
    }

    @Test
    fun usbFallbackAfterFailuresThatMeanWirelessDoesNotWork() {
        listOf(BuiltinShellFailure.PairingWindowClosed, BuiltinShellFailure.ConnectFailed, BuiltinShellFailure.UsbHelperStopped).forEach { f ->
            val v = SetupFlowModel.view(switchesOn.copy(status = BuiltinShellStatus.Failed(f)))
            assertEquals(SetupPhase.Failed, v.phase)
            assertTrue(f.name, v.usbFallback)
        }
        val claimed = atWireless.copy(confirmed = setOf(SetupStep.WirelessDebugging), wirelessDebugging = null, status = BuiltinShellStatus.WirelessDebuggingOff)
        val v = SetupFlowModel.view(claimed)
        assertEquals(SetupStep.WirelessDebugging, v.suspect?.step)
        assertTrue(v.usbFallback)
    }

    
    private val usbOnly = switchesOn.copy(wirelessDebugging = false, restart = HelperRestart.UsbCommand)

    
    @Test
    fun usbStartedHelperRunningIsSuccessWithWirelessStepsSkipped() {
        val v = SetupFlowModel.view(usbOnly.copy(status = BuiltinShellStatus.Running))
        assertEquals(SetupPhase.Success, v.phase)
        assertEquals(StepMark.Skipped, v.marks[SetupStep.WirelessDebugging])
        assertEquals(StepMark.Skipped, v.marks[SetupStep.PairingCode])
        assertEquals(StepMark.Done, v.marks[SetupStep.Connect])
        assertEquals(HelperRestart.UsbCommand, v.restart)
        assertFalse(v.usbFallback)
    }

    
    @Test
    fun handoverDoesNotFlipBackToWirelessStep() {
        val v = SetupFlowModel.view(usbOnly.copy(status = BuiltinShellStatus.Connecting))
        assertEquals(SetupPhase.Working, v.phase)
        assertNull(v.current)
        assertEquals(SetupPhase.Working, SetupFlowModel.view(atWireless.copy(status = BuiltinShellStatus.Connecting)).phase)
        assertEquals(SetupStep.UsbDebugging, SetupFlowModel.view(usbOnly.copy(usbDebugging = false, status = BuiltinShellStatus.Connecting)).current)
    }

    
    @Test
    fun usbHelperStoppedShowsTheCommandNotWirelessDebugging() {
        val stopped = BuiltinShellStatus.Failed(BuiltinShellFailure.UsbHelperStopped)
        val v = SetupFlowModel.view(usbOnly.copy(status = stopped))
        assertEquals(SetupPhase.Failed, v.phase)
        assertEquals(SetupStep.Connect, v.current)
        assertEquals(stopped, v.failure)
        assertEquals(BuiltinShellFix.RunUsbCommand, v.failure?.fix)
        assertTrue(v.usbFallback)
        assertNull(v.suspect)
        assertEquals(StepMark.Skipped, v.marks[SetupStep.WirelessDebugging])
        assertEquals(StepMark.Skipped, v.marks[SetupStep.PairingCode])
        assertEquals(SetupStep.Connect, SetupFlowModel.view(usbOnly.copy(wirelessDebugging = null, wirelessMissing = true, status = stopped)).current)
        val back = SetupFlowModel.view(usbOnly.copy(wirelessDebugging = true, status = stopped, revisit = SetupStep.PairingCode))
        assertEquals(SetupStep.PairingCode, back.current)
        assertTrue(back.revisiting)
    }

    
    @Test
    fun pairedPhoneStillGoesBackToWirelessStep() {
        val v = SetupFlowModel.view(atWireless.copy(status = BuiltinShellStatus.WirelessDebuggingOff, restart = HelperRestart.Wireless))
        assertEquals(SetupStep.WirelessDebugging, v.current)
        assertEquals(SetupPhase.Guide, v.phase)
        val ok = SetupFlowModel.view(switchesOn.copy(status = BuiltinShellStatus.Running, restart = HelperRestart.Wireless))
        assertTrue(ok.markList().all { it == StepMark.Done })
    }

    private val noWay = fresh.copy(developerSettingsMissing = true, wirelessMissing = true)

    @Test
    fun environmentWithoutDeveloperOptionsOrWirelessDebuggingSaysSoUpFront() {
        val v = SetupFlowModel.view(noWay)
        assertEquals(SetupPhase.Unavailable, v.phase)
        assertNull(v.current)
        assertFalse(v.usbFallback)
        assertTrue(v.markList().all { it == StepMark.Todo })
        assertEquals(SetupPhase.Unavailable, SetupFlowModel.view(noWay.copy(status = BuiltinShellStatus.Failed(BuiltinShellFailure.ConnectFailed))).phase)
        assertEquals(SetupPhase.Unavailable, SetupFlowModel.view(noWay.copy(repair = true)).phase)
    }

    @Test
    fun onlyOneOfTheTwoMissingStillGuides() {
        assertEquals(SetupPhase.Guide, SetupFlowModel.view(fresh.copy(developerSettingsMissing = true)).phase)
        assertEquals(SetupPhase.Guide, SetupFlowModel.view(fresh.copy(wirelessMissing = true)).phase)
    }

    @Test
    fun aHelperThatRunsOrRanBeforeMeansThereIsAWay() {
        assertEquals(SetupPhase.Success, SetupFlowModel.view(noWay.copy(status = BuiltinShellStatus.Running)).phase)
        assertFalse(SetupFlowModel.unavailable(noWay.copy(status = BuiltinShellStatus.Connecting)))
        assertFalse(SetupFlowModel.unavailable(noWay.copy(restart = HelperRestart.UsbCommand)))
        assertFalse(SetupFlowModel.unavailable(noWay.copy(restart = HelperRestart.Wireless)))
        assertFalse(SetupFlowModel.unavailable(noWay.copy(restart = HelperRestart.Shizuku)))
        assertTrue(SetupFlowModel.unavailable(true, true, BuiltinShellStatus.NotPaired, HelperRestart.None))
    }

    @Test
    fun shizukuThatDoesNotRunIsNoPairing() {
        listOf(BuiltinShellFailure.ShizukuNotRunning, BuiltinShellFailure.ShizukuPermissionNeeded, BuiltinShellFailure.ShizukuNotInstalled).forEach { why ->
            val failed = BuiltinShellStatus.Failed(why)
            assertEquals(BuiltinShellStatus.NotPaired, SetupFlowModel.effectiveStatus(failed, repair = false))
            val on = SetupFlowModel.view(SetupInputs(true, true, failed))
            assertEquals(SetupPhase.Guide, on.phase)
            assertEquals(SetupStep.PairingCode, on.current)
            assertEquals(StepMark.Current, on.marks[SetupStep.PairingCode])
            assertEquals(StepMark.Todo, on.marks[SetupStep.Connect])
            assertEquals(SetupStep.WirelessDebugging, SetupFlowModel.view(SetupInputs(true, false, failed)).current)
        }
    }
}
