package com.shlok.ezer.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenshotFrameTest {
    private val phone = Size(1080f, 2340f)

    @Test fun aPictureOfAScreenIsShownWholeInTheMiddle() {
        val same = ScreenshotFrame(Size(540f, 1170f), phone)
        assertEquals(phone, same.base)
        val shorter = ScreenshotFrame(Size(1080f, 1080f), phone)
        assertEquals(Offset(0f, 630f), shorter.keep(Offset.Zero, 1f))
        val turned = ScreenshotFrame(Size(1080f, 2340f), Size(2340f, 1080f))
        assertEquals("whole, also when the phone lies on its side", 1080f, turned.base.height, 0.5f)
    }

    @Test fun aVeryLongPictureFillsTheWidthAndScrolls() {
        val long = ScreenshotFrame(Size(1080f, 9000f), phone)
        assertEquals(1080f, long.base.width, 0.5f)
        assertEquals("starts at its top", Offset.Zero, long.keep(Offset(0f, 500f), 1f))
        assertEquals("ends at its bottom", 2340f - 9000f, long.keep(Offset(0f, -99_999f), 1f).y, 0.5f)
        assertTrue(long.atTop(Offset.Zero, 1f))
        assertFalse("pulling down reads back up first", long.atTop(Offset(0f, -10f), 1f))
    }

    @Test fun whatLiesUnderTheFingersStaysThere() {
        val frame = ScreenshotFrame(phone, phone)
        val finger = Offset(400f, 900f)
        val at = frame.zoomed(Offset.Zero, 1f, 2f, finger)
        assertEquals(finger, at + finger * 2f)
        assertEquals("no gap at an edge", Offset.Zero, frame.zoomed(at, 2f, 1f, Offset(0f, 0f)))
        assertFalse("a closer look is moved, not put away", frame.atTop(at, 2f))
    }
}
