package com.shlok.ezer.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.feature.memory.R as MemoryR
import com.shlok.ezer.teach.TeachNotice
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.shlok.ezer.teach.ui.Summarizing
import com.shlok.ezer.teach.ui.TeachDonePage
import com.shlok.ezer.teach.ui.TeachIntroPage
import com.shlok.ezer.teach.ui.TeachSummaryPage
import com.shlok.ezer.teach.ui.TeachSummaryView

@RunWith(AndroidJUnit4::class)
class TeachScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun str(id: Int, vararg args: Any): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    private fun view(
        folded: List<String> = listOf("Switched to \"Home screen\"", "Tapped \"Pinterest\""),
        basic: Boolean = false,
    ) = TeachSummaryView(
        display = "Search home decor on Pinterest and save",
        description = "Use when you say \"find home decor ideas and save the first one\"",
        body = """
            ## Entry point
            Launch Pinterest directly.
            ## Steps
            1. Launch Pinterest
            ## Common pitfalls
            Save is at the bottom right of the pin.
            ## What counts as done (verify evidence)
            "Saved" appears at the bottom.
            ## When to stop and hand over to the user
            Stop at the sign-in page.
        """.trimIndent(),
        folded = folded,
        basic = basic,
    )

    @Test fun summaryShowsTheSkillSectionsAndFoldedNote() {
        compose.setContent { EzerTheme { TeachSummaryPage(view(), {}, {}, {}) } }
        compose.onNodeWithText("Entry point").assertIsDisplayed()
        compose.onNodeWithText("What counts as done", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(str(MemoryR.string.teach_folded_n, 2)).assertIsDisplayed()
        compose.onNodeWithTag("teach-accept").assertHasClickAction()
    }

    @Test fun summaryWithoutFoldedStepsHidesTheNote() {
        compose.setContent { EzerTheme { TeachSummaryPage(view(folded = emptyList()), {}, {}, {}) } }
        compose.onNodeWithTag("teach-folded").assertDoesNotExist()
    }

    @Test fun summaryWithoutModelExplainsTheLocalSummary() {
        compose.setContent { EzerTheme { TeachSummaryPage(view(basic = true), {}, {}, {}) } }
        compose.onNodeWithText(str(MemoryR.string.teach_basic_note)).assertIsDisplayed()
    }

    @Test fun acceptButtonCallsBack() {
        var accepted = 0
        compose.setContent { EzerTheme { TeachSummaryPage(view(), { accepted++ }, {}, {}) } }
        compose.onNodeWithTag("teach-accept").performClick()
        assertEquals(1, accepted)
    }

    @Test fun introStartCallsBack() {
        val started = mutableListOf<String>()
        compose.setContent { EzerTheme { TeachIntroPage("", { started += it }) } }
        compose.onNodeWithTag("teach-start").performClick()
        assertEquals(0, started.size)
        compose.onNodeWithText("Enter a goal first.").assertExists()
        compose.onNodeWithTag("teach-goal").performTextInput("Daily morning check-in")
        compose.onNodeWithTag("teach-start").performClick()
        assertEquals(listOf("Daily morning check-in"), started)
    }

    @Test fun donePageOffersChatAndTeachAgain() {
        compose.setContent {
            EzerTheme { TeachDonePage("Search home decor on Pinterest and save", "Find ideas on Pinterest and save the first one", {}, {}) }
        }
        compose.onNodeWithTag("teach-done").assertIsDisplayed()
        compose.onNodeWithTag("teach-back-chat").assertHasClickAction()
        compose.onNodeWithTag("teach-again").assertHasClickAction()
    }

    
    @Test fun failedSummaryExplainsItselfAndOffersRetryAndDiscard() {
        var retried = 0
        var discarded = 0
        compose.setContent {
            EzerTheme {
                Summarizing(failed = true, notice = TeachNotice.NoSteps, onRetry = { retried++ }, onDiscard = { discarded++ })
            }
        }
        compose.onNodeWithText(str(MemoryR.string.teach_no_steps_again)).assertIsDisplayed()
        compose.onNodeWithTag("teach-retry").assertHasClickAction().performClick()
        compose.onNodeWithTag("teach-discard").assertHasClickAction().performClick()
        assertEquals(1, retried)
        assertEquals(1, discarded)
    }
}
