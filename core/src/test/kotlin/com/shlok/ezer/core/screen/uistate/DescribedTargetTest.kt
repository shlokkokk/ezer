package com.shlok.ezer.core.screen.uistate

import com.shlok.ezer.core.testing.button
import com.shlok.ezer.core.testing.field
import com.shlok.ezer.core.testing.label
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DescribedTargetTest {
    private val screen = listOf(
        label("@e1", "Sign in"),
        button("@e2", "Sign in", y = 300),
        button("@e3", "Follow", y = 400),
        button("@e4", "Follow", y = 500),
        button("@e5", "Sign in with email", y = 600),
        field("@e6", "Search products", y = 700).copy(placeholder = "Search products"),
        field("@e7", "Alex Chen", y = 800, hint = false).copy(placeholder = "Recipient"),
        UiElement("@e8", "link", "Follow", 540, 2200, listOf(0, 880, 999, 960), null, true, false, false),
    )

    private fun match(text: String, role: String? = null, field: Boolean = false) = DescribedTarget.match(screen, ElementQuery(text, role, field))

    @Test fun uniqueExactNameIsFound() {
        assertEquals("@e5", (match("sign in with EMAIL") as DescribedMatch.Found).element.ref)
    }

    @Test fun sameTextOnALabelAndAButtonPicksTheOneThatCanBeTapped() {
        assertEquals("@e2", (match("Sign in") as DescribedMatch.Found).element.ref)
    }

    @Test fun severalTappableMatchesAreAmbiguous() {
        val m = match("Follow") as DescribedMatch.Ambiguous
        assertEquals(listOf("@e3", "@e4", "@e8"), m.candidates.map { it.ref })
    }

    @Test fun roleNarrowsSameNamedElements() {
        assertEquals("@e8", (match("Follow", role = "LINK") as DescribedMatch.Found).element.ref)
        assertTrue(match("Follow", role = "button") is DescribedMatch.Ambiguous)
    }

    @Test fun exactMatchWinsOverPartialMatches() {
        val els = listOf(button("@e1", "Submit"), button("@e2", "Place order"))
        assertEquals("@e1", (DescribedTarget.match(els, ElementQuery("Submit")) as DescribedMatch.Found).element.ref)
    }

    @Test fun partialTextIsUsedWhenNothingMatchesExactly() {
        assertEquals("@e5", (match("Sign in with") as DescribedMatch.Found).element.ref)
    }

    @Test fun exactnessIsReported() {
        assertEquals(true, (match("sign in with email") as DescribedMatch.Found).exact)
        assertEquals(false, (match("Sign in with") as DescribedMatch.Found).exact)
    }

    @Test fun disabledElementsDoNotCountAsActionable() {
        val off = button("@e1", "Next").copy(states = setOf(UiStates.DISABLED))
        val on = button("@e2", "Next", y = 300)
        assertEquals("@e2", (DescribedTarget.match(listOf(off, on), ElementQuery("Next")) as DescribedMatch.Found).element.ref)
    }

    @Test fun substringOnlyMatchesActionableElements() {
        val els = listOf(label("@e1", "Please read the user agreement first"), button("@e2", "Agree to the user agreement and continue", y = 300))
        assertEquals("@e2", (DescribedTarget.match(els, ElementQuery("User agreement")) as DescribedMatch.Found).element.ref)
        assertEquals(DescribedMatch.None, DescribedTarget.match(listOf(els[0]), ElementQuery("User agreement")))
    }

    @Test fun ambiguousListsActionableCandidatesFirst() {
        val els = listOf(label("@e1", "Follow"), label("@e2", "Follow", y = 300))
        assertEquals(listOf("@e1", "@e2"), (DescribedTarget.match(els, ElementQuery("Follow")) as DescribedMatch.Ambiguous).candidates.map { it.ref })
        val mixed = listOf(label("@e1", "Follow"), button("@e2", "Follow", y = 300), button("@e3", "Follow", y = 400))
        assertEquals(listOf("@e2", "@e3", "@e1"), (DescribedTarget.match(mixed, ElementQuery("Follow")) as DescribedMatch.Ambiguous).candidates.map { it.ref })
    }

    @Test fun neighbourIsTheClosestOtherText() {
        val els = listOf(label("@e1", "Alex Chen", y = 290), button("@e2", "Follow", y = 300), label("@e3", "Sam Lee", y = 600))
        assertEquals("Alex Chen", DescribedTarget.neighbour(els[1], els))
    }

    @Test fun nothingMatching() {
        assertEquals(DescribedMatch.None, match("Cart"))
        assertEquals(DescribedMatch.None, match("   "))
        assertEquals(DescribedMatch.None, match("Follow", role = "checkbox"))
    }

    @Test fun typingLooksOnlyAtInputFieldsAndTheirPlaceholders() {
        assertEquals("@e7", (match("Recipient", field = true) as DescribedMatch.Found).element.ref)
        assertEquals("@e6", (match("Search", field = true) as DescribedMatch.Found).element.ref)
        assertEquals(DescribedMatch.None, match("Sign in", field = true))
    }
}
