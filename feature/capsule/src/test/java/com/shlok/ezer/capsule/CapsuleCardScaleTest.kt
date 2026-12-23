package com.shlok.ezer.capsule

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class CapsuleCardScaleTest {
    @Test fun defaultsToNormal() {
        assertEquals(CapsuleCardScale.Normal, CapsuleCardScale.DEFAULT)
        assertEquals(1f, CapsuleCardScale.DEFAULT.factor, 0f)
    }

    @Test fun unknownPercentFallsBackToNormal() {
        assertEquals(CapsuleCardScale.Normal, CapsuleCardScale.parse(101))
        assertEquals(CapsuleCardScale.Normal, CapsuleCardScale.parse(0))
        assertEquals(CapsuleCardScale.XLarge, CapsuleCardScale.parse(130))
    }

    @Test fun normalKeepsTodaySWidth() {
        assertEquals(322.dp, CapsuleCardScale.Normal.width(600))
        assertEquals(322.dp, CapsuleCardScale.Normal.width(360))
        assertEquals(296.dp, CapsuleCardScale.Normal.width(320))
        assertEquals(240.dp, CapsuleCardScale.Normal.width(250))
    }

    @Test fun scaledWidthNeverLeavesTheSamePixelBounds() {
        for (s in CapsuleCardScale.entries) {
            for (screen in listOf(250, 320, 360, 411, 600, 840)) {
                val rendered = s.width(screen) * s.factor
                val upper = maxOf(screen - 24, 240).dp
                assert(rendered <= upper + 0.01.dp) { "$s on $screen -> $rendered" }
                assert(rendered >= 240.dp - 0.01.dp) { "$s on $screen -> $rendered" }
            }
        }
    }

    @Test fun wideScreenKeepsFullCardWidthWhenItFits() {
        assertEquals(322.dp, CapsuleCardScale.XLarge.width(600))
        assertEquals(336.dp, CapsuleCardScale.XLarge.width(360) * CapsuleCardScale.XLarge.factor)
    }
}
