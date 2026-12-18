package com.shlok.ezer.core.screen.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenRecognizerTest {
    private fun node(id: String, vararg anchors: String) = ScreenNode(id = id, app = "com.example.app", anchors = anchors.associateWith { 1 })

    @Test fun fullMatchRecognizesScreen() {
        val n = node("a", "About this device", "Settings", "More")
        val r = ScreenRecognizer.identify(setOf("About this device", "Settings", "More"), listOf(n))
        assertNotNull(r)
        assertEquals("a", r!!.id)
        assertEquals(setOf("About this device", "Settings", "More"), r.matched)
        assertEquals(1.0, r.confidence, 1e-9)
    }

    @Test fun missingOneAnchorStillRecognizes() {
        val n = node("a", "About this device", "Settings", "More")
        val r = ScreenRecognizer.identify(setOf("About this device", "Settings"), listOf(n))
        assertNotNull(r)
        assertEquals("a", r!!.id)
        assertEquals(setOf("About this device", "Settings"), r.matched)
        assertTrue(r.confidence >= 0.5)
    }

    @Test fun commonWordAcrossScreensDoesNotMergeThem() {
        val a = node("a", "Save", "OK")
        val b = node("b", "cancel", "OK")
        assertNull(ScreenRecognizer.identify(setOf("OK"), listOf(a, b)))
    }

    @Test fun rarityDisambiguatesWhenUniqueAnchorAlsoPresent() {
        val a = node("a", "Save", "OK")
        val b = node("b", "cancel", "OK")
        val r = ScreenRecognizer.identify(setOf("OK", "Save"), listOf(a, b))
        assertNotNull(r)
        assertEquals("a", r!!.id)
    }

    @Test fun screenNotInGraphReturnsNull() {
        val n = node("a", "About this device", "Settings")
        assertNull(ScreenRecognizer.identify(setOf("Title of a brand new screen"), listOf(n)))
    }

    @Test fun onlyFuzzyAnchorsReturnsNull() {
        val a = node("a", "OK", "Back", "About this device")
        val b = node("b", "OK", "Back", "Settings")
        assertNull(ScreenRecognizer.identify(setOf("OK", "Back"), listOf(a, b)))
    }
}
