package com.shlok.ezer.ui

import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.contracts.AccessibilityState
import com.shlok.ezer.settings.Problem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import com.shlok.ezer.settings.ui.Fix
import com.shlok.ezer.settings.ui.StatusCopy

class AccessibilityStatusCopyTest {
    @get:Rule val texts = EnglishStrings()

    @Test fun restrictedDisabledAccessibilityExplainsTheAppInfoRoute() {
        val problem = Problem.Accessibility(AccessibilityState.Off, restrictedSettings = true)
        assertTrue(StatusCopy.banner(problem).detail.contains("Allow restricted settings"))
        val explanation = StatusCopy.explain(problem, "14")
        assertTrue(explanation.body.contains("app info"))
        assertTrue(explanation.body.contains("if that option is available"))
        assertFalse(explanation.body.contains("off and on again"))
        assertEquals(Fix.OpenAccessibility, explanation.fix)
        assertEquals(Fix.OpenAppInfo, explanation.secondaryAction?.second)
    }

    @Test fun unrestrictedDisabledAccessibilityOpensAccessibilitySettings() {
        val problem = Problem.Accessibility(AccessibilityState.Off)
        assertFalse(StatusCopy.banner(problem).detail.contains("Allow restricted settings"))
        val explanation = StatusCopy.explain(problem, "14")
        assertEquals(Fix.OpenAccessibility, explanation.fix)
        assertNull(explanation.secondaryAction)
    }
}
