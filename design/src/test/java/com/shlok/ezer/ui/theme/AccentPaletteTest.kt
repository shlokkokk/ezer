package com.shlok.ezer.ui.theme

import com.shlok.ezer.contracts.ThemeAccent

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AccentPaletteTest {
    @Test fun blueIsTheExistingPalette() {
        assertSame(LightColors, palette(dark = false, accent = ThemeAccent.Blue))
        assertSame(DarkColors, palette(dark = true, accent = ThemeAccent.Blue))
    }

    @Test fun otherAccentsOnlyReplaceAccentColors() {
        for (dark in listOf(false, true)) {
            val base = if (dark) DarkColors else LightColors
            for (accent in ThemeAccent.entries) {
                val c = palette(dark, accent)
                val (color, on) = accentTone(accent, dark)
                assertEquals(color, c.accent)
                assertEquals(on, c.onAccent)
                assertEquals(base.accentSoft.alpha, c.accentSoft.alpha, 0.002f)
                assertEquals(color.copy(alpha = 1f), c.accentSoft.copy(alpha = 1f))
                assertEquals(base.bg, c.bg)
                assertEquals(base.surface, c.surface)
                assertEquals(base.ink, c.ink)
                assertEquals(base.ok, c.ok)
                assertEquals(base.warn, c.warn)
                assertEquals(base.bad, c.bad)
                assertEquals(base.series, c.series)
                assertEquals(dark, c.isDark)
            }
        }
    }

    @Test fun textOnEveryAccentIsAtLeastAsLegibleAsOnDefaultBlue() {
        for (dark in listOf(false, true)) {
            val blue = palette(dark, ThemeAccent.Blue)
            val floor = contrast(blue.accent, blue.onAccent)
            for (accent in ThemeAccent.entries) {
                val c = palette(dark, accent)
                val ratio = contrast(c.accent, c.onAccent)
                assertTrue("$accent dark=$dark: ${"%.2f".format(ratio)} < ${"%.2f".format(floor)}", ratio >= floor - 0.01)
            }
        }
    }

    @Test fun everyAccentStandsOutFromThePage() {
        for (dark in listOf(false, true)) {
            for (accent in ThemeAccent.entries) {
                val c = palette(dark, accent)
                val ratio = contrast(c.accent, c.bg)
                assertTrue("$accent dark=$dark: ${"%.2f".format(ratio)}", ratio >= 3.0)
            }
        }
    }

    /** 4.5 to 1 is what small text needs to be read without strain. */
    @Test fun everyTextColourIsReadableOnEveryBackgroundItIsUsedOn() {
        for (dark in listOf(false, true)) for (accent in ThemeAccent.entries) {
            val c = palette(dark, accent)
            val filled = c.fill.compositeOver(c.surface)
            val pairs = mapOf(
                "accent" to (c.accent to c.accentSoft), "ok" to (c.ok to c.okSoft), "warn" to (c.warn to c.warnSoft), "bad" to (c.bad to c.badSoft),
                "ink2" to (c.ink2 to c.fill), "ink3" to (c.ink3 to c.fill),
            )
            for ((name, pair) in pairs) {
                val (text, soft) = pair
                for (back in listOf(c.bg, c.surface, soft.compositeOver(c.surface))) {
                    assertTrue("$name of $accent dark=$dark: ${"%.2f".format(contrast(text, back))}", contrast(text, back) >= 4.5)
                }
            }
            for (tone in listOf(c.accent, c.ok, c.bad)) assertTrue("$accent dark=$dark", contrast(tone, filled) >= 4.5)
            assertTrue("on $accent dark=$dark", contrast(c.onAccent, c.accent) >= 4.5)
            assertTrue("on ok and bad dark=$dark", contrast(c.onSolid, c.ok) >= 4.5 && contrast(c.onSolid, c.bad) >= 4.5)
        }
    }

    private fun contrast(a: Color, b: Color): Double {
        val (hi, lo) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    
    private fun luminance(c: Color): Double {
        fun channel(v: Float): Double = if (v <= 0.03928f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        return 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    }
}
