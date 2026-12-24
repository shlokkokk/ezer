package com.shlok.ezer.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.contracts.AccessibilityState
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.settings.SystemStatus
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The search in the settings: what it finds, how it shows it, and what was opened before. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class SettingsSearchLookTest {
    @get:Rule val compose = createComposeRule()

    private var query by mutableStateOf("")
    private val opened = mutableListOf<String>()

    private fun show(look: GalleryLook = GalleryLook(), recent: List<String> = emptyList()) = compose.setContent {
        GalleryFrame(look) {
            Box(Modifier.testTag("page").size(360.dp, 800.dp).background(EzerTheme.colors.bg)) {
                SettingsContent(
                    status = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true),
                    androidRelease = "14", mainModel = "DeepSeek V3", onBack = {}, onProblem = {}, onOpenModels = {},
                    searchQuery = query, onSearchQuery = { query = it }, searchAvailable = SettingsRequirement.entries.toSet(),
                    searchRecent = recent, onOpenSearchResult = { opened += it.id },
                )
            }
        }
    }

    private fun type(text: String) {
        compose.onNodeWithTag("settings-search-input").performTextInput(text)
        compose.waitForIdle()
    }

    private fun looks(name: String) =
        compose.onNodeWithTag("page").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))

    @Test fun results() { show(recent = listOf("voice_services")); type("voice"); looks("search-light") }
    @Test fun resultsDark() { show(GalleryLook(dark = true), listOf("voice_services")); type("voice"); looks("search-dark") }
    @Test fun resultsLargeText() { show(GalleryLook(largeText = true)); type("screen lock"); looks("search-large-text") }
    @Test fun resultsRightToLeft() { show(GalleryLook(rightToLeft = true)); type("model"); looks("search-right-to-left") }

    @Test fun openedLatelyShowsOnceTheBoxHasTheCursor() {
        show(recent = listOf("discord", "gone_since", "model_light", "sandbox_network"))
        compose.onAllNodesWithTag("settings-search-again").assertCountEquals(0)
        compose.onNodeWithTag("settings-search-input").performClick()
        compose.onNodeWithTag("settings-search-again").assertIsDisplayed()
        looks("search-again")
        compose.onNodeWithTag("settings-search-model_light").performClick()
        assertEquals(listOf("model_light"), opened)
    }

    @Test fun withoutAnythingOpenedBeforeThereIsNoEmptyGroup() {
        show()
        compose.onNodeWithTag("settings-search-input").performClick()
        compose.onNodeWithText("Opened lately").assertDoesNotExist()
    }
}
