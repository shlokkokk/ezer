package com.shlok.ezer.core.engine.device.oldtests

import com.shlok.ezer.core.device.*
import com.shlok.ezer.core.device.access.*
import com.shlok.ezer.core.device.adb.*
import com.shlok.ezer.core.device.shell.*
import com.shlok.ezer.core.engine.device.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityListTest {
    private val ezer = CommandQuoting.accessibilityService("com.shlok.ezer")
    private val ezerLong = "com.shlok.ezer/com.shlok.ezer.a11y.EzerAccessibilityService"
    private val other = "com.example.reader/.ReaderService"
    private val other2 = "org.sample.keys/org.sample.keys.KeyService"

    @Test
    fun emptyOrUnsetValues() {
        listOf(null, "", "   ", "null", "null\n", ":", " : ").forEach { raw ->
            assertEquals("raw=$raw", emptyList<String>(), AccessibilityListOps.entries(raw))
            assertFalse(AccessibilityListOps.contains(raw, ezer))
            assertEquals(ezer, AccessibilityListOps.with(raw, ezer))
            assertEquals("", AccessibilityListOps.without(raw, ezer))
        }
    }

    @Test
    fun appendKeepsOtherServicesInOrder() {
        assertEquals("$other:$ezer", AccessibilityListOps.with(other, ezer))
        assertEquals("$other:$other2:$ezer", AccessibilityListOps.with("$other:$other2\n", ezer))
    }

    @Test
    fun alreadyPresentIsNotDuplicated() {
        assertEquals("$other:$ezer", AccessibilityListOps.with("$other:$ezer", ezer))
        assertEquals("$ezerLong:$other", AccessibilityListOps.with("$ezerLong:$other", ezer))
        assertTrue(AccessibilityListOps.contains(ezerLong, ezer))
    }

    @Test
    fun removeKeepsOthersAndHandlesBothSpellings() {
        assertEquals("$other:$other2", AccessibilityListOps.without("$other:$ezer:$other2", ezer))
        assertEquals(other, AccessibilityListOps.without("$ezerLong:$other", ezer))
        assertEquals(other, AccessibilityListOps.without(other, ezer))
        assertEquals("", AccessibilityListOps.without(ezer, ezer))
    }

    @Test
    fun strayColonsAndSpacesAreCleanedUp() {
        assertEquals("$other:$other2:$ezer", AccessibilityListOps.with(":$other:: $other2 :", ezer))
        assertEquals("$other:$other2", AccessibilityListOps.without("$other::$ezer:$other2:", ezer))
    }

    @Test
    fun differentServiceOfSamePackageIsNotConfused() {
        val sibling = "com.shlok.ezer/.a11y.OtherService"
        assertFalse(AccessibilityListOps.contains(sibling, ezer))
        assertEquals(sibling, AccessibilityListOps.without("$sibling:$ezer", ezer))
    }
}
