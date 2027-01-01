package com.shlok.ezer.capsule

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.core.agent.RunProgress
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.model.ModelSwitch
import com.shlok.ezer.task.ConfirmationCopy
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.SAFE_TAP_MS
import com.shlok.ezer.ui.components.rememberSafeTap
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.theme.EzerTheme
import java.io.File
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h640dp-notnight-xxhdpi")
class CapsuleLookTest {
    @get:Rule val compose = createComposeRule()

    private fun shown(kind: CapsuleKind, text: String = "", acting: Boolean = false, progress: Float? = null, pill: Boolean = false) =
        CapsuleView.Shown(kind, text, acting = acting, progress = progress, pill = pill)

    private val states = listOf(
        shown(CapsuleKind.Idle), shown(CapsuleKind.Running, "Thinking"), shown(CapsuleKind.Running, "Opening Maps", acting = true),
        shown(CapsuleKind.Running, "Step 3 of 7", progress = 3f / 7), shown(CapsuleKind.Held, "Waiting for Wi-Fi"), shown(CapsuleKind.NeedConfirm, "Send"),
        shown(CapsuleKind.NeedAnswer, "Which one?"), shown(CapsuleKind.NeedTakeover, "Sign in"), shown(CapsuleKind.Done, "Done"), shown(CapsuleKind.Failed, "Failed"),
        shown(CapsuleKind.Cancelled, "Stopped"),
    )

    @Composable
    private fun Sheet() = Column(
        Modifier.testTag("sheet").fillMaxSize().background(EzerTheme.colors.fill).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        states.chunked(4).forEach { row -> Row { row.forEach { CapsuleContent(it, {}, {}, {}) } } }
        CapsuleContent(shown(CapsuleKind.NeedConfirm, "Needs your OK: send", pill = true), {}, {}, {})
        CapsuleContent(shown(CapsuleKind.Done, "Done · see the result", pill = true), {}, {}, {})
        for (view in listOf(states[1], states[3], states[4], states[5], states[8])) CapsuleContent(view, {}, {}, {}, island = true)
    }

