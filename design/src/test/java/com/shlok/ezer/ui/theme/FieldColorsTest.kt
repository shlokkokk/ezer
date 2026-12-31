package com.shlok.ezer.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.shlok.ezer.contracts.ThemeAccent
import org.junit.Assert.assertTrue
import org.junit.Test

/** What one writes, the hint and the cursor can be told from the box of a field in every theme and accent. */
class FieldColorsTest {
    @Test fun nothingWrittenDisappears() {
        for (dark in listOf(false, true)) for (accent in ThemeAccent.entries - ThemeAccent.Wallpaper) {
            val c = palette(dark, accent)
            for ((ground, page) in mapOf("page" to c.bg, "sheet" to c.surface)) for ((state, fill) in mapOf("filled" to c.fill, "wrong" to c.badSoft)) {
                val box = fill.compositeOver(page)
                val where = "dark=$dark $accent on a $ground, $state"
                assertTrue("text, $where: ${contrast(c.ink, box)}", contrast(c.ink, box) >= 7)
                assertTrue("hint, $where: ${contrast(c.ink3, box)}", contrast(c.ink3, box) >= if (state == "wrong") 4.0 else 4.5)
                assertTrue("cursor, $where: ${contrast(c.accent, box)}", contrast(c.accent, box) >= 3)
            }
        }
    }

    private fun contrast(a: Color, b: Color): Double {
        val (low, high) = listOf(a.luminance(), b.luminance()).sorted()
        return (high + 0.05) / (low + 0.05)
    }
}
