package com.shlok.ezer.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class QuotePartTest {
    @get:Rule val compose = createComposeRule()

    private val plan = "Rain is likely in the evening. Take an umbrella with you, and leave before six.\n\nThe last train goes at 23:10."
    private val quoted = mutableListOf<String>()

    private fun sentence(text: String, at: Int) = QuotePart.sentenceAt(text, at).let { text.substring(it.min, it.max) }

    @Test fun aTapTakesTheWholeSentence() {
        assertEquals("Rain is likely in the evening.", sentence(plan, 0))
        assertEquals("Rain is likely in the evening.", sentence(plan, 12))
        assertEquals("Take an umbrella with you, and leave before six.", sentence(plan, plan.indexOf("Take")))
        assertEquals("Take an umbrella with you, and leave before six.", sentence(plan, plan.indexOf('\n')))
        assertEquals("The last train goes at 23:10.", sentence(plan, plan.length))
        assertEquals("The last train goes at 23:10.", sentence(plan, 9_999))
    }

    @Test fun aLineOfAListIsOnePieceAndAnEmptyLineIsNone() {
        val list = "Buy:\n  two lamps  \n\n"
        assertEquals("two lamps", sentence(list, list.indexOf("lamps")))
        assertEquals("two lamps", sentence(list, list.indexOf("  two")))
        assertEquals("", sentence(list, list.length))
        assertEquals("", sentence("", 0))
        assertEquals("आज बारिश होगी।", sentence("आज बारिश होगी। छाता ले जाओ।", 3))
    }

    @Test fun exactWordsStayWhenTheTextLosesTheFocus() {
        val words = TextRange(plan.indexOf("umbrella"), plan.indexOf(" with"))
        assertEquals(words, QuotePart.next(plan, words, TextRange(words.max)))
        assertEquals(words, QuotePart.next(plan, TextRange(0, 5), words))
        assertEquals(TextRange(0, 30), QuotePart.next(plan, words, TextRange(4)))
    }

    @Test fun blanksAreNoQuoteAndOneWordHasNoParts() {
        assertEquals(null, QuotePart.chosen(plan, TextRange(plan.indexOf('\n'), plan.indexOf('\n') + 2)))
        assertEquals("umbrella", QuotePart.chosen(plan, TextRange(plan.indexOf("umbrella") + 9, plan.indexOf("umbrella"))))
        assertFalse(QuotePart.offered(" Yes. "))
        assertTrue(QuotePart.offered(plan))
    }

    @Test fun tappingAndQuoting() {
        show(GalleryLook(reduceMotion = true))
        compose.onNodeWithTag("quote-part-done").assertIsNotEnabled().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("quote-part-text").performTouchInput { click(Offset(width / 4f, 30f)) }
        compose.onNodeWithTag("quote-part-done").assertIsEnabled().performClick()
        assertEquals(listOf("Rain is likely in the evening."), quoted)
        compose.onNodeWithTag("quote-part-text").performTextInputSelection(TextRange(plan.indexOf("umbrella"), plan.indexOf(" with")))
        compose.onNodeWithTag("quote-part-done").performClick()
        assertEquals("umbrella", quoted.last())
    }

    @Test fun aLongMessageLeavesTheButtonOnTheScreen() {
        show(GalleryLook(reduceMotion = true, largeText = true), text = List(80) { "Sentence number $it says something." }.joinToString(" "))
        compose.onNodeWithTag("quote-part-done").assertIsDisplayed()
    }

    @Test fun light() = looks("quote-part-light", GalleryLook())

    @Test fun dark() = looks("quote-part-dark", GalleryLook(dark = true))

    @Test fun largeText() = looks("quote-part-large-text", GalleryLook(largeText = true))

    @Test fun rightToLeft() = looks("quote-part-rtl", GalleryLook(rightToLeft = true))

    @Test fun menu() {
        compose.setContent {
            GalleryFrame(GalleryLook()) {
                Box(Modifier.size(360.dp, 640.dp).background(EzerTheme.colors.bg)) {
                    val target = MessageTarget("k", QuoteMessage.From.Ezer, "Rain is likely in the evening.", Rect(24f, 200f, 600f, 280f)) {
                        androidx.compose.material3.Text("Rain is likely in the evening.", color = EzerTheme.colors.ink)
                    }
                    MessageMenu(target, { 1f }, {}, {}, {}, {}, onQuotePart = { quoted += "part" })
                }
            }
        }
        compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "quote-part-menu.png"))
        compose.onNodeWithTag("message-menu-quote-part").performClick()
        assertEquals(listOf("part"), quoted)
    }

    @Test fun theNoteIsAskedForAndTheFieldIsReady() {
        var asked by mutableIntStateOf(0)
        compose.setContent {
            GalleryFrame(GalleryLook(reduceMotion = true)) {
                Box(Modifier.testTag("page").width(360.dp).background(EzerTheme.colors.bg).padding(12.dp)) {
                    val quote = QuoteMessage.Quote(QuoteMessage.From.Ezer, "The last train goes at 23:10.")
                    Composer(Modifier, "", {}, ComposerMode.Idle, hasHistory = true, {}, {}, quote = quote, editRequest = asked, reduceMotion = true)
                }
            }
        }
        compose.onNodeWithText("Add a note…", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("page").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "quote-part-note.png"))
        compose.onNodeWithTag("composer-field").assertIsNotFocused()
        asked++
        compose.onNodeWithTag("composer-field").assertIsFocused()
    }

    /** A phone on its side. */
    @Test fun everyEntryOfALongMenuCanBeReachedOnALowScreen() {
        val picked = mutableListOf<Int>()
        compose.setContent {
            GalleryFrame(GalleryLook(reduceMotion = true)) {
                Box(Modifier.size(640.dp, 300.dp).background(EzerTheme.colors.bg)) {
                    LongPressMenu(Rect(24f, 100f, 300f, 140f), { 1f }, "menu", "menu", List(9) { i -> MenuEntry("Entry $i", EzerIcons.Quote, "entry-$i") { picked += i } }, {}) {
                        androidx.compose.material3.Text("Row")
                    }
                }
            }
        }
        for (i in listOf(0, 8)) compose.onNodeWithTag("entry-$i").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(listOf(0, 8), picked)
    }

    private fun show(look: GalleryLook, selected: TextRange = TextRange.Zero, text: String = plan) = compose.setContent {
        GalleryFrame(look) {
            Column(Modifier.testTag("page").width(360.dp).heightIn(max = 700.dp).background(EzerTheme.colors.surface).padding(top = 16.dp)) {
                QuotePartContent(text, { quoted += it }, selected)
            }
        }
    }

    private fun looks(name: String, look: GalleryLook) {
        show(look)
        compose.onNodeWithTag("quote-part-text").performTouchInput { click(Offset(width / 2f, 60f)) }
        compose.waitForIdle()
        compose.onNodeWithTag("page").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))
    }
}