    private fun looks(name: String, look: GalleryLook) {
        compose.setContent { GalleryFrame(look) { Sheet() } }
        compose.onNodeWithTag("sheet").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))
    }

    @Test fun statesLight() = looks("capsule-states-light", GalleryLook())

    @Test fun statesDark() = looks("capsule-states-dark", GalleryLook(dark = true))

    private val chat = CardView.Chat("c", CardRun(CapsuleRun("a", "c", TaskState.Running(2, "")), CapsuleKind.Running, "Drawing a poster"), CardContent.Working(listOf("Drawing a poster")))

    private object NoActions : CardActions {
        override fun collapse() = Unit
        override fun stop(runKey: String) = Unit
        override fun takeOver(runKey: String) = Unit
        override fun resume(runKey: String) = Unit
        override fun answer(runKey: String, text: String) = Unit
        override fun approve(runKey: String, requestKey: Int) = Unit
        override fun decline(runKey: String, requestKey: Int) = Unit
        override fun openEzer(conversationId: String) = Unit
        override fun zoom(on: Boolean) = Unit
        override fun openInput() = Unit
        override fun draft(text: String) = Unit
        override fun send() = Unit
        override fun freshChat(fresh: Boolean) = Unit
        override fun loadEarlier() = Unit
        override fun captureScreen() = Unit
        override fun dropScreen() = Unit
    }

    @Test
    fun theCardSaysWhichModelFailedAndCanStopTheNextOne() {
        val switch = ModelSwitch("imagen-4", "flux-1.1-pro", IllegalStateException())
        compose.setContent { GalleryFrame(GalleryLook()) { CapsuleCard(chat, null, false, NoActions, { null }, Modifier.testTag("card"), switched = switch) } }
        compose.onNodeWithText("flux-1.1-pro", substring = true).assertExists()
        compose.onNodeWithTag("backup-cancel").assertHasClickAction()
        compose.onNodeWithTag("card").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "capsule-card-backup.png"))
    }

    private fun tasks(look: GalleryLook, name: String) {
        val asked = mutableListOf<String>()
        val actions = object : CardActions by NoActions { override fun showTask(conversationId: String) { asked += conversationId } }
        val tasks = listOf(
            CardTask("c", "Drawing a poster", CapsuleKind.Running, open = true), CardTask("d", "Book a table for two on Friday", CapsuleKind.NeedAnswer, open = false),
            CardTask("e", "Weather", CapsuleKind.Done, open = false),
        )
        compose.setContent { GalleryFrame(look) { CapsuleCard(chat, null, false, actions, { null }, Modifier.testTag("card"), tasks = tasks) } }
        compose.onNodeWithText("Book a table", substring = true).performClick()
        assertEquals(listOf("d"), asked)
        compose.onNodeWithTag("card").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))
    }

    @Test fun anotherTaskIsOneTapAway() = tasks(GalleryLook(dark = true, reduceMotion = true), "capsule-card-tasks")

    @Test fun anotherTaskIsOneTapAwayWithLargeText() = tasks(GalleryLook(largeText = true, rightToLeft = true, reduceMotion = true), "capsule-card-tasks-large")

    @Test
    fun aQuestionBeforeSendingCanAlsoStopTheTask() {
        val stopped = mutableListOf<String>()
        val actions = object : CardActions by NoActions { override fun stop(runKey: String) { stopped += runKey } }
        val asks = CardView.Detail(chat.run!!, CardContent.Confirm("Needs your OK: send", "In Chat · To: Nora · Content: On my way", 1, taskWide = true))
        compose.setContent { GalleryFrame(GalleryLook()) { CapsuleCard(asks, null, false, actions, { null }, Modifier.testTag("card")) } }
        compose.onNodeWithText(ConfirmationCopy.NOTE).assertDoesNotExist()
        compose.onNodeWithTag("capsule-confirm-stop").performClick()
        assertEquals(listOf("a"), stopped)
        compose.onNodeWithTag("card").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "capsule-card-confirm.png"))
    }

    private class Ear : com.shlok.ezer.voice.VoiceSource {
        val out = kotlinx.coroutines.channels.Channel<com.shlok.ezer.voice.SpeechEvent>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        override fun spec() = com.shlok.ezer.voice.SpeechEngineSpec.System(onDevice = true)
        override fun start(language: String?) = object : com.shlok.ezer.voice.SpeechSession {
            override val events = out.receiveAsFlow()
            override val live = true
            override fun release() = Unit
            override fun cancel() { out.close() }
        }
    }

    private val taps = mutableListOf<String>()

    private fun listening(look: GalleryLook, byTouch: Boolean, words: String = "") {
        val ear = Ear()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main.immediate)
        val talk = com.shlok.ezer.voice.HoldTalk(org.robolectric.RuntimeEnvironment.getApplication(), { ear }, scope, { _, _ -> }, { true })
        talk.begin("Listening", byTouch)
        compose.setContent {
            GalleryFrame(look) {
                CapsuleVoicePanel(talk, 150, 260, 72, 72, tapSends = !byTouch, onCancel = { taps += "cancel" }.takeIf { !byTouch }, onSend = { taps += "send" })
            }
        }
        ear.out.trySend(com.shlok.ezer.voice.SpeechEvent.Partial(words, ""))
        ear.out.trySend(com.shlok.ezer.voice.SpeechEvent.Level(0.7f))
        compose.waitForIdle()
    }

    private fun shot(name: String) = compose.onNodeWithTag("capsule-voice").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))

    @Test
    fun afterATapTheListeningCardHasItsOwnButtons() {
        listening(GalleryLook(dark = true, reduceMotion = true), byTouch = false)
        for (name in listOf("cancel", "send")) compose.onNodeWithTag("capsule-voice-$name").assertHasClickAction().performClick()
        assertEquals(listOf("cancel", "send"), taps)
        compose.onNodeWithText("Edit").assertDoesNotExist()
        shot("capsule-listening-tap")
    }

    @Test
    fun whileHoldingTheWordsCanBeDroppedOnEditOrCancel() {
        listening(GalleryLook(reduceMotion = true), byTouch = true, words = "Send Nora the photos from Sunday")
        compose.onNodeWithText("Edit").assertExists()
        compose.onNodeWithTag("capsule-voice-send").assertDoesNotExist()
        shot("capsule-listening-hold")
    }

    @Test
    fun theListeningCardFitsLargeTextAndOtherDirections() {
        listening(GalleryLook(largeText = true, rightToLeft = true, reduceMotion = true), byTouch = false, words = "Send Nora the photos from Sunday and ask when she is free")
        for (name in listOf("cancel", "send")) compose.onNodeWithTag("capsule-voice-$name").assertHasClickAction()
        shot("capsule-listening-large")
    }

    @Test
    fun everyWorkingStateHasAShapeOfItsOwn() {
        assertEquals(RingShape.entries.toSet(), states.mapNotNull { RingShape.of(it, it.kind.needsYou) }.toSet())
        for (kind in listOf(CapsuleKind.Idle, CapsuleKind.Done, CapsuleKind.Failed, CapsuleKind.Cancelled)) assertNull("$kind", RingShape.of(shown(kind), need = false))
    }

    @Test
    fun onlyARealCountFillsTheRing() {
        assertEquals(0.5f, CapsuleModel.share(RunProgress.Replay(2, 4))!!, 0.001f)
        assertEquals(1f, CapsuleModel.share(RunProgress.Task("Files", 9, 4, null))!!, 0.001f)
        for (p in listOf(RunProgress.Batch(3), RunProgress.WaitingForApp("Maps"), RunProgress.Task("Files", 3, null, null), RunProgress.Replay(0, 0))) assertNull("$p", CapsuleModel.share(p))
    }

    @Test
    fun aTapRightAfterTheQuestionAppearedDoesNotCount() {
        var now = 1_000L
        var question by mutableStateOf("first")
        val allowed = mutableListOf<String>()
        compose.setContent { GalleryFrame(GalleryLook()) { EzerButton("Allow", rememberSafeTap(question, { now }) { allowed += question }) } }
        fun tap() = compose.onNodeWithText("Allow").performClick()
        now += SAFE_TAP_MS - 1; tap()
        assertEquals(emptyList<String>(), allowed)
        now += 1; tap()
        assertEquals(listOf("first"), allowed)
        // The next question takes the same place, so it gets its own wait.
        question = "second"
        compose.waitForIdle(); tap()
        assertEquals(listOf("first"), allowed)
        now += SAFE_TAP_MS; tap()
        assertEquals(listOf("first", "second"), allowed)
    }
}
