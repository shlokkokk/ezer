package com.shlok.ezer.ui.theme

import android.content.Context
import android.provider.Settings
import android.view.View
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge

object EzerMotion {
    const val PAGE_MS = 220
    const val SWITCH_MS = 200
    const val NAV_PARALLAX = 4
    
    val Decelerate: Easing = CubicBezierEasing(0f, 0f, 0.2f, 1f)

    fun <T> page(reduceMotion: Boolean): AnimationSpec<T> = if (reduceMotion) snap() else tween(PAGE_MS, easing = Decelerate)
    fun <T> switch(reduceMotion: Boolean): AnimationSpec<T> = if (reduceMotion) snap() else tween(SWITCH_MS, easing = Decelerate)
}

@Volatile
var animatorScaleProvider: ((Context) -> Float?)? = null

@Volatile
var appearanceProvider: (@Composable () -> Appearance)? = null

@Composable
fun rememberConfiguredAppearance(): Appearance {
    val provider = appearanceProvider
        ?: error("appearanceProvider was not initialized in EzerApp.onCreate()")
    return provider()
}

fun animationsOff(
    context: Context,
    userAnimatorScale: () -> Float? = { animatorScaleProvider?.invoke(context) },
): Boolean =
    (userAnimatorScale()
        ?: Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)) == 0f

val LocalReduceMotion = staticCompositionLocalOf { false }

object EzerTheme {
    val colors: EzerColors
        @Composable @ReadOnlyComposable get() = LocalEzerColors.current

    val reduceMotion: Boolean
        @Composable @ReadOnlyComposable get() = LocalReduceMotion.current
}

@Immutable
data class Appearance(
    val mode: ThemeMode = ThemeMode.System,
    val accent: ThemeAccent = ThemeAccent.Blue,
    val skin: SkinSpec = SkinSpec(),
    val logoVersion: Long = 0L,
) {
    fun isDark(systemDark: Boolean): Boolean = when (mode) {
        ThemeMode.System -> systemDark
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
}

fun ComponentActivity.systemBarsFor(dark: Boolean) {
    val transparent = android.graphics.Color.TRANSPARENT
    val lightScrim = android.graphics.Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
    val darkScrim = android.graphics.Color.argb(0x80, 0x1b, 0x1b, 0x1b)
    enableEdgeToEdge(
        statusBarStyle = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent),
        navigationBarStyle = if (dark) SystemBarStyle.dark(darkScrim) else SystemBarStyle.light(lightScrim, darkScrim),
    )
}

@Composable
fun EzerTheme(
    appearance: Appearance,
    dark: Boolean = appearance.isDark(isSystemInDarkTheme()),
    reduceMotion: Boolean = false,
    content: @Composable () -> Unit,
) = CompositionLocalProvider(LocalLogoVersion provides appearance.logoVersion) {
    EzerTheme(
        dark = dark,
        accent = appearance.accent,
        skin = appearance.skin,
        reduceMotion = reduceMotion,
        content = content,
    )
}

@Composable
fun EzerTheme(
    dark: Boolean = isSystemInDarkTheme(),
    accent: ThemeAccent = ThemeAccent.Blue,
    skin: SkinSpec = SkinSpec(),
    reduceMotion: Boolean = false,
    content: @Composable () -> Unit,
) {
    val imageHue = skin.accentHue
    val colors = remember(dark, accent, imageHue) {
        val base = palette(dark, accent)
        if (imageHue == null) base else SkinAccent.tone(imageHue, dark).let { (color, on) -> base.withAccent(color, on) }
    }
    val materialColors = remember(colors) { scheme(colors) }
    val layoutDirection = if (androidx.compose.ui.platform.LocalConfiguration.current.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
        LayoutDirection.Rtl
    } else {
        LayoutDirection.Ltr
    }
    CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection,
        LocalEzerColors provides colors,
        LocalReduceMotion provides reduceMotion,
        LocalSkinSpec provides skin,
    ) {
        MaterialTheme(colorScheme = materialColors, typography = EzerTypography) {
            CompositionLocalProvider(LocalContentColor provides colors.ink, content = content)
        }
    }
}

internal val EzerTypography = Typography(
    displayLarge = EzerType.Display,
    displayMedium = EzerType.Display,
    displaySmall = EzerType.Display,
    headlineLarge = EzerType.LargeTitle,
    headlineMedium = EzerType.LargeTitle,
    headlineSmall = EzerType.Title,
    titleLarge = EzerType.Title,
    titleMedium = EzerType.BodyStrong,
    titleSmall = EzerType.BodyStrong,
    bodyLarge = EzerType.Body,
    bodyMedium = EzerType.Body,
    bodySmall = EzerType.Caption,
    labelLarge = EzerType.Body.copy(fontWeight = FontWeight.Medium),
    labelMedium = EzerType.Label,
    labelSmall = EzerType.Micro,
)

private fun scheme(c: EzerColors): ColorScheme {
    val base = if (c.isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = c.ink, onPrimary = c.surface, primaryContainer = c.fill, onPrimaryContainer = c.ink,
        secondary = c.ink, onSecondary = c.surface,
        background = c.bg, onBackground = c.ink,
        surface = c.surface, onSurface = c.ink, surfaceVariant = c.fill, onSurfaceVariant = c.ink2,
        surfaceContainerLowest = c.surface, surfaceContainerLow = c.surface, surfaceContainer = c.surface,
        surfaceContainerHigh = c.surface, surfaceContainerHighest = c.surface, surfaceTint = c.surface,
        outline = c.ink3, outlineVariant = c.hair,
        error = c.bad, onError = Color.White,
    )
}
