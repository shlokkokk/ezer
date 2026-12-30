package com.shlok.ezer.chat.ui

import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.settings.RecommendedTask
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.ui.MarkdownText
import com.shlok.ezer.ui.components.PageBackground
import com.shlok.ezer.ui.components.pageSides
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.assertForEveryone
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws the parts of the chat page together and compares how they look on different windows. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class ChatLookTest {
    @get:Rule val compose = createComposeRule()

    private val taps = mutableListOf<String>()
    private val ideas = listOf(
        Idea(RecommendedTask("a", "Find a quiet café nearby and send it to Mia", ""), EzerIcons.Cup),
        Idea(RecommendedTask("b", "Turn on dark mode after sunset", ""), EzerIcons.Moon),
        Idea(RecommendedTask("c", "Summarize today's unread emails", ""), EzerIcons.Message),
    )

    private fun looks(name: String, look: GalleryLook = GalleryLook(), before: () -> Unit = {}, page: @Composable () -> Unit) {
        compose.setContent { GalleryFrame(look) { Box(Modifier.testTag("page").fillMaxSize().background(EzerTheme.colors.bg)) { page() } } }
        before()
        compose.onNodeWithTag("page").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))
    }

    @Composable
    private fun Chat(title: String? = null, text: String = "", mode: ComposerMode = ComposerMode.Idle, body: @Composable BoxScope.() -> Unit) = PageBackground {
        Column(Modifier.fillMaxSize()) {
            ChatTopBar(
                menuOpen = false, liftProgress = { 0f }, showMenuButton = true, othersRunning = false, title = title, currentProject = null, canExport = true,
                onHeightChanged = {}, onOpenDrawer = { taps += "menu" }, onNewChat = { taps += "new" }, onShowUsage = { taps += "usage" },
                onVoiceCall = { taps += "call" }, onRecords = {}, onTasks = {}, onCallSettings = {}, onExport = {},
            )
            Box(Modifier.weight(1f)) { body() }
            Composer(Modifier, text = text, onText = {}, mode = mode, hasHistory = title != null, onSend = { taps += "send" }, onStop = { taps += "stop" }, onPlus = { taps += "plus" })
        }
    }

    @Composable
    private fun Empty() = Chat {
        BoxWithConstraints { EmptyPage(greeting = "Good evening", ideas = ideas, showIdeas = true, sides = pageSides(maxWidth), onPick = {}) }
    }

    @Composable
    private fun Talk() = Chat("Dinner with Mia on Friday", text = "Make it 19:30") {
        BoxWithConstraints(Modifier.align(Alignment.TopStart)) { Column(Modifier.padding(horizontal = pageSides(maxWidth))) {
            UserBubble("Book a table for two near the office on Friday, somewhere quiet", null)
            MarkdownText(
                "Booked. **Osteria Lumi**, Friday 19:00, table for two by the window.\n\n- 6 minutes on foot from the office\n- Free to cancel until Friday noon\n\nShould I send Mia the address?",
                AnswerText.copy(color = EzerTheme.colors.ink), Modifier.answerSurface(), streaming = false,
            )
        } }
    }

    @Composable
    private fun Drawer() = ChatDrawer(
        Prerequisites.Check(emptyList()),
        DrawerSections(
            running = listOf(row("r", "Compare flight prices", running = true, subtitle = "Reading results on the second site")),
            pinned = listOf(row("p", "Packing list for the summer", time = "Nov 2", daysAgo = 50)),
            recent = listOf(
                row("1", "Dinner with Mia on Friday", current = true, time = "19:02", daysAgo = 0), row("4", "Turn the photos into an album", time = "8:15", daysAgo = 0),
                row("5", "Train to Vienna", time = "Yesterday", daysAgo = 1),
                row("2", "Weekly shopping list", time = "Tue", daysAgo = 3), row("3", "A very long title that does not fit on one line of the drawer", time = "Dec 14", daysAgo = 12),
            ),
        ),
        onStop = { taps += "stop $it" }, onSwipe = { item, act -> taps += "$act ${item.id}"; true },
        canSearch = true, onNew = { taps += "new" }, onSettings = { taps += "settings" }, onOpen = {},
    )

    private fun row(id: String, title: String, running: Boolean = false, current: Boolean = false, time: String = "", subtitle: String = "", daysAgo: Int = 0) =
        DrawerConversation(id, title, subtitle, running, current, enabled = true, time = time, updatedAt = System.currentTimeMillis() - daysAgo * 86_400_000L)

    @Test fun emptyLight() = looks("chat-empty-light") { Empty() }

    @Test fun emptyLargeText() = looks("chat-empty-large-text", GalleryLook(largeText = true)) { Empty() }

    @Test @Config(qualifiers = "w800dp-h360dp-land")
    fun emptyOnItsSide() = looks("chat-empty-landscape") { Empty() }

    /** Titles of chats and tasks end in dots, everything else can be read in full. */
    private fun forEveryone(look: GalleryLook, page: @Composable () -> Unit) {
        compose.setContent { GalleryFrame(look) { Box(Modifier.fillMaxSize().background(EzerTheme.colors.bg)) { page() } } }
        compose.waitForIdle()
        compose.assertForEveryone(
            "Dinner with Mia on Friday", "Compare flight prices", "Reading results on the second site", "Packing list for the summer", "Turn the photos into an album",
        )
    }

    @Test fun emptyForEveryone() = forEveryone(GalleryLook(largeText = true)) { Empty() }

    @Test fun talkForEveryone() = forEveryone(GalleryLook(largeText = true)) { Talk() }

    @Test fun drawerForEveryone() = forEveryone(GalleryLook(largeText = true)) { Drawer() }

    @Test fun drawerForEveryoneRightToLeft() = forEveryone(GalleryLook(rightToLeft = true)) { Drawer() }

    @Test fun editingForEveryone() = forEveryone(GalleryLook(largeText = true)) { Editing() }

    @Test fun talkLight() = looks("chat-talk-light") { Talk() }

    @Test fun talkDark() = looks("chat-talk-dark", GalleryLook(dark = true)) { Talk() }

    @Test fun talkRightToLeft() = looks("chat-talk-rtl", GalleryLook(rightToLeft = true)) { Talk() }

    @Test @Config(qualifiers = "w1000dp-h700dp-land")
    fun talkOnATablet() = looks("chat-talk-tablet") { Talk() }

    @Test fun drawerLight() = looks("chat-drawer-light") { Drawer() }

    @Test fun drawerDark() = looks("chat-drawer-dark", GalleryLook(dark = true)) { Drawer() }

    @Test
    fun drawerWithEveryDayOpen() = looks(
        "chat-drawer-days-open", before = { compose.onNodeWithText("Yesterday").performClick() },
    ) { Drawer() }

    @Test fun drawerLargeText() = looks("chat-drawer-large-text", GalleryLook(largeText = true)) { Drawer() }

    @Test
    fun everyButtonIsLargeEnoughAndWorks() {
        compose.setContent { GalleryFrame(GalleryLook()) { Talk() } }
        for (tag in listOf("chat-menu", "chat-usage-title", "chat-call", "chat-new", "chat-more")) {
            compose.onNodeWithTag(tag).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).performClick()
        }
        assertEquals(listOf("menu", "usage", "call", "new"), taps)
    }

    @Test @Config(qualifiers = "w800dp-h360dp-land")
    fun drawerOnItsSide() = looks("chat-drawer-landscape") { Drawer() }

    @Test fun drawerRightToLeft() = looks("chat-drawer-rtl", GalleryLook(rightToLeft = true)) { Drawer() }

    private fun prefs() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getSharedPreferences("drawer_nav", android.content.Context.MODE_PRIVATE)

    private fun board(facts: BoardFacts = Busy, page: @Composable () -> Unit = { Drawer() }): @Composable () -> Unit = {
        androidx.compose.runtime.CompositionLocalProvider(LocalBoardFacts provides { facts }) { page() }
    }

    private fun showApps() = compose.onNodeWithTag("drawer-side-apps").performClick().let { compose.waitForIdle() }

    @Test fun oneLineTellsWhatIsComing() {
        looks("chat-drawer-now", before = { compose.waitForIdle() }, page = board())
        compose.onNodeWithTag("drawer-now").assertHeightIsAtLeast(48.dp)
        for (key in listOf("calls", "plans", "miniapps", "files")) compose.onNodeWithTag("drawer-$key").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        compose.onNodeWithTag("drawer-teach").assertDoesNotExist()
    }

    @Test fun nothingIsSaidWhileNothingGoesOn() {
        compose.setContent { GalleryFrame(GalleryLook()) { board(BoardFacts())() } }
        compose.onNodeWithTag("drawer-now").assertDoesNotExist()
    }

    @Test fun appsLight() {
        looks("chat-drawer-apps", before = ::showApps, page = board())
        for (key in listOf("calls", "plans", "miniapps", "files", "browser", "saved-tasks", "teach", "connect-ai", "channels", "new-project")) {
            compose.onNodeWithTag("drawer-$key").performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithTag("drawer-side-chats").performClick()
        compose.onNodeWithText("Dinner with Mia on Friday").assertIsDisplayed()
    }

    @Test fun appsDark() = looks("chat-drawer-apps-dark", GalleryLook(dark = true), ::showApps, board())

    @Test fun appsLargeText() = looks("chat-drawer-apps-large-text", GalleryLook(largeText = true), ::showApps, board())

    /** A long line, as other languages have them, makes every tile taller and is never cut. */
    @Test fun longLinesInTheTilesCanBeRead() {
        val long = BoardFacts(mapOf("plans" to "Next: Wednesday at 11:30 in the evening", "channels" to "Telegram, Discord, Slack and two more that are not connected yet"))
        compose.setContent { GalleryFrame(GalleryLook()) { board(long)() } }
        showApps()
        compose.assertForEveryone()
        val heights = listOf("calls", "plans", "miniapps", "files").map { compose.onNodeWithTag("drawer-$it").fetchSemanticsNode().size.height }
        assertEquals(1, heights.toSet().size)
    }

    @Test fun appsRightToLeft() = looks("chat-drawer-apps-rtl", GalleryLook(rightToLeft = true), ::showApps, board())

    @Test @Config(qualifiers = "w800dp-h360dp-land")
    fun appsOnItsSide() = looks("chat-drawer-apps-landscape", before = ::showApps, page = board())

    @Test
    fun aTileCarriedToTheTopStandsAboveTheChats() {
        compose.setContent { GalleryFrame(GalleryLook()) { Drawer() } }
        compose.onNodeWithTag("drawer-teach").assertDoesNotExist()
        showApps()
        val teach = compose.onNodeWithTag("drawer-teach").getBoundsInRoot()
        val calls = compose.onNodeWithTag("drawer-calls").getBoundsInRoot()
        compose.onNodeWithTag("drawer-teach").performTouchInput {
            down(center)
            advanceEventTime(700)
            repeat(10) { moveBy(Offset((calls.left + calls.right - teach.left - teach.right).toPx() / 20, (calls.top + calls.bottom - teach.top - teach.bottom).toPx() / 20)) }
            up()
        }
        compose.waitForIdle()
        assertEquals("teach", prefs().getString("order", "")!!.substringBefore(','))
        compose.onNodeWithTag("board-hint").assertDoesNotExist()
        compose.onNodeWithTag("drawer-side-chats").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("drawer-teach").assertIsDisplayed()
        compose.onNodeWithTag("drawer-files").assertDoesNotExist()
    }

    @Test
    fun holdingAFavouriteLeadsToWhereTheyAreArranged() {
        compose.setContent { GalleryFrame(GalleryLook()) { Drawer() } }
        compose.onNodeWithTag("drawer-files").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithTag("drawer-board").assertIsDisplayed()
        assertEquals("holding alone moves nothing", null, prefs().getString("order", null))
    }

    @Test
    fun aPageOpenedFromTheAppsLeadsBackToThem() {
        val shown = androidx.compose.runtime.mutableStateOf(true)
        compose.setContent { GalleryFrame(GalleryLook()) { if (shown.value) Drawer() } }
        showApps()
        compose.onNodeWithTag("drawer-browser").performClick()
        shown.value = false
        compose.waitForIdle()
        shown.value = true
        compose.waitForIdle()
        compose.onNodeWithTag("drawer-board").assertIsDisplayed()
        shown.value = false
        compose.waitForIdle()
        shown.value = true
        compose.waitForIdle()
        compose.onNodeWithTag("drawer-board").assertDoesNotExist()
    }

    @Composable
    private fun Editing(dismissed: () -> Unit = {}) = PageBackground {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).padding(horizontal = 20.dp)) {
                androidx.compose.runtime.CompositionLocalProvider(LocalResendEditedTurn provides { taps += "again $it" }) {
                    UserBubble("Book a table for four on Saturday", null, key = "m", edited = true, editHistory = listOf("Book a table for two", "Book a table for two on Friday"), turnIndex = 0)
                }
            }
            Composer(
                Modifier, text = "Book a table for four on Sunday", onText = {}, mode = ComposerMode.Idle, hasHistory = true, onSend = { taps += "save" }, onStop = {}, onPlus = {},
                editing = EditingMessage(0, "Book a table for four on Saturday", hasLaterTurns = false, hasReply = true, hasNonTextPayload = false, stashedDraft = ChatUi().draft()),
                onCancelEdit = dismissed,
            )
        }
    }

    @Test fun editingLight() = looks("chat-editing-light", before = { compose.onNodeWithTag("user-edited-history-0").performClick() }) { Editing() }

    @Test fun editingDark() = looks("chat-editing-dark", GalleryLook(dark = true)) { Editing() }

    @Test
    fun aChangedMessageShowsWhatItSaidAndTheSendButtonSaves() {
        compose.setContent { GalleryFrame(GalleryLook()) { Editing { taps += "cancel" } } }
        compose.onNodeWithText("Book a table for two").assertDoesNotExist()
        compose.onNodeWithTag("user-edited-history-0").performClick()
        compose.onNodeWithText("Book a table for two").assertIsDisplayed()
        compose.onNodeWithTag("user-edited-resend-0").performClick()
        compose.onNodeWithTag("composer-save-edit").assertTouchHeightIsEqualTo(48.dp).performClick()
        compose.onNodeWithTag("composer-edit-cancel").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(listOf("again 0", "save", "cancel"), taps)
    }

    @Test
    fun aRunningTaskCanBeStoppedFromTheMenu() {
        compose.setContent { GalleryFrame(GalleryLook()) { Drawer() } }
        compose.onNodeWithTag("drawer-live-stop").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(emptyList<String>(), taps)
        compose.onNodeWithTag("confirm-yes").performClick()
        assertEquals(listOf("stop r"), taps)
    }

    @Test
    fun aShortPullArchivesALongOneDeletesAndTheOtherWayIsLeftAlone() {
        compose.setContent { GalleryFrame(GalleryLook()) { Drawer() } }
        compose.onNodeWithText("Weekly shopping list", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Last 7 days").performClick()
        compose.onNode(hasScrollToNodeAction()).performScrollToIndex(12)
        fun pull(from: Float, to: Float) {
            compose.onNodeWithText("Weekly shopping list", useUnmergedTree = true).performTouchInput { swipe(Offset(from, centerY), Offset(to, centerY), 600) }
            compose.waitForIdle()
        }
        pull(10f, 60f)
        pull(250f, 10f)
        assertEquals(emptyList<String>(), taps)
        pull(10f, 260f)
        assertEquals(listOf("Archive 2"), taps)
    }

    private companion object {
        val Busy = BoardFacts(
            mapOf("plans" to "Next: Tomorrow 3:00", "calls" to "Answering for you", "channels" to "Telegram, Slack"), BoardNow("plans", "Tomorrow 3:00: Wish Nora a happy birthday"),
        )
    }
}
