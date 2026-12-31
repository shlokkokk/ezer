package com.shlok.ezer.settings.ui

import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.engine.device.SetupFlowModel
import com.shlok.ezer.core.device.shell.SetupInputs
import org.junit.Assert.assertEquals
import org.junit.Test

class SetupScreensTest {
    private val a11yOff = SetupInputs(false, false, BuiltinShellStatus.NotPaired, accessibility = false, accessibilityFirst = true, accessibilityConfirmationPending = true)
    private val a11yOn = a11yOff.copy(accessibility = true)
    private fun pick(i: SetupInputs, auto: Boolean = true, assisting: Boolean = false) =
        SetupScreens.pick(SetupFlowModel.view(i), i.wirelessMissing, auto, assisting)

    @Test fun startsWithTurningOnAccessibility() = assertEquals(SetupScreen.Start, pick(a11yOff))

    @Test fun waitsForTheUserToStartAfterAccessibilityIsOn() {
        assertEquals(SetupScreen.Ready, pick(a11yOn))
        assertEquals(SetupScreen.Ready, pick(a11yOn.copy(accessibilityConfirmationPending = false, developerOptions = true)))
    }

    @Test fun showsProgressWhileEzerTapsOrConnects() {
        assertEquals(SetupScreen.Running, pick(a11yOn.copy(accessibilityConfirmationPending = false), assisting = true))
        assertEquals(SetupScreen.Running, pick(a11yOn.copy(accessibilityConfirmationPending = false, developerOptions = true, wirelessDebugging = true, status = BuiltinShellStatus.Connecting)))
    }

    @Test fun failuresAndManualChoiceUseTheChecklist() {
        assertEquals(SetupScreen.Checklist, pick(a11yOn, auto = false))
        val failed = a11yOn.copy(accessibilityConfirmationPending = false, developerOptions = true, wirelessDebugging = true, status = BuiltinShellStatus.Failed(BuiltinShellFailure.WrongCode))
        assertEquals(SetupScreen.Checklist, pick(failed))
    }

    @Test fun phonesWithoutWirelessDebuggingGoToTheComputerOnceUsbDebuggingIsOn() {
        val missing = a11yOn.copy(accessibilityConfirmationPending = false, wirelessMissing = true, wirelessDebugging = null)
        assertEquals(SetupScreen.Ready, pick(missing))
        assertEquals(SetupScreen.Running, pick(missing, assisting = true))
        assertEquals(SetupScreen.Computer, pick(missing.copy(developerOptions = true)))
        assertEquals(SetupScreen.Computer, pick(missing.copy(developerOptions = true), auto = false))
    }

    @Test fun huaweiWithTheHiddenWirelessSwitchAlsoGoesToTheComputer() {
        val hidden = a11yOn.copy(
            accessibilityConfirmationPending = false, developerOptions = true, usbDebugging = true,
            wirelessDebugging = false, wirelessMissing = true,
        )
        assertEquals(SetupScreen.Computer, pick(hidden))
    }
}
