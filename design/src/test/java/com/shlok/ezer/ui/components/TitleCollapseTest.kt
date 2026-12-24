package com.shlok.ezer.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleCollapseTest {
    @Test fun theSmallTitleAppearsAsTheLargeOneLeaves() {
        assertEquals(0f, titleShown(0, 100), 0f)
        assertEquals(1f, titleShown(100, 100), 0f)
        assertEquals(1f, titleShown(Int.MAX_VALUE, 100), 0f)
        val steps = (0..100 step 5).map { titleShown(it, 100) }
        steps.zipWithNext().forEach { (a, b) -> assertTrue(b >= a) }
    }

    @Test fun beforeTheTitleIsMeasuredTheBarStaysEmpty() = assertEquals(0f, titleShown(50, 0), 0f)
}
