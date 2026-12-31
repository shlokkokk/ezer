package com.shlok.ezer.ui.components

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class BrandTileTest {
    private val blue = Color(0xFF082DFF)

    @Test fun aBrandKeepsItsColourWhereItCanBeSeen() = assertEquals(blue, readable(blue, Color(0xFFF4F4F4), Color.Black))

    @Test fun aDarkBrandIsLightenedAtNight() = assertNotEquals(blue, readable(blue, Color(0xFF1C1C1F), Color.White))

    @Test fun whereNothingElseWorksTheTextColourDoes() = assertEquals(Color.DarkGray, readable(Color.Black, Color.Black, Color.DarkGray))
}
