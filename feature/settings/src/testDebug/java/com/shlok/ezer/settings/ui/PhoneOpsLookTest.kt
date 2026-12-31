package com.shlok.ezer.settings.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.contracts.AccessibilityState
import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.settings.Problem
import com.shlok.ezer.settings.SystemStatus
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.gallery.assertForEveryone
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h960dp-notnight-xhdpi")
class PhoneOpsLookTest {
    @get:Rule val compose = createComposeRule()

    private val ready = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true)
    private val asked = mutableListOf<Problem>()

    private fun show(status: SystemStatus, look: GalleryLook = GalleryLook()) = compose.setContent {
        GalleryFrame(look) {
            PhoneOpsScreen(
                status, "14", onProblem = { asked += it }, onBack = {}, usbCommand = "adb shell sh /x", folders = listOf("Download"),
                onSplashSkip = {}, onPhonePause = {},
            )
        }
    }

    private fun picture(name: String) {
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))
    }

    @Test fun beforeTheSetupThereIsOneThingToDo() {
        val status = ready.copy(builtinShell = BuiltinShellStatus.NotPaired)
        show(status)
        picture("phone-control-new")
        compose.assertForEveryone()
        compose.onNodeWithTag("phone-ops-fix").performClick()
        assertEquals(1, asked.size)
        // Every way of connecting is in sight without opening anything first.
        for (tag in listOf("phone-wireless", "helper-start-usb", "phone-shizuku-status")) compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
    }

    @Test fun whatStoppedItIsSaid() {
        show(ready.copy(builtinShell = BuiltinShellStatus.Failed(BuiltinShellFailure.ConnectFailed)), GalleryLook(dark = true))
        picture("phone-control-failed")
        compose.assertForEveryone()
    }

    @Test fun whenAllIsWellNothingAsks() {
        show(ready)
        picture("phone-control-ready")
        compose.onAllNodesWithTag("phone-ops-fix").assertCountEquals(0)
        compose.assertForEveryone()
    }

    @Test fun largeTextKeepsTheWholeWidth() {
        show(ready.copy(builtinShell = BuiltinShellStatus.NotPaired), GalleryLook(largeText = true))
        picture("phone-control-large")
        compose.assertForEveryone()
    }
}
