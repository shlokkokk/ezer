package com.shlok.ezer.miniapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniAppShortcutsTest {
    @Test fun shortcutIdIsStable() {
        assertEquals("miniapp:ledger-3f9a", MiniAppShortcuts.shortcutId("ledger-3f9a"))
        assertEquals(MiniAppShortcuts.shortcutId("ledger-3f9a"), MiniAppShortcuts.shortcutId("ledger-3f9a"))
        assertNotEquals(MiniAppShortcuts.shortcutId("ledger-3f9a"), MiniAppShortcuts.shortcutId("ledger-3f9b"))
    }

    @Test fun eachMiniAppIsItsOwnRecentsDocument() {
        assertEquals("ezer-miniapp://app/ledger-3f9a", MiniAppActivity.documentData("ledger-3f9a"))
        assertEquals(MiniAppActivity.documentData("ledger-3f9a"), MiniAppActivity.documentData("ledger-3f9a"))
        assertNotEquals(MiniAppActivity.documentData("ledger-3f9a"), MiniAppActivity.documentData("price-9c12"))
    }

    @Test fun fallbackIconUsesTheFirstLetter() {
        assertEquals("E", MiniAppShortcuts.letter("expense book"))
        assertEquals("L", MiniAppShortcuts.letter(" ledger"))
        assertEquals("M", MiniAppShortcuts.letter("  "))
        assertEquals("📒", MiniAppShortcuts.letter("📒 ledger"))
    }

    @Test fun iconDecodeRejectsAbsurdSizesAndSamplesDown() {
        assertNull(MiniAppShortcuts.sampleSize(0, 0))
        assertNull(MiniAppShortcuts.sampleSize(-1, 192))
        assertNull(MiniAppShortcuts.sampleSize(MiniAppShortcuts.MAX_ICON_SIDE + 1, 192))
        assertNull(MiniAppShortcuts.sampleSize(192, 50_000))
        assertEquals(1, MiniAppShortcuts.sampleSize(192, 192))
        assertEquals(1, MiniAppShortcuts.sampleSize(64, 64))
        assertEquals(1, MiniAppShortcuts.sampleSize(383, 383))
        assertEquals(2, MiniAppShortcuts.sampleSize(384, 384))
        assertEquals(2, MiniAppShortcuts.sampleSize(512, 512))
        assertEquals(16, MiniAppShortcuts.sampleSize(4096, 4096))
        val s = MiniAppShortcuts.sampleSize(4096, 300)!!
        assertTrue((4096L / s) * (300 / s) <= MiniAppShortcuts.MAX_DECODED_PIXELS)
        for (w in listOf(1, 191, 192, 1000, 2049, 4096)) for (h in listOf(1, 192, 777, 4096)) {
            val k = MiniAppShortcuts.sampleSize(w, h)!!
            assertTrue("$w x $h / $k", (w / k).toLong() * (h / k) <= MiniAppShortcuts.MAX_DECODED_PIXELS)
        }
    }
}
