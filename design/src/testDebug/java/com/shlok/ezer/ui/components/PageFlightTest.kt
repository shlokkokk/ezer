package com.shlok.ezer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Opens and closes a page. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class PageFlightTest {
    @get:Rule val compose = createComposeRule()

    private var page by mutableStateOf("Settings")
    private var slow = false
    private var otherTitle: String? = null
    private var flight: PageFlight? = null
    private val names = listOf("Assistant", "Models", "Voice and calls", "Phone control", "Connections", "Safety and privacy", "App")
    private val icons = listOf(EzerIcons.Person, EzerIcons.Cube, EzerIcons.Wave, EzerIcons.Phone, EzerIcons.Link, EzerIcons.Shield, EzerIcons.Gear)

    private fun show(look: GalleryLook = GalleryLook()) = compose.setContent {
        GalleryFrame(look) {
            Box(Modifier.testTag("page").fillMaxSize().background(EzerTheme.colors.bg)) {
                NavSlide(page, depth = { if (it == "Settings") 0 else 1 }) { Page(it) }
            }
        }
    }

    @Composable
    private fun Page(name: String) = SubPage(if (name == "Settings") name else otherTitle ?: name, onBack = { page = "Settings" }) {
        flight = LocalPageFlight.current
        if (slow && name != "Settings") remember { Thread.sleep(700); true }
        GroupCard {
            if (name == "Settings") names.forEachIndexed { i, n -> ListRow(icons[i], n, first = i == 0, onClick = { page = n }) { RowChevron() } }
            else repeat(6) { ListRow(icons[it], "Item ${it + 1}", first = it == 0, onClick = {}) { RowChevron() } }
        }
    }

    private fun tap(row: String) = compose.onNode(hasText(row) and hasClickAction()).performClick()

    /** The row and the page say the same words: they fly up, land, fly back and land again. */
    private fun openAndClose() {
        show()
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        fun flies() = flight!!.flying("Voice and calls")
        tap("Voice and calls")
        repeat(8) { if (!flies()) compose.mainClock.advanceTimeByFrame() }
        assertTrue("the name flies to the title", flies())
        compose.mainClock.advanceTimeBy(1_500)
        assertFalse("the title has landed", flies())
        compose.runOnUiThread { page = "Settings" }
        Snapshot.sendApplyNotifications()
        repeat(8) { if (!flies()) compose.mainClock.advanceTimeByFrame() }
        assertTrue("the title flies back to its row", flies())
        compose.mainClock.advanceTimeBy(1_500)
        assertFalse("the row has its name again", flies())
    }

    @Test
    fun theRowNameBecomesTheTitleAndGoesBack() = openAndClose()

    /** A heavy page takes longer than a moment to build. */
    @Test
    fun aSlowPageKeepsItsFlight() {
        slow = true
        openAndClose()
    }

    /** A sheet is a window of its own. A tap on a row in it closed the app. */
    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    @Test
    fun aRowInASheetCanBeTapped() {
        var tapped = 0
        compose.setContent {
            GalleryFrame(GalleryLook()) {
                NavSlide("Settings", depth = { 0 }) {
                    EzerSheet(onDismissRequest = {}) { ListRow(EzerIcons.Gear, "In a sheet", first = true, onClick = { tapped++ }) }
                }
            }
        }
        tap("In a sheet")
        compose.waitForIdle()
        assertEquals(1, tapped)
    }

    @Test
    fun aPageWithAnotherTitleOnlySlidesIn() {
        show()
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        otherTitle = "Something else"
        tap("Models")
        repeat(8) { compose.mainClock.advanceTimeByFrame() }
        assertFalse(flight!!.flying("Models") || flight!!.flying("Something else"))
        compose.onNodeWithText("Something else").assertExists()
    }

    @Test
    fun turningAroundHalfWayEndsOnTheRightPage() {
        show()
        compose.mainClock.autoAdvance = false
        repeat(3) {
            tap("Models")
            compose.mainClock.advanceTimeBy(90)
            page = "Settings"
            compose.mainClock.advanceTimeBy(70)
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals("Settings", page)
        names.forEach { compose.onNodeWithText(it).assertIsDisplayed() }
    }

    @Test
    fun withoutAnimationsThePageIsThereAtOnce() {
        show(GalleryLook(reduceMotion = true))
        compose.mainClock.autoAdvance = false
        tap("Models")
        repeat(4) { compose.mainClock.advanceTimeByFrame() }
        compose.onNodeWithText("Item 1").assertIsDisplayed()
        compose.onNodeWithText("Connections").assertDoesNotExist()
    }

    @Test
    fun lowerRowsArriveLaterAndAllArrive() {
        assertTrue(cascade(0.5f, 1f) > cascade(0.5f, 0f))
        for (down in listOf(-1f, 0f, 0.5f, 1f, 3f)) assertEquals(0f, cascade(1f, down), 0f)
        assertEquals(1f, cascade(0f, 1f), 0f)
    }
}
