package com.shlok.ezer.ui

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyShortcutTest {
    @Test fun onlyWithCtrlAndOnlyOnce() {
        for (s in KeyShortcut.entries) {
            assertEquals(s, KeyShortcut.of(s.key, onlyCtrl = true, repeated = false))
            assertNull(KeyShortcut.of(s.key, onlyCtrl = false, repeated = false))
            assertNull(KeyShortcut.of(s.key, onlyCtrl = true, repeated = true))
        }
    }

    @Test fun keysForWorkingWithTextStayFree() {
        val text = listOf(KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_V, KeyEvent.KEYCODE_X, KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_Y)
        assertTrue(text.none { key -> KeyShortcut.of(key, onlyCtrl = true, repeated = false) != null })
    }

    @Test fun noTwoShareAKey() = assertEquals(KeyShortcut.entries.size, KeyShortcut.entries.distinctBy { it.key }.size)
}
