package com.shlok.ezer.capsule

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.task.ConfirmationCopy
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CapsuleCardContentTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()

    @get:Rule val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val actions = object : CardActions {
        override fun collapse() { calls += "collapse" }
        override fun stop(runKey: String) { calls += "stop $runKey" }
        override fun takeOver(runKey: String) { calls += "takeOver $runKey" }
        override fun resume(runKey: String) { calls += "resume $runKey" }
        override fun answer(runKey: String, text: String) { calls += "answer $runKey $text" }
        override fun approve(runKey: String, requestKey: Int) { calls += "approve $runKey $requestKey" }
        override fun decline(runKey: String, requestKey: Int) { calls += "decline $runKey $requestKey" }
        override fun openEzer(conversationId: String) { calls += "open $conversationId" }
        override fun zoom(on: Boolean) { calls += "zoom $on" }
        override fun openInput() { calls += "openInput" }
        override fun draft(text: String) { calls += "draft $text" }
        override fun send() { calls += "send" }
        override fun freshChat(fresh: Boolean) { calls += "fresh $fresh" }
        override fun loadEarlier() { calls += "earlier" }
        override fun captureScreen() { calls += "capture" }
        override fun dropScreen() { calls += "drop" }
        override fun hideCapsule() { calls += "hide" }
        override fun setFollowUpMode(mode: com.shlok.ezer.chat.FollowUpMode) { calls += "mode:$mode" }
        override fun teach() { calls += "teach" }
        override fun voiceChat() { calls += "voiceChat" }
    }

    private fun run(key: String, state: TaskState, kind: CapsuleKind, line: String = "", startedAt: Long? = null, ahead: Int = 0) =
        CardRun(CapsuleRun(key, "c-$key", state, goal = "Buy two tubes of toothpaste"), kind, line, startedAt, ahead)

    private fun detail(r: CardRun) = CardView.Detail(r, CapsuleCards.content(r))

    private fun show(card: CardView, preview: Bitmap? = null, zoomed: Boolean = false, thread: ChatThread? = null, input: CardInputUi = CardInputUi()) {
        compose.setContent {
            EzerTheme(dark = false, reduceMotion = true) {
                androidx.compose.runtime.CompositionLocalProvider(com.shlok.ezer.ui.components.LocalScreenShots provides shots) {
                    CapsuleCard(card, preview, zoomed, actions, { if (it == null) null else "0:23" }, thread = thread, height = 420.dp, input = input)
                }
            }
        }
    }

    
    private val at = java.time.LocalDateTime.of(2026, 10, 28, 19, 42).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val shots = com.shlok.ezer.ui.components.ScreenShots { _, id ->
        when (id) {
            "s1" -> com.shlok.ezer.ui.components.ShownScreen(com.shlok.ezer.core.engine.screen.user.UserScreen("s1", at, "com.android.settings", "Settings"),
                Bitmap.createBitmap(90, 200, Bitmap.Config.ARGB_8888).asImageBitmap())
            "s2" -> com.shlok.ezer.ui.components.ShownScreen(com.shlok.ezer.core.engine.screen.user.UserScreen("s2", at, "com.example.bank", "Bank", blocked = true), null)
            else -> null
        }
    }

    private fun idleThread(vararg userTexts: String) = CapsuleThreads.build(
        userTexts.mapIndexed { i, t -> PastTurn(com.shlok.ezer.core.agent.Turn(t, "Got it", "succeeded", runId = "r$i")) },
        CapsuleThreads.PAGE, emptyList(),
    )

    private fun footerTextLayout(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }

    private fun assertEightDpVerticalLinkPadding(text: String) {
        val bounds = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot
        val textHeight = footerTextLayout(text).size.height
        assertEquals(with(compose.density) { 16.dp.toPx() }, bounds.height - textHeight, 1f)
    }

    @Test fun shortFooterLinksStayOnOneRow() {
        val primary = "A primary link over sixteen chars"
        compose.setContent {
            EzerTheme(dark = false, reduceMotion = true) {
                Box(Modifier.width(360.dp).testTag("short-footer")) {
                    FooterLinks(actions, primary to { calls += "primary" })
                }
            }
        }

        val first = compose.onNodeWithText(primary).fetchSemanticsNode().boundsInRoot
        val second = compose.onNodeWithText(CardCopy.HIDE_CAPSULE).fetchSemanticsNode().boundsInRoot
        val separator = compose.onNodeWithText("·").fetchSemanticsNode().boundsInRoot
        val footer = compose.onNodeWithTag("short-footer").fetchSemanticsNode().boundsInRoot
        assertEquals("measured short links stay together despite character count", first.center.y, second.center.y, 1f)
        assertTrue(first.right <= separator.left && separator.right <= second.left)
        assertTrue(first.left >= footer.left && second.right <= footer.right)
        assertEquals(1, footerTextLayout(primary).lineCount)
        assertEquals(1, footerTextLayout(CardCopy.HIDE_CAPSULE).lineCount)
        assertEightDpVerticalLinkPadding(primary)
        assertEightDpVerticalLinkPadding(CardCopy.HIDE_CAPSULE)
        compose.onNodeWithText(primary).performTouchInput { click(center) }
        compose.onNodeWithText(CardCopy.HIDE_CAPSULE).performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(listOf("primary", "hide"), calls) }
    }

    @Test fun longFooterLinksWrapByMeasuredWidth() {
        // Twelve wide glyphs at large font need more width than the narrow card; a character-count rule would keep one row.
        val primary = "WWWWWWWWWWWW"
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                EzerTheme(dark = false, reduceMotion = true) {
                    Box(Modifier.width(220.dp).testTag("long-footer")) {
                        FooterLinks(actions, primary to { calls += "primary" })
                    }
                }
            }
        }

        val first = compose.onNodeWithText(primary).fetchSemanticsNode().boundsInRoot
        val second = compose.onNodeWithText(CardCopy.HIDE_CAPSULE).fetchSemanticsNode().boundsInRoot
        val footer = compose.onNodeWithTag("long-footer").fetchSemanticsNode().boundsInRoot
        assertTrue("second complete link wraps below the first: $first / $second", first.bottom <= second.top + 1f)
        assertTrue(first.left >= footer.left && first.right <= footer.right)
        assertTrue(second.left >= footer.left && second.right <= footer.right)
        val primaryLayout = footerTextLayout(primary)
        val hideLayout = footerTextLayout(CardCopy.HIDE_CAPSULE)
        assertTrue("primary layout: ${primaryLayout.lineCount} lines, ${primaryLayout.size}", primaryLayout.lineCount > 1)
        assertTrue("primary clipped: ${primaryLayout.lineCount} lines, ${primaryLayout.size}", !primaryLayout.hasVisualOverflow)
        assertEquals(1, hideLayout.lineCount)
        val hideGlyphWidth = hideLayout.getLineRight(0) - hideLayout.getLineLeft(0)
        assertTrue("complete hide label fits its measured link: $hideGlyphWidth / ${hideLayout.size.width}", hideGlyphWidth <= hideLayout.size.width + 1f)
        assertEightDpVerticalLinkPadding(primary)
        assertEightDpVerticalLinkPadding(CardCopy.HIDE_CAPSULE)
        compose.onNodeWithText(primary).performTouchInput { click(center) }
        compose.onNodeWithText(CardCopy.HIDE_CAPSULE).performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(listOf("primary", "hide"), calls) }
    }

    @Test fun threadShowsScreenMessageWithTagAndWords() {
        show(CardView.Chat("c1", title = "t"), thread = idleThread("[[screen:s1]]", "[[screen:s1]]\nAny catch in item three?", "[[screen:s2]]"))
        val tag = "Your current screen · Settings · 19:42"
        compose.waitUntil(5_000) { compose.onAllNodesWithText(tag, useUnmergedTree = true).fetchSemanticsNodes().size == 1 }
        compose.onAllNodesWithTag("screen-thumb", useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithText("Any catch in item three?", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(com.shlok.ezer.i18n.ScreenCopy.BLOCKED, useUnmergedTree = true).assertIsDisplayed()
        compose.onAllNodesWithText("[[screen:", substring = true, useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithTag("capsule-thread").performScrollToIndex(0)
        compose.waitUntil(5_000) { compose.onAllNodesWithText(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText(tag, useUnmergedTree = true)[0].assertIsDisplayed()
        compose.onAllNodesWithText("[[screen:", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun cameraButtonLeftOfInputCapturesScreen() {
        show(CardView.Chat("c1", title = "t"), thread = idleThread())
        compose.onNodeWithTag("capsule-camera").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf("capture"), calls) }
        val camera = compose.onNodeWithTag("capsule-camera").fetchSemanticsNode().boundsInRoot
        val field = compose.onNodeWithTag("capsule-input").fetchSemanticsNode().boundsInRoot
        assertTrue("screenshot button is left of the input", camera.right <= field.left)
    }

    @Test fun attachmentChipShowsScreenAndCanBeSentOrRemoved() {
        val screen = com.shlok.ezer.core.engine.screen.user.UserScreen("", at, "com.android.settings", "Settings")
        val pending = PendingScreen(com.shlok.ezer.core.engine.screen.user.CapturedScreen(byteArrayOf(1), screen),
            Bitmap.createBitmap(90, 200, Bitmap.Config.ARGB_8888).asImageBitmap())
        show(CardView.Chat("c1", title = "t"), thread = idleThread(), input = CardInputUi(screen = pending))
        compose.onNodeWithTag("capsule-attachment").assertIsDisplayed()
        compose.onNodeWithText(com.shlok.ezer.i18n.ScreenCopy.TAG, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Settings · 19:42", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("capsule-send").performClick()
        compose.onNodeWithTag("capsule-attachment-remove").performClick()
        compose.runOnIdle { assertEquals(listOf("send", "drop"), calls) }
    }

    @Test fun blockedChipSaysNotCaptured() {
        val screen = com.shlok.ezer.core.engine.screen.user.UserScreen("", at, "com.example.bank", "Bank", blocked = true)
        show(CardView.Chat("c1", title = "t"), thread = idleThread(),
            input = CardInputUi(screen = PendingScreen(com.shlok.ezer.core.engine.screen.user.CapturedScreen(null, screen), null)))
        compose.onNodeWithText(com.shlok.ezer.i18n.ScreenCopy.BLOCKED, useUnmergedTree = true).assertIsDisplayed()
    }

    private fun chat(r: CardRun) = CardView.Chat(r.run.conversationId, r, CapsuleCards.content(r))

    
    private fun history(n: Int, lines: Int = 1) = CapsuleThreads.build(
        (1..n).map { i -> PastTurn(com.shlok.ezer.core.agent.Turn("Question $i", (1..lines).joinToString("\n") { "Answer $i line $it" }, "succeeded", runId = "r$i")) },
        CapsuleThreads.PAGE, emptyList(),
    )

    @Test fun runningShowsStepsElapsedStopAndLink() {
        show(detail(run("a", TaskState.Running(3, "n", "tap"), CapsuleKind.Running, "Searching toothpaste", startedAt = 0L)))
        compose.onNodeWithText("Buy two tubes of toothpaste").assertIsDisplayed()
        compose.onNodeWithText("Working · 0:23").assertIsDisplayed()
        compose.onNodeWithText("Searching toothpaste").assertIsDisplayed()
        compose.onAllNodesWithText(CardCopy.STOP).assertCountEquals(0)
        compose.onNodeWithContentDescription(CardCopy.STOP).performClick()
        compose.onNodeWithText(CardCopy.SEE_PROCESS).performClick()
        compose.onNodeWithContentDescription(CardCopy.COLLAPSE).performClick()
        assertEquals(listOf("stop a", "open c-a", "collapse"), calls)
    }

    @Test fun previewShowsAndZooms() {
        val frame = Bitmap.createBitmap(36, 80, Bitmap.Config.ARGB_8888)
        show(detail(run("a", TaskState.Running(3, "n", "tap"), CapsuleKind.Running, "Searching")), preview = frame)
        compose.onNodeWithContentDescription(CardCopy.SCREEN).performClick()
        assertEquals(listOf("zoom true"), calls)
    }

    @Test fun zoomedClosesOnTap() {
        val frame = Bitmap.createBitmap(36, 80, Bitmap.Config.ARGB_8888)
        show(detail(run("a", TaskState.Running(3, "n", "tap"), CapsuleKind.Running, "Searching")), preview = frame, zoomed = true)
        compose.onNodeWithTag("capsule-zoom").performClick()
        assertEquals(listOf("zoom false"), calls)
    }

    @Test fun noPreviewWithoutFrames() {
        show(detail(run("a", TaskState.Running(3, "n", "tap"), CapsuleKind.Running, "Searching")))
        compose.onAllNodesWithTag("capsule-screen").assertCountEquals(0)
    }

    @Test fun takeoverHasTakeOverAndStop() {
        show(detail(run("a", TaskState.WaitingTakeover("payment", "Enter payment password"), CapsuleKind.NeedTakeover, "Needs you: payment")))
        compose.onNodeWithText("Enter payment password").assertIsDisplayed()
        compose.onNodeWithText(CardCopy.TAKE_OVER).performClick()
        compose.onNodeWithText(CardCopy.STOP).performClick()
        assertEquals(listOf("takeOver a", "stop a"), calls)
    }

    @Test fun queuedTakeoverCannotTakeOverYet() {
        show(detail(run("a", TaskState.WaitingTakeover("login", "Please sign in"), CapsuleKind.NeedTakeover, "Needs you: sign in", ahead = 1)))
        compose.onNodeWithText(CapsuleCards.QUEUED_AHEAD).assertIsDisplayed()
        compose.onAllNodesWithTag("capsule-card").assertCountEquals(1)
        compose.onNodeWithText(CardCopy.TAKE_OVER).assertDoesNotExist()
    }

    @Test fun confirmOffersOnceOrDecline() {
        val r = run("a", TaskState.Idle, CapsuleKind.NeedConfirm)
        show(CardView.Detail(r, CardContent.Confirm("Needs your OK: place order", "Amount: \$19.90", 9, spends = true)))
        compose.onNodeWithText(ConfirmationCopy.NOTE).assertIsDisplayed()
        android.os.SystemClock.sleep(com.shlok.ezer.ui.components.SAFE_TAP_MS)
        compose.onNodeWithText(CardCopy.APPROVE_ONCE_ONLY).performClick()
        compose.onNodeWithText(CardCopy.DECLINE).performClick()
        assertEquals(listOf("approve a 9", "decline a 9"), calls)
    }

    @Test fun questionOptionsAnswer() {
        show(detail(run("a", TaskState.WaitingInput("Which one?", listOf("Large", "Small")), CapsuleKind.NeedAnswer)))
        compose.onNodeWithText("Small").performClick()
        assertEquals(listOf("answer a Small"), calls)
    }

    @Test fun questionInputOpensOnTap() {
        show(detail(run("a", TaskState.WaitingInput("What time do we leave?"), CapsuleKind.NeedAnswer)))
        compose.onNodeWithTag("capsule-input").performClick()
        assertEquals(listOf("openInput"), calls)
    }

    @Test fun openInputTypesAndSends() {
        var ui by mutableStateOf(CardInputUi(open = true))
        val typing = object : CardActions by actions {
            override fun draft(text: String) { ui = ui.copy(draft = text) }
        }
        val card = detail(run("a", TaskState.Running(1, "n"), CapsuleKind.Running, "Searching"))
        compose.setContent {
            EzerTheme(dark = false, reduceMotion = true) { CapsuleCard(card, null, false, typing, { null }, input = ui) }
        }
        compose.onNodeWithTag("capsule-field").performTextInput("Switch to mint")
        compose.onNodeWithContentDescription(CardCopy.SEND).performClick()
        assertEquals("Switch to mint", ui.draft)
        assertEquals(listOf("send"), calls)
    }

    @Test fun keptDraftShowsClosedAndTypingContinuesAtTheEnd() {
        var ui by mutableStateOf(CardInputUi(draft = "Please send th"))
        val typing = object : CardActions by actions {
            override fun draft(text: String) { ui = ui.copy(draft = text) }
        }
        val card = detail(run("a", TaskState.Running(1, "n"), CapsuleKind.Running, "Searching"))
        compose.setContent {
            EzerTheme(dark = false, reduceMotion = true) { CapsuleCard(card, null, false, typing, { null }, input = ui) }
        }
        compose.onNodeWithText("Please send th").assertIsDisplayed()
        ui = ui.copy(open = true)
        compose.onNodeWithTag("capsule-field").performTextInput("is text")
        compose.runOnIdle { assertEquals("Please send this text", ui.draft) }
        ui = ui.withSpoken(" to Sam")
        compose.onNodeWithTag("capsule-field").performTextInput(" now")
        compose.runOnIdle { assertEquals("Please send this text to Sam now", ui.draft) }
    }

    @Test fun noInputWhileTakeoverOrConfirm() {
        show(detail(run("a", TaskState.WaitingTakeover("login", "Please sign in"), CapsuleKind.NeedTakeover, "Needs you: sign in")))
        compose.onAllNodesWithTag("capsule-input").assertCountEquals(0)
    }

    @Test fun idleTeachStaysFoldedAboveTheInput() {
        show(CardView.Chat("c1", title = "Buy toothpaste"), thread = history(1))
        compose.onNodeWithText("Teach Ezer").assertDoesNotExist()
        val shelf = compose.onNodeWithTag("capsule-teach-shelf").assertIsDisplayed().fetchSemanticsNode()
        val input = compose.onNodeWithTag("capsule-input").fetchSemanticsNode()
        assertTrue("arrow is above the input bar", shelf.boundsInRoot.bottom <= input.boundsInRoot.top)
        with(compose.density) {
            assertTrue("only one arrow remains when collapsed", shelf.boundsInRoot.height <= 32.dp.toPx())
        }
        assertEquals("Show Teach Ezer", shelf.config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription])
        compose.onNodeWithTag("capsule-teach-shelf").performClick()
        compose.onNodeWithText("Teach Ezer").assertIsDisplayed().performClick()
        assertEquals(listOf("teach"), calls)
        val opened = compose.onNodeWithTag("capsule-teach-shelf").fetchSemanticsNode()
        val inputAfter = compose.onNodeWithTag("capsule-input").fetchSemanticsNode()
        assertEquals("Hide Teach Ezer", opened.config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription])
        assertTrue("arrow is still above the input bar after expanding", opened.boundsInRoot.bottom <= inputAfter.boundsInRoot.top)
        compose.onNodeWithTag("capsule-teach-shelf").performClick()
        compose.onNodeWithText("Teach Ezer").assertDoesNotExist()
    }

    @Test fun idleShelfOffersVoiceChat() {
        show(CardView.Chat("c1", title = "Buy toothpaste"), thread = history(1))
        compose.onNodeWithText("Voice chat").assertDoesNotExist()
        compose.onNodeWithTag("capsule-teach-shelf").performClick()
        compose.onNodeWithText("Voice chat").assertIsDisplayed().performClick()
        assertEquals(listOf("voiceChat"), calls)
    }

    @Test fun runningChatDoesNotShowTeachShelf() {
        val r = run("a", TaskState.Running(1, "n"), CapsuleKind.Running)
        show(chat(r), thread = CapsuleThreads.build(emptyList(), CapsuleThreads.PAGE, listOf(r)))
        compose.onAllNodesWithTag("capsule-teach-shelf").assertCountEquals(0)
        compose.onNodeWithText("Teach Ezer").assertDoesNotExist()
    }

    @Test fun idleCardContinuesOrStartsFresh() {
        show(CardView.Chat("c1", title = "Buy toothpaste"), thread = history(1))
        compose.onNodeWithText("Continue “Buy toothpaste”").assertIsDisplayed()
        compose.onNodeWithText("Answer 1 line 1").assertIsDisplayed()
        compose.onNodeWithText(CapsuleCards.HINT_START).assertIsDisplayed()
        compose.onNodeWithText(CardCopy.NEW_CHAT).performClick()
        assertEquals(listOf("fresh true"), calls)
    }

    @Test fun heldResumesOnlyWhenResumable() {
        show(detail(run("a", TaskState.Held(com.shlok.ezer.core.agent.GateReason("x", "Waiting for you to turn on location", resumable = true)), CapsuleKind.Held)))
        compose.onNodeWithText("Waiting for you to turn on location").assertIsDisplayed()
        compose.onNodeWithText(CardCopy.RESUME).performClick()
        assertEquals(listOf("resume a"), calls)
    }

    @Test fun finishedRunIsAChatCardWithItsConversation() {
        val r = run("a", TaskState.Succeeded("Toothpaste ordered"), CapsuleKind.Done)
        val past = listOf(PastTurn(com.shlok.ezer.core.agent.Turn("Morning", "Good morning", "succeeded", runId = "r0")))
        val thread = CapsuleThreads.build(past, CapsuleThreads.PAGE, listOf(r)) { listOf("Shopping") }
        show(chat(r), thread = thread)
        compose.onAllNodesWithText("Morning").assertCountEquals(2)
        compose.onNodeWithText("✓ Shopping · Done").assertIsDisplayed()
        compose.onNodeWithText("Toothpaste ordered").assertIsDisplayed()
        compose.onAllNodesWithTag("capsule-screen").assertCountEquals(0)
        compose.onNodeWithText(CapsuleCards.HINT_CONTINUE).assertIsDisplayed()
        compose.onNodeWithText(CardCopy.BACK_TO_EZER).performClick()
        assertEquals(listOf("open c-a"), calls)
    }

    @Test fun chatInputOpensOnTapAndStreamingChatHasStop() {
        val r = run("a", TaskState.Running(1, "n"), CapsuleKind.Running)
        show(chat(r), thread = CapsuleThreads.build(emptyList(), CapsuleThreads.PAGE, listOf(r)))
        compose.onNodeWithTag("capsule-input").performClick()
        compose.onNodeWithContentDescription(CardCopy.STOP).performClick()
        assertEquals(listOf("openInput", "stop a"), calls)
    }

    @Test fun chatQuestionKeepsItsOptionsPinned() {
        val r = run("a", TaskState.WaitingInput("Which one?", listOf("Large", "Small")), CapsuleKind.NeedAnswer)
        show(chat(r), thread = CapsuleThreads.build(emptyList(), CapsuleThreads.PAGE, listOf(r)))
        compose.onNodeWithText("Which one?").assertIsDisplayed()
        compose.onNodeWithText("Small").performClick()
        assertEquals(listOf("answer a Small"), calls)
    }

    @Test fun chatOpensAtTheLatestQuestionAndScrollsUpForEarlier() {
        show(CardView.Chat("c1", title = "Question 1"), thread = history(25, lines = 3))
        compose.onNodeWithText("Question 25").assertIsDisplayed()
        compose.onNodeWithText("Question 20").assertIsNotDisplayed()
        repeat(30) { compose.onNodeWithTag("capsule-thread").performTouchInput { swipeDown() } }
        compose.onNodeWithText("Question 16").assertIsDisplayed()
        compose.runOnIdle { assertTrue("earlier" in calls) }
    }

    @Test fun longTakeoverScrollsWhileButtonsStay() {
        val body = (1..60).joinToString("\n") { "Row $it" }
        show(detail(run("a", TaskState.WaitingTakeover("login", body), CapsuleKind.NeedTakeover, "Needs you: sign in")))
        val area = compose.onNodeWithTag("capsule-scroll").fetchSemanticsNode()
        val text = compose.onNodeWithText("Row 1", substring = true).fetchSemanticsNode()
        org.junit.Assert.assertTrue("capped: ${area.size.height} < ${text.size.height}", area.size.height < text.size.height)
        val before = text.positionInRoot.y
        repeat(3) { compose.onNodeWithTag("capsule-scroll").performTouchInput { swipeUp() } }
        val after = compose.onNodeWithText("Row 1", substring = true).fetchSemanticsNode().positionInRoot.y
        org.junit.Assert.assertTrue("scrolled: $after < $before", after < before)
        compose.onNodeWithText(CardCopy.TAKE_OVER).assertIsDisplayed()
        compose.onNodeWithText(CardCopy.SEE_PROCESS).assertIsDisplayed()
    }

    @Test fun chatCardIsFixedWhateverTheContent() {
        var card by mutableStateOf<CardView>(chat(run("b", TaskState.Succeeded("Done"), CapsuleKind.Done)))
        var thread by mutableStateOf(history(1))
        compose.setContent {
            EzerTheme(dark = false, reduceMotion = true) { CapsuleCard(card, null, false, actions, { null }, thread = thread, height = 420.dp) }
        }
        compose.onNodeWithTag("capsule-card").assertHeightIsEqualTo(420.dp)
        thread = history(10, lines = 8)
        compose.waitForIdle()
        compose.onNodeWithTag("capsule-card").assertHeightIsEqualTo(420.dp)
        card = CardView.Chat(null)
        thread = ChatThread(emptyList())
        compose.waitForIdle()
        compose.onNodeWithTag("capsule-card").assertHeightIsEqualTo(420.dp)
    }

    @Test fun taskCardWrapsItsContentAndTheChatCardDoesNot() {
        val height = 520.dp
        val frame = Bitmap.createBitmap(36, 80, Bitmap.Config.ARGB_8888)
        val r = run("a", TaskState.Running(3, "n", "tap"), CapsuleKind.Running, "Searching")
        var card by mutableStateOf<CardView>(CardView.Detail(r, CardContent.Working(listOf("Open Shopping", "Search toothpaste", "Pick the first"))))
        compose.setContent {
            EzerTheme(dark = false, reduceMotion = true) { CapsuleCard(card, frame, false, actions, { null }, thread = history(1), height = height) }
        }
        val task = compose.onNodeWithTag("capsule-card").fetchSemanticsNode().size.height
        val screen = compose.onNodeWithTag("capsule-screen").fetchSemanticsNode().size.height
        val full = with(compose.density) { height.roundToPx() }
        assertTrue("wraps: $task < $full", task < full)
        assertTrue("fits the preview: $task > $screen", task > screen)
        compose.onNodeWithTag("capsule-screen").assertIsDisplayed()
        compose.onNodeWithText("Pick the first").assertIsDisplayed()
        card = chat(run("a", TaskState.Succeeded("Done"), CapsuleKind.Done))
        compose.waitForIdle()
        compose.onNodeWithTag("capsule-card").assertHeightIsEqualTo(height)
    }

    @Test fun longTaskCardIsCappedAndScrollsWhileButtonsStay() {
        val frame = Bitmap.createBitmap(36, 80, Bitmap.Config.ARGB_8888)
        val body = (1..60).joinToString("\n") { "Row $it" }
        show(detail(run("a", TaskState.WaitingTakeover("login", body), CapsuleKind.NeedTakeover, "Needs you: sign in")), preview = frame)
        compose.onNodeWithTag("capsule-card").assertHeightIsEqualTo(420.dp)
        val area = compose.onNodeWithTag("capsule-scroll").fetchSemanticsNode()
        val text = compose.onNodeWithText("Row 1", substring = true).fetchSemanticsNode()
        assertTrue("capped: ${area.size.height} < ${text.size.height}", area.size.height < text.size.height)
        compose.onNodeWithTag("capsule-screen").assertIsDisplayed()
        compose.onNodeWithText(CardCopy.TAKE_OVER).assertIsDisplayed()
        compose.onNodeWithText(CardCopy.SEE_PROCESS).assertIsDisplayed()
    }

    
    private fun offScreen(text: String) {
        val nodes = compose.onAllNodesWithText(text)
        if (nodes.fetchSemanticsNodes().isNotEmpty()) nodes[0].assertIsNotDisplayed()
    }

    private fun working(n: Int) = CardView.Detail(
        run("a", TaskState.Running(3, "n", "tap"), CapsuleKind.Running, "Searching"), CardContent.Working((1..n).map { "Step $it" }),
    )

    @Test fun manyStepsFitThePreviewHeightNewestAtTheBottom() {
        val height = 520.dp
        val frame = Bitmap.createBitmap(36, 80, Bitmap.Config.ARGB_8888)
        var card by mutableStateOf<CardView>(working(30))
        compose.setContent {
            EzerTheme(dark = false, reduceMotion = true) { CapsuleCard(card, frame, false, actions, { null }, height = height) }
        }
        val steps = compose.onNodeWithTag("capsule-steps").fetchSemanticsNode().size.height
        val screen = compose.onNodeWithTag("capsule-screen").fetchSemanticsNode().size.height
        val cardHeight = compose.onNodeWithTag("capsule-card").fetchSemanticsNode().size.height
        assertTrue("steps fit the preview: $steps <= $screen", steps <= screen + 1)
        assertTrue("card not stretched: $cardHeight < ${with(compose.density) { height.roundToPx() }}", cardHeight < with(compose.density) { height.roundToPx() })
        compose.onNodeWithText("Step 30").assertIsDisplayed()
        offScreen("Step 1")
        card = working(31)
        compose.waitForIdle()
        compose.onNodeWithText("Step 31").assertIsDisplayed()
        compose.onNodeWithTag("capsule-card").assertHeightIsEqualTo(with(compose.density) { cardHeight.toDp() })
        repeat(10) { compose.onNodeWithTag("capsule-steps").performTouchInput { swipeDown() } }
        compose.onNodeWithText("Step 1").assertIsDisplayed()
        card = working(32)
        compose.waitForIdle()
        compose.onNodeWithText("Step 1").assertIsDisplayed()
        offScreen("Step 32")
    }

    @Test fun stepsWithoutPreviewAreCappedAndFewStaysCompact() {
        var card by mutableStateOf<CardView>(working(2))
        compose.setContent {
            EzerTheme(dark = false, reduceMotion = true) { CapsuleCard(card, null, false, actions, { null }, height = 420.dp) }
        }
        val few = compose.onNodeWithTag("capsule-card").fetchSemanticsNode().size.height
        compose.onNodeWithText("Step 1").assertIsDisplayed()
        card = working(40)
        compose.waitForIdle()
        val many = compose.onNodeWithTag("capsule-card").fetchSemanticsNode().size.height
        val full = with(compose.density) { 420.dp.roundToPx() }
        assertTrue("few is compact: $few < $many", few < many)
        assertTrue("many is capped: $many < $full", many < full)
        compose.onNodeWithText("Step 40").assertIsDisplayed()
        offScreen("Step 1")
    }

    @Test fun chatAnswerRendersMarkdownInsideTheCard() {
        val answer = "## Result\n\n**Toothpaste** ordered\n\n| Item | Qty | Price | Subtotal | Note |\n|---|---|---|---|---|\n| Mint toothpaste family size | 2 | \$9.95 | \$19.90 | Delivered to your door tomorrow |\n\n[Order details](https://example.com/order)"
        val past = listOf(PastTurn(com.shlok.ezer.core.agent.Turn("Buy toothpaste", answer, "succeeded", runId = "r1")))
        show(CardView.Chat("c1", title = "Buy toothpaste"), thread = CapsuleThreads.build(past, CapsuleThreads.PAGE, emptyList()))
        compose.onNodeWithText("Result").assertExists()
        compose.onNodeWithText("Toothpaste ordered").assertExists()
        compose.onNodeWithText("Mint toothpaste family size").assertExists()
        compose.onAllNodesWithText("|", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("**", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Order details", substring = true).assertCountEquals(1)
        val card = compose.onNodeWithTag("capsule-card").fetchSemanticsNode().boundsInRoot
        val thread = compose.onNodeWithTag("capsule-thread").fetchSemanticsNode().boundsInRoot
        assertTrue("thread inside card: $thread in $card", thread.right <= card.right && thread.left >= card.left)
    }

    @Test fun headerReportsItsHandleAndDraggingItTapsNothing() {
        var handle: android.graphics.Rect? = null
        val card = detail(run("a", TaskState.Running(1, "n"), CapsuleKind.Running, "Searching"))
        compose.setContent {
            EzerTheme(dark = false, reduceMotion = true) {
                CapsuleCard(card, null, false, actions, { null }, height = 420.dp, onHandle = { handle = it })
            }
        }
        compose.runOnIdle { assertTrue("header bounds reported", handle?.isEmpty == false) }
        compose.onNodeWithTag("capsule-header").performTouchInput { swipeDown() }
        compose.onNodeWithContentDescription(CardCopy.COLLAPSE).performTouchInput { swipe(center, center + Offset(0f, 300f)) }
        compose.runOnIdle { assertEquals(emptyList<String>(), calls) }
    }

    @Test fun steerInputOffersGuidingOrQueueing() {
        show(detail(run("a", TaskState.Running(1, "Searching"), CapsuleKind.Running, "Searching")))
        compose.onNodeWithTag("capsule-follow-up-mode").assertIsDisplayed()
        compose.onNodeWithTag("capsule-follow-up-queue").performClick()
        compose.runOnIdle { assertEquals(listOf("mode:Queue"), calls) }
    }

    @Test fun queuedLineOpensTheChatWhenThereAreQueuedFollowUps() {
        compose.setContent {
            EzerTheme(dark = false, reduceMotion = true) {
                CapsuleCard(
                    detail(run("a", TaskState.Running(1, "Searching"), CapsuleKind.Running, "Searching")), null, false, actions, { null },
                    height = 420.dp, queuedCount = 2, onQueued = { calls += "openQueued" },
                )
            }
        }
        compose.onNodeWithTag("capsule-queued").assertIsDisplayed().performClick()
        compose.onNodeWithText("Queued · 2", substring = true).assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf("openQueued"), calls) }
    }

    @Test fun chatThreadShowsScrollToBottomWhenAwayFromTailAndReturnsOnClick() {
        val longAnswer = (1..30).joinToString("\n\n") { "Capsule answer paragraph $it" } + "\n\nCapsule end marker-CAPSULE_END"
        val past = listOf(
            PastTurn(com.shlok.ezer.core.agent.Turn("First sentence", "First reply", "succeeded", runId = "r1")),
            PastTurn(com.shlok.ezer.core.agent.Turn("Second sentence", longAnswer, "succeeded", runId = "r2")),
        )
        show(CardView.Chat("c1", title = "Second sentence"), thread = CapsuleThreads.build(past, CapsuleThreads.PAGE, emptyList()))

        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("capsule-scroll-to-bottom").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("capsule-scroll-to-bottom").assertIsDisplayed().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("capsule-scroll-to-bottom").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("CAPSULE_END", substring = true).assertIsDisplayed()

        repeat(3) { compose.onNodeWithTag("capsule-thread").performTouchInput { swipeDown() } }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("capsule-scroll-to-bottom").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("capsule-scroll-to-bottom").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("capsule-scroll-to-bottom").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("CAPSULE_END", substring = true).assertIsDisplayed()
    }
}
