package com.shlok.ezer.teach.ui


import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.shlok.ezer.ui.gallery.checkForEveryone
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The pages for teaching Ezer something with the largest text and right to left. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class TeachForEveryoneTest {
    @get:Rule val compose = createComposeRule()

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

    @Test fun everyPage() = compose.checkForEveryone(
        mapOf<String, @Composable () -> Unit>(
            "start" to { TeachIntroPage("", {}) },
            "summary" to { TeachSummaryPage(view(), {}, {}, {}) },
            "basic summary" to { TeachSummaryPage(view(folded = emptyList(), basic = true), {}, {}, {}) },
            "done" to { TeachDonePage("Search home decor on Pinterest and save", "Find ideas on Pinterest and save the first one", {}, {}) },
        ),
    )
}
