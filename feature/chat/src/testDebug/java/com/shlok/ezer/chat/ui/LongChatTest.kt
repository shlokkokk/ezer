package com.shlok.ezer.chat.ui

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.settings.RecommendedTaskStore
import com.shlok.ezer.takeover.Takeover
import com.shlok.ezer.ui.theme.EzerTheme
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The whole chat page with a long history and with an answer that is still coming in. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class LongChatTest {
    @get:Rule val compose = createComposeRule()

    private val folder = File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "long-chat-${UUID.randomUUID()}")
    private val store = ConversationStore(folder)
    private val recommendations = RecommendedTaskStore(File(folder, "tasks")).also { it.ensureLoaded { emptyList() } }
    private val shownTask = MutableStateFlow<Pair<String, TaskState>?>(null)
    private val active = MutableStateFlow<List<String>>(emptyList())

    private val actions = object : TaskActions {
        override fun start(goal: String, conversationId: String) {}
        override fun cancelIn(conversationId: String) {}
        override fun resumeIn(conversationId: String) {}
        override fun takeOverIn(conversationId: String) {}
        override fun handBackIn(conversationId: String) {}
        override fun finishedMyselfIn(conversationId: String) {}
        override fun skipIn(conversationId: String) {}
        override fun answerIn(conversationId: String, text: String) {}
        override fun approveIn(conversationId: String, key: Int) {}
        override fun declineIn(conversationId: String, key: Int) {}
    }

    private val vm by lazy {
        ChatViewModel(
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None),
            actions, store, shownTask = shownTask, activeConversations = active, io = Dispatchers.Main.immediate,
        )
    }

    private fun show(rounds: Int) {
        for (i in 1..rounds) store.append(CHAT, Turn("Question $i", "The answer of round $i.", "succeeded"))
        compose.runOnUiThread { vm.openConversation(CHAT) }
        compose.setContent {
            EzerTheme {
                ChatScreen(
                    vm, Prerequisites.Check(emptyList()), MutableStateFlow(null), MutableStateFlow(false), reduceMotion = true,
                    onOpenDrawer = {}, openSettings = {}, recommendations = recommendations,
                )
            }
        }
        compose.waitForIdle()
    }

    private fun ask() {
        compose.runOnUiThread {
            vm.send("Write a long story", Prerequisites.Check(emptyList()))
            active.value = listOf(CHAT)
        }
        compose.waitForIdle()
    }

    /** One more piece of the answer, read on another thread as on the phone. */
    private fun write(text: String) {
        compose.runOnUiThread { shownTask.value = CHAT to TaskState.Running(step = 1, note = "", preview = text) }
        val last = text.substringAfterLast("\n\n")
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(last.lines().last().removePrefix("```"), substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    private fun story(parts: Int) = (1..parts).joinToString("\n\n") { "Part $it of the story, with a few words in it." }

    private fun top(part: Int): Dp = compose.onNodeWithText("Part $part of the story", substring = true).getUnclippedBoundsInRoot().top

    private fun drag(by: Dp) = compose.onNodeWithTag("chat-list").performTouchInput {
        // Ends slowly, so nothing glides on after the finger is gone.
        swipe(center, center + Offset(0f, by.toPx()), durationMillis = 1_500)
    }

    private fun assertAtTheEnd(part: Int) {
        val field = compose.onNodeWithTag("composer-field").getUnclippedBoundsInRoot().top
        val bottom = compose.onNodeWithText("Part $part of the story", substring = true).getUnclippedBoundsInRoot().bottom
        assertTrue("part $part ends at $bottom, the message field starts at $field", bottom <= field + 1.dp && field - bottom < 160.dp)
    }

    @Test
    fun theListFollowsAnAnswerThatComesInBitByBit() {
        show(3); ask()
        for (n in 1..40) write(story(n))
        assertAtTheEnd(40)
    }

    @Test
    fun aLargePieceAtOnceDoesNotLoseTheEnd() {
        show(3); ask()
        write(story(12))
        write(story(40))
        assertAtTheEnd(40)
        write(story(41))
        assertAtTheEnd(41)
    }

    @Test
    fun scrollingUpALittleIsEnoughToStayThere() {
        show(3); ask()
        for (n in 1..30) write(story(n))
        drag(140.dp)
        val before = top(24)
        for (n in 31..36) write(story(n))
        assertTrue("moved from $before to ${top(24)}", abs((top(24) - before).value) < 1f)
        compose.onNodeWithTag("scroll-to-bottom").assertIsDisplayed()
    }

    @Test
    fun evenAFewLinesUpAreKept() {
        show(3); ask()
        for (n in 1..30) write(story(n))
        drag(80.dp)
        val before = top(24)
        for (n in 31..36) write(story(n))
        assertTrue("moved from $before to ${top(24)}", abs((top(24) - before).value) < 1f)
    }

    @Test
    fun theLastWordsAreInViewToo() {
        show(3); ask()
        write(story(30) + "\n\n```kotlin\n" + (1..60).joinToString("\n") { "val line$it = $it" })
        compose.onNodeWithTag("scroll-to-bottom").assertDoesNotExist()
        val gap = compose.onNodeWithText("val line60", substring = true).getUnclippedBoundsInRoot().bottom - compose.onNodeWithTag("composer-field").getUnclippedBoundsInRoot().top
        assertTrue("the end is $gap below the message field", gap <= 1.dp)
    }

    @Test
    fun goingBackDownFollowsAgain() {
        show(3); ask()
        for (n in 1..30) write(story(n))
        drag(140.dp)
        write(story(32))
        compose.onNodeWithTag("scroll-to-bottom").performClick()
        compose.waitForIdle()
        for (n in 33..36) write(story(n))
        assertAtTheEnd(36)
    }

    @Test
    fun aThousandMessagesOpenAtTheEndWithoutBuildingThemAll() {
        show(500)
        compose.onNodeWithText("The answer of round 500.").assertIsDisplayed()
        val built = compose.onAllNodes(hasText("The answer of round", substring = true)).fetchSemanticsNodes().size
        assertTrue("$built answers were built", built in 1..40)
        assertEquals(500, vm.ui.value.exchanges.size)
    }

    private companion object { const val CHAT = "long" }
}
