package com.shlok.ezer.core.screen.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ScreenNodeTest {
    @Test fun screenIdIsDeterministicAndStable() {
        val a = ScreenId.of("com.example.app", "About this device|Settings")
        val b = ScreenId.of("com.example.app", "About this device|Settings")
        assertEquals(a, b)
        assertEquals(16, a.length) // 16 hex
        assertNotEquals(ScreenId.of("com.example.app", "About this device|Settings"), ScreenId.of("com.other.app", "About this device|Settings"))
        assertNotEquals(ScreenId.of("com.example.app", "About this device|Settings"), ScreenId.of("com.example.app", "About this device|Settings|More"))
        assertEquals(a, ScreenId.of("com.example.app", "About this device|Settings"))
    }

    @Test fun transitionKeyUsesTupleNotCounters() {
        val a = Transition("click", "Settings", TransitionEffect.NAVIGATED, "target", count = 1, offTrack = 0)
        val b = Transition("click", "Settings", TransitionEffect.NAVIGATED, "target", count = 9, offTrack = 3)
        assertEquals(a.key(), b.key())
        val c = Transition("click", "Back", TransitionEffect.NAVIGATED, "target", count = 1)
        assertNotEquals(a.key(), c.key())
    }
}
