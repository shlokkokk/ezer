package com.shlok.ezer.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.contracts.AccessibilityState
import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.HelperRestart
import com.shlok.ezer.core.device.shell.SetupStep
import com.shlok.ezer.core.device.shell.ShizukuPlatformState
import com.shlok.ezer.settings.SystemStatus
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.gallery.assertForEveryone
import com.shlok.ezer.ui.theme.EzerTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** From a phone with nothing turned on to a helper connected over wireless debugging, on the phone control page. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h1100dp-notnight-xhdpi")
class WirelessStepsTest {
    @get:Rule val compose = createComposeRule()

    private val nothing = SystemStatus(
        34, BuiltinShellStatus.NotPaired, AccessibilityState.On, notificationsAllowed = true,
        developerOptions = false, usbDebugging = false, wirelessDebugging = false, wirelessPaired = false,
    )
    private val developer = nothing.copy(developerOptions = true)
    private val usb = developer.copy(usbDebugging = true)
    private val wireless = usb.copy(wirelessDebugging = true)
    private val paired = wireless.copy(wirelessPaired = true, builtinShell = BuiltinShellStatus.Connecting)
    private val connected = paired.copy(builtinShell = BuiltinShellStatus.Running, helperRestart = HelperRestart.Wireless)

    private val taps = mutableListOf<String>()
    private var status by mutableStateOf(nothing)
    private var looks by mutableIntStateOf(0)
    private val actions = WirelessActions(onGuided = { taps += "guided" }, onPairAgain = { taps += "again" }, onFix = { taps += it.name })

    private fun show(look: GalleryLook = GalleryLook()) {
        compose.setContent {
            GalleryFrame(look) {
                Box(Modifier.fillMaxSize().background(EzerTheme.colors.bg)) {
                    PhoneOpsScreen(status, "14", onProblem = {}, onBack = {}, wirelessActions = actions, onRefreshShizuku = { looks++ })
                }
            }
        }
        compose.waitForIdle()
    }

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()

    @Test
    fun eachStateHasOneStepToDo() {
        fun failed(why: BuiltinShellFailure) = paired.copy(builtinShell = BuiltinShellStatus.Failed(why))
        assertEquals(SetupStep.DeveloperOptions, currentWirelessStep(nothing))
        assertEquals(SetupStep.UsbDebugging, currentWirelessStep(developer))
        assertEquals(SetupStep.WirelessDebugging, currentWirelessStep(usb))
        assertEquals(SetupStep.PairingCode, currentWirelessStep(wireless))
        assertEquals(SetupStep.Connect, currentWirelessStep(paired))
        assertEquals(null, currentWirelessStep(connected))
        assertEquals("a helper that runs stays connected with the switch off", null, currentWirelessStep(connected.copy(wirelessDebugging = false)))
        assertEquals("turned off after a restart", SetupStep.WirelessDebugging, currentWirelessStep(paired.copy(wirelessDebugging = false, builtinShell = BuiltinShellStatus.WirelessDebuggingOff)))
        assertEquals(SetupStep.PairingCode, currentWirelessStep(failed(BuiltinShellFailure.WrongCode)))
        assertEquals(SetupStep.Connect, currentWirelessStep(failed(BuiltinShellFailure.NoWifi)))
        assertEquals("connected through Shizuku", SetupStep.PairingCode, currentWirelessStep(wireless.copy(builtinShell = BuiltinShellStatus.Running, shizuku = ShizukuPlatformState(true, true, true))))
        assertEquals("connected from a computer", SetupStep.WirelessDebugging, currentWirelessStep(usb.copy(builtinShell = BuiltinShellStatus.Running, helperRestart = HelperRestart.UsbCommand)))
    }

    @Test
    fun theStepsMoveOnByThemselvesToTheEnd() {
        show()
        tap("wireless-settings")
        status = developer; tap("wireless-settings")
        status = usb; tap("wireless-settings"); tap("wireless-guided")
        status = wireless
        compose.onNodeWithTag("wireless-settings").assertDoesNotExist()
        tap("wireless-guided")
        status = paired
        compose.onNodeWithTag("wireless-guided").assertDoesNotExist()
        status = paired.copy(builtinShell = BuiltinShellStatus.Failed(BuiltinShellFailure.NoWifi))
        tap("wireless-fix")
        status = connected
        compose.onNodeWithTag("wireless-fix").assertDoesNotExist()
        tap("wireless-pair-again")
        assertEquals(listOf("OpenAboutPhone", "OpenUsbDebugging", "OpenDeveloperOptions", "guided", "guided", "OpenWifi", "again"), taps)
    }

    @Test
    fun aWrongCodeIsSaidAndPairedAgain() {
        status = wireless.copy(builtinShell = BuiltinShellStatus.Failed(BuiltinShellFailure.WrongCode))
        show()
        tap("wireless-guided")
        assertEquals(listOf("again"), taps)
    }

    @Test
    fun aShizukuProblemIsNotShownAsAWirelessOne() {
        status = paired.copy(builtinShell = BuiltinShellStatus.Failed(BuiltinShellFailure.ShizukuBindFailed))
        show()
        compose.onNodeWithTag("wireless-fix").assertDoesNotExist()
    }

    @Test
    fun aPhoneWithoutWirelessDebuggingIsToldSo() {
        status = developer.copy(wirelessDebuggingMissing = true)
        show()
        compose.onNodeWithText(S.settings.phoneWirelessMissing).assertExists()
        compose.onNodeWithTag("wireless-guided").assertDoesNotExist()
    }

    @Test
    fun thePageLooksAgainWhileItIsOpen() {
        show()
        val before = looks
        compose.mainClock.advanceTimeBy(6_000)
        assertTrue("looked ${looks - before} times", looks - before >= 3)
    }

    @Test
    fun picture() {
        status = usb
        show()
        compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "wireless-start.png"))
    }

    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp-notnight-xhdpi")
    fun largeTextOnASmallPhone() {
        status = usb
        show(GalleryLook(largeText = true))
        compose.assertForEveryone()
    }

    @Test
    fun rightToLeft() {
        status = wireless
        show(GalleryLook(rightToLeft = true))
        compose.assertForEveryone()
    }
}
