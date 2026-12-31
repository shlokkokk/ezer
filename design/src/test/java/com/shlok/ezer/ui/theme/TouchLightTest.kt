package com.shlok.ezer.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchLightTest {
    @Test fun aFingerIsBrighterThanAKeyboardAndThatThanAMouse() {
        val finger = lightFor(pressed = true, focused = true, hovered = true)
        val keyboard = lightFor(pressed = false, focused = true, hovered = true)
        val mouse = lightFor(pressed = false, focused = false, hovered = true)
        assertTrue(finger > keyboard && keyboard > mouse && mouse > 0f)
        assertEquals(0f, lightFor(pressed = false, focused = false, hovered = false))
    }
}
