package com.shlok.ezer.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import com.shlok.ezer.contracts.ThemeAccent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperAccentTest {
    @After fun reset() = WallpaperAccent.use(null)

    @Test fun everyWallpaperGivesAReadableColour() {
        for (dark in listOf(false, true)) for (hue in 0 until 360 step 5) for (light in listOf(0.2f, 0.5f, 0.92f)) {
            WallpaperAccent.use(Color.hsl(hue.toFloat(), 0.4f, light))
            val c = palette(dark, ThemeAccent.Wallpaper)
            for (back in listOf(c.bg, c.surface, c.accentSoft.compositeOver(c.surface), c.onAccent))
                assertTrue("hue $hue light $light dark=$dark", contrast(c.accent, back) >= 4.5)
        }
    }

    @Test fun greyWallpapersAreGraphite() {
        WallpaperAccent.use(Color(0xFF7A7A7C))
        for (dark in listOf(false, true)) assertEquals(accentTone(ThemeAccent.Graphite, dark), accentTone(ThemeAccent.Wallpaper, dark))
    }

    @Test fun withoutAColourItIsBlue() {
        for (dark in listOf(false, true)) assertEquals(accentTone(ThemeAccent.Blue, dark), accentTone(ThemeAccent.Wallpaper, dark))
    }
}
