package com.shlok.ezer.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.semantics.SemanticsActions
import com.shlok.ezer.ui.MarkdownText
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsPathsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val known = mapOf(
        "Settings › Models" to "models", "Settings › Models › Token usage" to "usage", "Settings › App" to "app", "Settings › App › Network proxy" to "proxy",
    )
    private val opened = mutableListOf<String>()
    private val paths = SettingsPaths().apply { guide = SettingsPaths.Guide(known) { opened += it } }

    private fun found(text: String) = findSettingsPaths(text, known).map { text.substring(it.start, it.end) to it.id }

    @Test fun theLongestWayIsTaken() {
        assertEquals(listOf("Settings › Models › Token usage" to "usage"), found("Change the limit in Settings › Models › Token usage."))
        assertEquals(listOf("Settings › Models" to "models"), found("Go to Settings › Models › gpt-x and test it."))
        assertEquals(listOf("Settings › App › Network proxy" to "proxy", "Settings › Models" to "models"), found("Settings › App › Network proxy, or Settings › Models"))
    }

    @Test fun theSettingsOfThePhoneAreNotOurs() {
        assertEquals(emptyList<Pair<String, String>>(), found("Settings › Apps › Ezer › Notifications"))
        assertEquals(emptyList<Pair<String, String>>(), found("In Settings › About phone, tap “Build number” 7 times."))
        assertEquals(emptyList<Pair<String, String>>(), found("Settings › "))
        assertEquals(emptyList<Pair<String, String>>(), found("No way at all"))
    }

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        EzerTheme(dark = false) { CompositionLocalProvider(LocalSettingsPaths provides paths) { Column { content() } } }
    }

    @Test fun aWayInARowThatIsOffStillOpens() {
        show { RadioRow("Unlock", false, { opened += "row" }, first = true, enabled = false, subtitle = "First go to Settings › Models.") }
        compose.onNodeWithText("First go to", substring = true).performFirstLinkClick()
        compose.runOnIdle { assertEquals(listOf("models"), opened) }
    }

    @Test fun aDialogClosesBeforeThePageOpens() {
        show { EzerDialog({ opened += "closed" }, text = { FooterNote("See Settings › App.") }) }
        compose.onNodeWithText("See Settings › App.").performFirstLinkClick()
        compose.runOnIdle { assertEquals(listOf("closed", "app"), opened) }
    }

    @Test fun onlyTheWordsOfTheAppAreLinksInAnAnswer() {
        show {
            MarkdownText("The model says Settings › Models", EzerType.Body)
            MarkdownText("The app says **Settings › Models**", EzerType.Body, tapPaths = true)
        }
        assertEquals(0, links("The model says"))
        assertEquals(1, links("The app says"))
    }

    @Test fun withoutAWindowTheTextStaysPlain() {
        paths.guide = null
        show { FooterNote("See Settings › App.") }
        assertEquals(0, links("See Settings"))
        compose.onAllNodesWithText("See Settings › App.").assertCountEquals(1)
    }

    private fun links(text: String): Int {
        val out = mutableListOf<TextLayoutResult>()
        val node = compose.onNodeWithText(text, substring = true).fetchSemanticsNode()
        compose.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action!!(out) }
        return out.single().layoutInput.text.run { getLinkAnnotations(0, length).size }
    }
}
