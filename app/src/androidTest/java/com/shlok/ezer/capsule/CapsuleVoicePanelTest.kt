package com.shlok.ezer.capsule

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.voice.HoldTalk
import com.shlok.ezer.voice.HoldToTalk
import com.shlok.ezer.voice.SpeechEngineSpec
import com.shlok.ezer.voice.SpeechEvent
import com.shlok.ezer.voice.SpeechSession
import com.shlok.ezer.voice.TalkDrop
import com.shlok.ezer.voice.VoiceSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CapsuleVoicePanelTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private class FakeSession : SpeechSession {
        val out = Channel<SpeechEvent>(Channel.UNLIMITED)
        override val events: Flow<SpeechEvent> = out.receiveAsFlow()
        override val live = true
        @Volatile var released = 0
        @Volatile var cancelled = 0
        override fun release() { released++ }
        override fun cancel() { cancelled++; out.close() }
    }

    private val sessions = mutableListOf<FakeSession>()
    private val voice = object : VoiceSource {
        override fun spec(): SpeechEngineSpec = SpeechEngineSpec.System(onDevice = true)
        override fun start(language: String?): SpeechSession = FakeSession().also { sessions += it }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val results = mutableListOf<Pair<TalkDrop, HoldToTalk.State>>()
    private lateinit var talk: HoldTalk

    @After fun tearDown() {
        compose.runOnUiThread { talk.abort() }
        scope.cancel()
    }

    
    private fun show(byTouch: Boolean, onCancel: (() -> Unit)?) {
        compose.runOnUiThread {
            talk = HoldTalk(compose.activity, { voice }, scope, onResult = { d, s -> results += d to s }, micGranted = { true })
            assertEquals(HoldTalk.Begin.Started, talk.begin("Listening", byTouch))
        }
        compose.setContent {
            EzerTheme(dark = false, reduceMotion = true) {
                CapsuleVoicePanel(talk, 900, 1000, 0, 0, tapSends = onCancel != null, onCancel = onCancel)
            }
        }
        compose.waitForIdle()
    }

    @Test fun arcTalkHasATappableCancelThatDropsTheTake() {
        var cancels = 0
        show(byTouch = false) {
            cancels++
            talk.finish(TalkDrop.Cancel)
        }
        compose.onNodeWithTag("capsule-voice-cancel", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Edit").assertDoesNotExist()
        compose.onNodeWithTag("capsule-voice-send").assertHasClickAction()
        compose.onNodeWithTag("capsule-voice-cancel").assertHasClickAction().performClick()
        compose.waitForIdle()
        assertEquals(1, cancels)
        assertFalse("panel collapses after cancel", talk.active)
        assertTrue("cancel must not send: $results", results.isEmpty())
        assertEquals(1, sessions.single().cancelled)
        assertEquals(0, sessions.single().released)
        compose.onNodeWithTag("capsule-voice").assertDoesNotExist()
    }

    @Test fun holdToTalkTargetsAreDropSpotsNotButtons() {
        show(byTouch = true, onCancel = null)
        compose.onNodeWithText("Edit").assertExists()
        compose.onNodeWithText("Cancel").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
    }
}
