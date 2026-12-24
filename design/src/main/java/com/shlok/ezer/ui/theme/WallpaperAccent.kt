package com.shlok.ezer.ui.theme

import android.content.Context
import android.os.Build
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.shlok.ezer.contracts.ThemeAccent
import kotlin.math.max
import kotlin.math.min

/**
 * The colour Android 12 and newer take from the wallpaper. Only its hue is used: [SkinAccent.tone] makes it as strong as it can be
 * while it is still readable, because a wallpaper can be pale. Older phones have none, and there the accent is Blue.
 */
object WallpaperAccent {
    private var seed by mutableStateOf<Color?>(null)

    val available: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    /** Android changes the colour with the wallpaper, so it is read again with each page. */
    fun read(context: Context): Color? {
        if (available) use(runCatching { Color(context.getColor(android.R.color.system_accent1_500)) }.getOrNull())
        return seed
    }

    @VisibleForTesting fun use(color: Color?) { if (seed != color) seed = color }

    internal fun tone(dark: Boolean): Pair<Color, Color> {
        val c = seed ?: return accentTone(ThemeAccent.Blue, dark)
        val hi = max(c.red, max(c.green, c.blue))
        val lo = min(c.red, min(c.green, c.blue))
        // A black and white wallpaper, or the grey style of Android.
        if (hi == 0f || (hi - lo) / hi < GREY) return accentTone(ThemeAccent.Graphite, dark)
        return SkinAccent.tone(SkinAccent.hueOf(c.red, c.green, c.blue, hi, lo), dark)
    }

    private const val GREY = 0.12f
}
