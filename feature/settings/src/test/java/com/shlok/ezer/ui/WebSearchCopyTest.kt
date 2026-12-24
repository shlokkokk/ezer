package com.shlok.ezer.ui

import com.shlok.ezer.core.search.WebSearchProvider
import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.settings.GroundingStatus
import com.shlok.ezer.settings.WebSearchConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import com.shlok.ezer.settings.ui.WebSearchCopy

class WebSearchCopyTest {
    @get:Rule val texts = EnglishStrings()

    @Test fun googleSearchCopyReflectsGroundingAvailability() {
        assertEquals("Google Search", WebSearchCopy.name(WebSearchProvider.Google))
        val note = WebSearchCopy.note(WebSearchProvider.Google)
        assertTrue(note.contains("Gemini"))

        val withProvider = GroundingStatus(available = false, providerName = "LM Studio")
        assertTrue(
            WebSearchCopy.problem(
                WebSearchProvider.Google,
                WebSearchProvider.Problem.UnsupportedProvider,
                withProvider,
            ).contains("LM Studio"),
        )

        val noModel = GroundingStatus(available = false, providerName = null)
        assertTrue(
            WebSearchCopy.problem(
                WebSearchProvider.Google,
                WebSearchProvider.Problem.UnsupportedProvider,
                noModel,
            ).contains("Settings"),
        )

        assertEquals(
            "Unavailable",
            WebSearchCopy.value(
                WebSearchConfig(
                    enabled = true,
                    provider = WebSearchProvider.Google,
                    grounding = withProvider,
                ),
            ),
        )
        assertEquals(
            "Google Search",
            WebSearchCopy.value(
                WebSearchConfig(
                    enabled = true,
                    provider = WebSearchProvider.Google,
                    grounding = GroundingStatus(available = true, providerName = "Gemini"),
                ),
            ),
        )
    }
}
