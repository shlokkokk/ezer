package com.shlok.ezer.core.device.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityListTest {
    private val ezer = PermissionCommands.accessibilityService("com.shlok.ezer")
    private val ezerLong = "com.shlok.ezer/com.shlok.ezer.a11y.EzerAccessibilityService"
    private val other = "com.example.reader/.ReaderService"
    private val other2 = "org.sample.keys/org.sample.keys.KeyService"

    @Test
    fun emptyOrUnsetValues() {
        listOf(null, "", "   ", "null", "null\n", ":", " : ").forEach { raw ->
            assertEquals("raw=$raw", emptyList<String>(), AccessibilityList.entries(raw))
            assertFalse(AccessibilityList.contains(raw, ezer))
            assertEquals(ezer, AccessibilityList.with(raw, ezer))
            assertEquals("", AccessibilityList.without(raw, ezer))
        }
    }

    @Test
    fun appendKeepsOtherServicesInOrder() {
        assertEquals("$other:$ezer", AccessibilityList.with(other, ezer))
        assertEquals("$other:$other2:$ezer", AccessibilityList.with("$other:$other2\n", ezer))
    }

    @Test
    fun alreadyPresentIsNotDuplicated() {
        assertEquals("$other:$ezer", AccessibilityList.with("$other:$ezer", ezer))
        assertEquals("$ezerLong:$other", AccessibilityList.with("$ezerLong:$other", ezer))
        assertTrue(AccessibilityList.contains(ezerLong, ezer))
    }

    @Test
    fun removeKeepsOthersAndHandlesBothSpellings() {
        assertEquals("$other:$other2", AccessibilityList.without("$other:$ezer:$other2", ezer))
        assertEquals(other, AccessibilityList.without("$ezerLong:$other", ezer))
        assertEquals(other, AccessibilityList.without(other, ezer))
        assertEquals("", AccessibilityList.without(ezer, ezer))
    }

    @Test
    fun strayColonsAndSpacesAreCleanedUp() {
        assertEquals("$other:$other2:$ezer", AccessibilityList.with(":$other:: $other2 :", ezer))
        assertEquals("$other:$other2", AccessibilityList.without("$other::$ezer:$other2:", ezer))
    }

    @Test
    fun differentServiceOfSamePackageIsNotConfused() {
        val sibling = "com.shlok.ezer/.a11y.OtherService"
        assertFalse(AccessibilityList.contains(sibling, ezer))
        assertEquals(sibling, AccessibilityList.without("$sibling:$ezer", ezer))
    }
}
