package com.shlok.ezer.ui.theme

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DimsTest {
    private val widths = listOf(240f, 280f, 320f, 360f, 393f, 412f, 480f, 600f, 840f, 1280f, 2000f)

    @Test fun nothingShrinksWhenTheWindowGrows() {
        widths.zipWithNext { a, b -> ezerDims(a, 800f) to ezerDims(b, 800f) }.forEach { (small, large) ->
            assertTrue(small.margin <= large.margin)
            assertTrue(small.pageTitle.value <= large.pageTitle.value)
        }
    }

    @Test fun everyWindowLeavesRoomForContent() = widths.forEach { w ->
        listOf(200f, 360f, 479f, 480f, 640f, 800f, 1300f).forEach { h ->
            val d = ezerDims(w, h)
            assertTrue("$w x $h", d.margin in 16.dp..32.dp && d.margin * 2 < (w * 0.2f).dp)
            assertTrue("$w x $h", d.sectionGap in 14.dp..28.dp)
            assertTrue("a finger needs 48 dp", d.rowMin >= 48.dp)
        }
    }

    @Test fun titlesAreAProperSizeNotHuge() {
        assertEquals(24f, ezerDims(320f, 640f).pageTitle.value, 0f)
        assertEquals(25f, ezerDims(393f, 850f).pageTitle.value, 0f)
        assertEquals(28f, ezerDims(1280f, 800f).pageTitle.value, 0f)
    }

    @Test fun aLowWindowPutsTheTitleInTheBar() {
        assertFalse(ezerDims(800f, 360f).largeTitle)
        assertTrue(ezerDims(360f, 800f).largeTitle)
    }

    @Test fun largeTextStillMakesTheTitleLarger() {
        val shown = listOf(1f, 1.3f, 1.5f, 2f).map { ezerDims(360f, 800f, it).pageTitle.value * it }
        shown.zipWithNext().forEach { (a, b) -> assertTrue("$shown", b > a) }
        assertTrue("$shown", shown.last() < 40f)
        assertEquals(ezerDims(360f, 800f, 1f), ezerDims(360f, 800f, 0.85f))
    }
}
