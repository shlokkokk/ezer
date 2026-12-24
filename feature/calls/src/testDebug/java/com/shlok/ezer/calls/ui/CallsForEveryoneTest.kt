package com.shlok.ezer.calls.ui

import com.shlok.ezer.calls.CallConfig
import com.shlok.ezer.calls.CallRuntimeState
import com.shlok.ezer.calls.IncomingScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.shlok.ezer.ui.gallery.checkForEveryone
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The pages for phone calls with the largest text and right to left. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class CallsForEveryoneTest {
    @get:Rule val compose = createComposeRule()

    private val idle = CallRuntimeState()

    @Composable
    private fun Receive(config: CallConfig, ready: Boolean) = Column(Modifier.verticalScroll(rememberScrollState())) {
        CallReceivePage(
            config, idle, ready = ready, missing = emptyList(), controlsEnabled = true, canStartStandby = true, standbyNeedsSetup = !ready,
            onSetup = {}, onToggle = {}, onRules = {}, onBypass = {}, onProfile = {}, onResume = {}, onInstructions = {}, onStartStandby = {}, onPersona = {},
        )
    }

    @Test fun everyPage() = compose.checkForEveryone(
        mapOf<String, @Composable () -> Unit>(
            "answering" to { Receive(CallConfig(enabled = true, autoAnswer = true, incomingScope = IncomingScope.STRANGERS), ready = true) },
            "answering, not set up" to { Receive(CallConfig(), ready = false) },
            "sound" to { CallAudioScreen(CallConfig(), "Speakerphone", canConfigure = true, onMode = {}, onBack = {}) },
            "new call" to {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    CallTaskScreen(CallTaskDraft(), CallConfig(), idle, ready = true, editable = true, canDial = true, feedback = null, onSetup = {}, onConfirm = {}, onConfirmLocked = {}, voiceSummary = "This phone")
                }
            },
        ),
    )
}
