package com.shlok.ezer.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HourColorTest {
    private fun contrast(a: Color, b: Color): Float {
        val (low, high) = listOf(a.luminance(), b.luminance()).sorted()
        return (high + 0.05f) / (low + 0.05f)
    }

    @Test fun everyMinuteCanBeReadInEveryTheme() {
        for (colors in listOf(LightColors, DarkColors)) for (minute in 0..1440) {
            val hour = colors.hourColor(minute)
            val ground = colors.hourGround(hour)
            val at = "dark=${colors.isDark} minute=$minute"
            assertTrue("$at title ${contrast(colors.ink, ground)}", contrast(colors.ink, ground) >= 7f)
            assertTrue("$at text ${contrast(colors.ink2, ground)}", contrast(colors.ink2, ground) >= 4.5f)
            assertTrue("$at marker ${contrast(hour, ground)}", contrast(hour, ground) >= 3f)
        }
    }

    @Test fun midnightIsTheSameFromBothSides() = assertEquals(LightColors.hourColor(0), LightColors.hourColor(1440))
}
