package com.shlok.ezer.chat.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class HoldMenuTest {
    @get:Rule val compose = createComposeRule()
    private val taps = mutableListOf<String>()

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun Page() = GalleryFrame(GalleryLook()) {
        MenuSlideHost(Modifier.testTag("page").fillMaxSize().background(EzerTheme.colors.bg)) {
            var open by remember { mutableStateOf(false) }
            val lift = remember { Animatable(0f) }
            LaunchedEffect(open) { if (open) lift.animateTo(1f, EzerMotion.expressive(false)) }
            LazyColumn(Modifier.fillMaxSize()) {
                items(30) { i ->
                    Text("Row $i", Modifier.fillMaxWidth().height(56.dp).testTag("row-$i").combinedClickable(onLongClick = { open = true }) { taps += "row $i" })
                }
            }
            if (open) LongPressMenu(
                Rect(0f, 112f, 720f, 224f), { lift.value }, "Row actions", "menu",
                listOf("Pin" to EzerIcons.Pin, "Rename" to EzerIcons.Edit, "Delete" to EzerIcons.Trash)
                    .map { (t, i) -> MenuEntry(t, i, "entry-$t") { taps += t; open = false } },
                onDismiss = { open = false },
            ) { Text("Row 1", Modifier.fillMaxWidth().height(56.dp).background(EzerTheme.colors.surface)) }
        }
    }

    private fun centerOf(tag: String): Offset {
        val b = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        return with(compose.density) { Offset((b.left + b.right).toPx() / 2, (b.top + b.bottom).toPx() / 2) }
    }

    private fun hold() {
        compose.setContent { Page() }
        compose.onNodeWithTag("page").performTouchInput { down(Offset(100f, 168f)); advanceEventTime(700); move() }
        compose.waitForIdle()
        compose.onNodeWithTag("menu").assertIsDisplayed()
    }

    @Test
    fun theSameFingerGoesOnToAnEntry() {
        hold()
        val to = centerOf("entry-Rename")
        compose.onNodeWithTag("page").performTouchInput { moveTo(Offset(100f, 240f)); moveTo(to) }
        compose.onNodeWithTag("page").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "hold-menu-choosing.png"))
        compose.onNodeWithTag("page").performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(listOf("Rename"), taps)
        compose.onNodeWithTag("menu").assertDoesNotExist()
    }

    @Test
    fun lettingGoWithoutMovingKeepsTheMenuForATap() {
        hold()
        compose.onNodeWithTag("page").performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), taps)
        compose.onNodeWithTag("entry-Delete").performClick()
        assertEquals(listOf("Delete"), taps)
    }

    @Test
    fun goingBackOffTheEntriesChoosesNothing() {
        hold()
        val to = centerOf("entry-Pin")
        compose.onNodeWithTag("page").performTouchInput { moveTo(to); moveTo(Offset(600f, 1500f)); up() }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), taps)
        compose.onNodeWithTag("menu").assertIsDisplayed()
        compose.onNodeWithTag("row-0").getUnclippedBoundsInRoot().let { assertEquals("the list did not scroll", 0f, it.top.value) }
    }

    @Test
    fun entriesComeOneAfterAnotherAndAllArrive() {
        for (at in 0 until 6) {
            assertEquals(0f, menuEntryProgress(0f, at, 6))
            assertEquals(1f, menuEntryProgress(1f, at, 6))
            assertEquals(1f, menuEntryProgress(1.08f, at, 6))
        }
        assert(menuEntryProgress(0.4f, 0, 6) > menuEntryProgress(0.4f, 3, 6))
    }
}
