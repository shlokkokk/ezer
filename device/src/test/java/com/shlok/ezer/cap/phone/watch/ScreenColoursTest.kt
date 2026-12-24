package com.shlok.ezer.cap.phone.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenColoursTest {
    private fun picture(points: Int, colour: (Int) -> Int) = ByteArray(points * 3) { i -> (colour(i / 3) shr (16 - 8 * (i % 3))).toByte() }

    @Test fun findsTheColourThatCoversMostAndSurvivesTheWayToTheApp() {
        val found = ScreenColours.of(42, picture(100) { if (it < 95) 0xE8E8E8 else 0x000000 })
        assertEquals(ScreenColours(42, 0xE8E8E8, 95, 0xDCDCDC), found)
        assertEquals(found, ScreenColours.parse(found.line()))
    }

    @Test fun aBrokenLineIsLeftOut() {
        listOf("", "1 #ffffff 90", "x #ffffff 90 #ffffff", "1 #zz 90 #ffffff", "screenrecord: not found").forEach { assertNull(it, ScreenColours.parse(it)) }
    }

    private val page = ScreenColours(0, 0xFFFFFF, 60, 0xCCCCCC)
    private val grey = ScreenColours(0, 0xE0E0E0, 97, 0xDFDFDF)

    private fun told(vararg at: ScreenColours) = ColourStory().let { story -> at.flatMap(story::add) }

    @Test fun oneColourThatIsSoonGoneIsAFlash() {
        val notes = told(page, grey.copy(atMs = 1_000), grey.copy(atMs = 1_090), page.copy(atMs = 1_180))
        val flash = notes.single { it.flash }
        assertEquals(1_180, flash.atMs)
        assertEquals("FLASH: #e0e0e0 covered the screen for 180 ms", flash.text)
        assertTrue(notes.any { it.atMs == 1_000L && it.text == "#e0e0e0 covers 97% of the screen" })
    }

    @Test fun aPageOfOneColourIsNoFlash() {
        assertTrue("it stayed", told(page, grey.copy(atMs = 1_000), page.copy(atMs = 9_000)).none { it.flash })
        assertTrue("it was there before the watch began", told(grey, page.copy(atMs = 300)).none { it.flash })
    }

    @Test fun oneCoverAfterTheOtherIsSeenToo() {
        val white = ScreenColours(0, 0xFFFFFF, 95, 0xFAFAFA)
        assertEquals(1, told(white, grey.copy(atMs = 2_000), white.copy(atMs = 2_150)).count { it.flash })
    }

    @Test fun aVeilOverThePageShowsInTheAverage() {
        assertTrue(told(page, page.copy(atMs = 100, average = 0x888888)).any { "#888888 on average" in it.text })
    }

    @Test fun aMovingPictureCannotFillTheFile() {
        val story = ColourStory()
        val notes = (0L until 5_000L).sumOf { story.add(page.copy(atMs = it, average = if (it % 2 == 0L) 0 else 0xFFFFFF)).size }
        assertTrue("$notes", notes in 100..700)
    }
}
