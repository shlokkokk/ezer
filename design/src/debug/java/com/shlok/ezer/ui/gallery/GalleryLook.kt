package com.shlok.ezer.ui.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.shlok.ezer.contracts.Appearance
import com.shlok.ezer.contracts.ThemeAccent
import com.shlok.ezer.contracts.ThemeMode
import com.shlok.ezer.ui.theme.EzerTheme

/** One way to look at the components. The gallery screen and the snapshot tests use the same options. */
@Immutable
data class GalleryLook(
    val dark: Boolean = false,
    val accent: ThemeAccent = ThemeAccent.Blue,
    val largeText: Boolean = false,
    val rightToLeft: Boolean = false,
    val reduceMotion: Boolean = false,
    val longText: Boolean = false,
) {
    companion object {
        const val LARGE_FONT_SCALE = 2f

        val Saver = listSaver<GalleryLook, Any>(
            save = { listOf(it.dark, it.accent.name, it.largeText, it.rightToLeft, it.reduceMotion, it.longText) },
            restore = {
                GalleryLook(it[0] as Boolean, ThemeAccent.parse(it[1] as String), it[2] as Boolean, it[3] as Boolean, it[4] as Boolean, it[5] as Boolean)
            },
        )
    }
}

@Composable
fun GalleryFrame(look: GalleryLook, content: @Composable () -> Unit) {
    val appearance = Appearance(mode = if (look.dark) ThemeMode.Dark else ThemeMode.Light, accent = look.accent)
    EzerTheme(appearance = appearance, reduceMotion = look.reduceMotion) {
        val density = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides if (look.largeText) Density(density.density, GalleryLook.LARGE_FONT_SCALE) else density,
            LocalLayoutDirection provides if (look.rightToLeft) LayoutDirection.Rtl else LocalLayoutDirection.current,
            content = content,
        )
    }
}
