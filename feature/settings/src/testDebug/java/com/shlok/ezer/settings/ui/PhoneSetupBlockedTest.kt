package com.shlok.ezer.settings.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.engine.device.SetupFlowModel
import com.shlok.ezer.core.device.shell.SetupInputs
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings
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

/** Android 13 and later refuse accessibility for an app from outside a store. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h760dp-notnight-xhdpi")
class PhoneSetupBlockedTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun theWayOutIsShownOnlyOnceAndroidHasRefused() {
        val taps = mutableListOf<String>()
        var blocked by mutableStateOf(false)
        val view = SetupFlowModel.view(
            SetupInputs(false, false, BuiltinShellStatus.NotPaired, accessibility = false, accessibilityFirst = true,
                accessibilityConfirmationPending = true, restrictedSettings = true),
        )
        compose.setContent {
            GalleryFrame(GalleryLook()) {
                PhoneSetupContent(
                    view, onStepAction = { taps += "step $it" }, onFailureFix = {}, onAllowNotifications = {}, onConfirmStep = {},
                    onSubmit = { _, _ -> }, onClose = { taps += "close" }, screen = SetupScreen.Start, onAppInfo = { taps += "appInfo" },
                    onboarding = true, accessibilityBlocked = blocked,
                )
            }
        }
        compose.onNodeWithTag("setup-blocked").assertDoesNotExist()
        compose.onNodeWithTag("setup-app-info").assertDoesNotExist()
        blocked = true
        compose.onNodeWithTag("setup-blocked").assertIsDisplayed()
        compose.onNodeWithTag("setup-app-info").performClick()
        compose.onNodeWithTag("setup-action").performClick()
        compose.onNodeWithText(S.settings.phoneChatOnly).performClick()
        assertEquals(listOf("appInfo", "step Accessibility", "close"), taps)
        compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "phone-setup-blocked.png"))
    }
}
