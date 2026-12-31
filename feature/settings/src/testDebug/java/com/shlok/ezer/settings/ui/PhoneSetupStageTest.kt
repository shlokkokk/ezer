package com.shlok.ezer.settings.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performScrollTo
import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.PairingDiscovery
import com.shlok.ezer.ui.gallery.assertForEveryone
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.engine.device.SetupFlowModel
import com.shlok.ezer.core.device.shell.SetupInputs
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** One step at a time, with what to look for in Android's settings. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h960dp-notnight-xhdpi")
class PhoneSetupStageTest {
    @get:Rule val compose = createComposeRule()

    private val taps = mutableListOf<String>()
    private var inputs by mutableStateOf(SetupInputs(false, false, BuiltinShellStatus.NotPaired, accessibility = true))

    private fun show(look: GalleryLook = GalleryLook(), failed: Boolean = false) = compose.setContent {
        GalleryFrame(look) {
            PhoneSetupContent(
                SetupFlowModel.view(inputs), onStepAction = { taps += "step $it" }, onFailureFix = { taps += "fix $it" }, onAllowNotifications = {},
                onConfirmStep = { taps += "confirm $it" }, onSubmit = { _, _ -> }, onClose = { taps += "close" },
                onRevisit = { taps += "again $it" }, usbCommand = "adb shell sh /sdcard/usb-start.sh", assistFailed = failed,
                assistWhy = if (failed) "Wireless debugging needs Wi-Fi. Connect to a network, then try again." else null,
            )
        }
    }

    private fun picture(name: String) {
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))
    }

    @Test fun eachStepShowsWhatToLookForAndMovesOn() {
        show()
        picture("phone-setup-developer")
        compose.onNodeWithTag("setup-look-for").assertIsDisplayed()
        compose.onNodeWithTag("setup-action").performClick()

        inputs = inputs.copy(developerOptions = true, usbDebugging = true)
        picture("phone-setup-wireless")
        compose.assertForEveryone()
        compose.onNodeWithTag("setup-step-UsbDebugging").performScrollTo().assertHasClickAction().performClick()

        inputs = inputs.copy(wirelessDebugging = true, discovery = PairingDiscovery.Found(4000), accessibility = false, accessibilitySkipped = true)
        picture("phone-setup-pairing")
        compose.onNodeWithTag("setup-manual").performScrollTo().performClick()
        compose.onNodeWithTag("setup-code").performScrollTo().assertIsDisplayed()
        assertEquals(listOf("step DeveloperOptions", "again UsbDebugging"), taps)
    }

    @Test fun theCodeFieldGoesAwayOnceItConnects() {
        compose.mainClock.autoAdvance = false
        inputs = SetupInputs(true, true, BuiltinShellStatus.NotPaired, accessibility = false, accessibilitySkipped = true, discovery = PairingDiscovery.Found(4000))
        show()
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithTag("setup-manual").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onAllNodesWithTag("setup-code").assertCountEquals(1)
        inputs = inputs.copy(status = BuiltinShellStatus.Connecting)
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(2_000)
        compose.onAllNodesWithTag("setup-code").assertCountEquals(0)
        compose.onAllNodesWithTag("setup-working").assertCountEquals(1)
    }

    @Test fun aFailureTakesTheStage() {
        inputs = SetupInputs(true, true, BuiltinShellStatus.Failed(BuiltinShellFailure.ConnectFailed), accessibility = true)
        show()
        picture("phone-setup-failed")
        compose.onNodeWithTag("setup-look-for").assertDoesNotExist()
        compose.onNodeWithTag("setup-fix").performScrollTo().performClick()
        assertEquals(1, taps.size)
    }

    @Test fun whyTheAutomaticSetupStoppedStandsOnTop() {
        inputs = inputs.copy(developerOptions = true, usbDebugging = true)
        show(GalleryLook(dark = true), failed = true)
        compose.onNodeWithTag("setup-assist-failed").assertIsDisplayed()
        picture("phone-setup-stopped")
        compose.assertForEveryone()
    }

    @Test fun largeTextFits() {
        inputs = inputs.copy(developerOptions = true, usbDebugging = true)
        show(GalleryLook(largeText = true))
        picture("phone-setup-large")
        compose.assertForEveryone()
    }

    @Test fun fromRightToLeft() {
        inputs = inputs.copy(developerOptions = true, usbDebugging = true)
        show(GalleryLook(rightToLeft = true))
        picture("phone-setup-rtl")
    }

    /** The rings turn without end, so the clock is stopped for the picture. */
    @Test fun thePhoneTicksWhatIsDone() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            GalleryFrame(GalleryLook()) {
                PhoneSetupContent(
                    SetupFlowModel.view(SetupInputs(true, false, BuiltinShellStatus.NotPaired, accessibility = true)), onStepAction = {}, onFailureFix = {},
                    onAllowNotifications = {}, onConfirmStep = {}, onSubmit = { _, _ -> }, onClose = {}, screen = SetupScreen.Running,
                    progress = AutoProgress(developerOptions = true), onManual = {},
                )
            }
        }
        compose.mainClock.advanceTimeBy(1_500)
        compose.onNodeWithTag("setup-run-list").assertIsDisplayed()
        compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "phone-setup-running.png"))
    }
}
