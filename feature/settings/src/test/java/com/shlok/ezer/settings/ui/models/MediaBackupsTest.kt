package com.shlok.ezer.settings.ui.models

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaBackupsTest {
    private val a = MediaPick("x", "a")
    private val b = MediaPick("x", "b")
    private val c = MediaPick("y", "a")

    @Test fun aNewOneGoesToTheEndAndAnOldOneIsReplaced() {
        assertEquals(listOf(a, b), withBackup(listOf(a), 1, b))
        assertEquals(listOf(a, c), withBackup(listOf(a, b), 1, c))
    }

    @Test fun theSameModelNeverStandsTwice() {
        assertEquals(listOf(b), withBackup(listOf(a, b), 0, b))
        assertEquals(listOf(a), withBackup(listOf(a, b), 1, a))
        assertEquals(listOf(a, b), withBackup(listOf(a, b), 1, b))
        assertEquals("another account may offer the same name", listOf(a, c), withBackup(listOf(a), 1, c))
    }
}
