package com.shlok.ezer.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A Material part Ezer did not style takes its color from the scheme. None may fall back to Material's own palette. */
class MaterialColorsTest {
    @Test fun noRoleKeepsMaterialsColor() {
        listOf(LightColors to lightColorScheme(), DarkColors to darkColorScheme()).forEach { (ours, material) ->
            val left = roles(scheme(ours)).filter { (name, color) -> color == roles(material)[name] && color !in neutral }
            assertEquals("roles still in Material's color, dark=${ours.isDark}", emptySet<String>(), left.keys)
        }
    }

    @Test fun theRolesAreFound() = assertTrue("${roles(lightColorScheme()).keys}", roles(lightColorScheme()).size > 40)

    /** Black and white are nobody's palette; the scrim behind a sheet is black in both. */
    private val neutral = setOf(Color.Black, Color.White)

    private fun roles(of: ColorScheme): Map<String, Color> = ColorScheme::class.java.methods
        .filter { it.name.startsWith("get") && it.parameterCount == 0 && it.returnType == java.lang.Long.TYPE }
        .associate { it.name.removePrefix("get").substringBefore('-') to Color((it.invoke(of) as Long).toULong()) }
}
