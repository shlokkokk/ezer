package com.shlok.ezer.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** From no Shizuku at all to a connected helper, on the phone control page. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h1100dp-notnight-xhdpi")
class ShizukuStepsTest {
    @get:Rule val compose = createComposeRule()

    private val none = ShizukuPlatformState()
    private val installed = ShizukuPlatformState(installed = true)
    private val running = ShizukuPlatformState(installed = true, running = true)
    private val allowed = ShizukuPlatformState(installed = true, running = true, permissionGranted = true)
    private val taps = mutableListOf<String>()
    private val actions = ShizukuActions(
        onGet = { taps += "get" }, onOpen = { taps += "open" }, onWirelessDebugging = { taps += "wireless" },
        onStart = { taps += "start" }, onSetUp = { taps += "setup" }, onAllow = { taps += "allow" }, onRetry = { taps += "retry" }, onGuide = { taps += "guide" },
    )
    private var status by mutableStateOf(status(none, BuiltinShellStatus.NotPaired))

    private fun status(shizuku: ShizukuPlatformState, helper: BuiltinShellStatus) =
        SystemStatus(34, helper, AccessibilityState.On, notificationsAllowed = true, shizuku = shizuku)

    private fun show(look: GalleryLook = GalleryLook()) {
        compose.setContent {
            GalleryFrame(look) {
                Box(Modifier.fillMaxSize().background(EzerTheme.colors.bg)) {
                    PhoneOpsScreen(status, "14", onProblem = {}, onBack = {}, shizukuActions = actions)
                }
            }
        }
        compose.waitForIdle()
    }

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()

    private fun picture(name: String) {
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))
    }

    @Test
    fun eachStateHasOneStepToDo() {
        val wait = BuiltinShellStatus.Connecting
        assertEquals(ShizukuStep.Install, currentShizukuStep(none, BuiltinShellStatus.NotPaired))
        assertEquals("connected another way, Shizuku is still not there", ShizukuStep.Install, currentShizukuStep(none, BuiltinShellStatus.Running))
        assertEquals(ShizukuStep.Start, currentShizukuStep(installed, wait))
        assertEquals(ShizukuStep.Allow, currentShizukuStep(running, wait))
        assertEquals("a running service under another package name counts", ShizukuStep.Allow, currentShizukuStep(ShizukuPlatformState(running = true), wait))
        assertEquals(ShizukuStep.Connect, currentShizukuStep(allowed, wait))
        assertEquals(null, currentShizukuStep(allowed, BuiltinShellStatus.Running))
    }

    @Test
    fun theStepsMoveOnByThemselvesToTheEnd() {
        show()
        compose.onNodeWithTag("shizuku-steps").assertDoesNotExist()
        tap("phone-shizuku-status")
        tap("shizuku-get")
        tap("shizuku-guide")

        status = status(installed, BuiltinShellStatus.NotPaired)
        compose.onNodeWithTag("shizuku-get").assertDoesNotExist()
        tap("shizuku-setup-auto")
        compose.onNodeWithTag("shizuku-open").assertDoesNotExist()
        tap("shizuku-by-hand")
        tap("shizuku-open")
        tap("shizuku-wireless")
        status = status(installed, BuiltinShellStatus.Running)
        tap("shizuku-start-auto")

        status = status(running, BuiltinShellStatus.NotPaired)
        tap("shizuku-allow")

        status = status(allowed, BuiltinShellStatus.Connecting)
        compose.onNodeWithText(S.settings.phoneShizukuConnecting).assertExists()
        status = status(allowed, BuiltinShellStatus.Failed(BuiltinShellFailure.ShizukuBindFailed))
        tap("shizuku-retry")

        status = status(allowed, BuiltinShellStatus.Running)
        compose.onNodeWithText(S.settings.phoneShizukuStepConnected).assertExists()
        compose.onNodeWithTag("shizuku-guide").assertDoesNotExist()
        assertEquals(listOf("get", "guide", "setup", "open", "wireless", "start", "allow", "retry"), taps)
    }

    @Test
    fun someoneHalfwayThroughSeesTheNextStepAtOnce() {
        status = status(running, BuiltinShellStatus.NotPaired)
        show()
        compose.onNodeWithTag("shizuku-allow").assertExists()
        picture("shizuku-allow")
    }

    @Test
    fun startingItIsExplainedStepByStep() {
        status = status(installed, BuiltinShellStatus.NotPaired)
        show()
        picture("shizuku-start-auto")
        tap("shizuku-by-hand")
        compose.onNodeWithTag("shizuku-open").assertExists()
        picture("shizuku-start")
    }

    @Test
    fun shizukuStaysFoldedWhileAnotherWayWorks() {
        status = status(installed, BuiltinShellStatus.Running)
        show()
        compose.onNodeWithTag("shizuku-steps").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp-notnight-xhdpi")
    fun largeTextOnASmallPhone() {
        status = status(installed, BuiltinShellStatus.NotPaired)
        show(GalleryLook(largeText = true))
        compose.assertForEveryone()
    }

    @Test
    fun rightToLeft() {
        status = status(installed, BuiltinShellStatus.NotPaired)
        show(GalleryLook(rightToLeft = true))
        compose.assertForEveryone()
    }
}
