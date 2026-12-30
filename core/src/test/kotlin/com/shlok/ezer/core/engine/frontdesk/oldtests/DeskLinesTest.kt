package com.shlok.ezer.core.engine.frontdesk.oldtests

import com.shlok.ezer.core.engine.frontdesk.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeskLinesTest {
    @Test
    fun quotedDetailsAreKept() {
        assertEquals("Open \"Spotify\", find the \"Get Premium\" entry", stripDetails("Open \"Spotify\", find the \"Get Premium\" entry"))
        assertEquals("Opened the event 'Dinner with Sam'", stripDetails("Opened the event 'Dinner with Sam'"))
    }

    @Test
    fun coordinatesAreStrippedAndWhitespaceCollapsed() {
        assertEquals("Opened \"Friday dinner\" tapped", stripDetails("Opened \"Friday dinner\"\n tapped [120, 340]"))
    }

    @Test
    fun longLinesAreNotCut() {
        val long = "Look up trains from Boston South to New York Penn on Dec 19,".repeat(10)
        assertEquals(long.trim(), deskLine(long))
        assertNull(deskLine("  [1, 2] "))
    }
}
