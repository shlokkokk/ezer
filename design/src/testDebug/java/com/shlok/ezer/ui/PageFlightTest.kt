package com.shlok.ezer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.SubPage
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Opens and closes a page frame by frame. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class PageFlightTest {
    @get:Rule val compose = createComposeRule()

    private var page by mutableStateOf("Settings")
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
    private fun Page(name: String) = SubPage(name, onBack = { page = "Settings" }) {
        GroupCard {
            if (name == "Settings") names.forEachIndexed { i, n -> ListRow(icons[i], n, first = i == 0, onClick = { page = n }) { RowChevron() } }
            else repeat(6) { ListRow(icons[it], "Item ${it + 1}", first = it == 0, onClick = {}) { RowChevron() } }
        }
    }

    private fun film(name: String) {
        for (i in 0 until 6) {
            compose.onNodeWithTag("page").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name-$i.png"))
            compose.mainClock.advanceTimeBy(64)
        }
    }

    private fun tap(row: String) = compose.onNode(hasText(row) and hasClickAction()).performClick()

    @Test
    fun theRowNameBecomesTheTitleAndGoesBack() {
        show()
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        tap("Voice and calls")
        compose.mainClock.advanceTimeByFrame()
        film("flight-open")
        compose.mainClock.advanceTimeBy(1_000)
        page = "Settings"
        compose.mainClock.advanceTimeByFrame()
        film("flight-close")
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
