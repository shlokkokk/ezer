package com.shlok.ezer.ui.theme

import com.shlok.ezer.contracts.ThemeAccent

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

@Immutable
class EzerColors(
    
    val bg: Color,
    
    val surface: Color,
    
    val fill: Color,
    
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    
    val inkSoft: Color,
    
    val hair: Color,
    
    val edge: Color,
    val accent: Color,
    val accentSoft: Color,
    
    val onAccent: Color,
    val ok: Color,
    val okSoft: Color,
    
    val warn: Color,
    val warnSolid: Color,
    val warnSoft: Color,
    val bad: Color,
    val badSoft: Color,
    
    val neutralSoft: Color,
    
    val answer: Color,
    
    val greySoft: Color,
    
    val glass: Color,
    val glassEdge: Color,
    
    val cardShadow: Color,
    
    val floatShadow: Color,
    
    val thumb: Color,
    
    val series: List<Color>,
    val seriesOther: Color,
    
    val grid: Color,
    val isDark: Boolean,
) {
    
    fun withAccent(accent: Color, onAccent: Color) = EzerColors(
        bg = bg, surface = surface, fill = fill, ink = ink, ink2 = ink2, ink3 = ink3, inkSoft = inkSoft, hair = hair, edge = edge,
        accent = accent, accentSoft = accent.copy(alpha = if (isDark) 0x29 / 255f else 0x1A / 255f), onAccent = onAccent,
        ok = ok, okSoft = okSoft, warn = warn, warnSolid = warnSolid, warnSoft = warnSoft, bad = bad, badSoft = badSoft,
        neutralSoft = neutralSoft, answer = answer, greySoft = greySoft, glass = glass, glassEdge = glassEdge,
        cardShadow = cardShadow, floatShadow = floatShadow, thumb = thumb, series = series, seriesOther = seriesOther,
        grid = grid, isDark = isDark,
    )

    
    fun forChat(): EzerColors {
        val page = if (isDark) bg else surface
        return EzerColors(
            bg = page, surface = surface, fill = fill, ink = ink, ink2 = ink2, ink3 = ink3, inkSoft = inkSoft, hair = hair, edge = edge,
            accent = accent, accentSoft = accentSoft, onAccent = onAccent,
            ok = ok, okSoft = okSoft, warn = warn, warnSolid = warnSolid, warnSoft = warnSoft, bad = bad, badSoft = badSoft,
            neutralSoft = neutralSoft, answer = if (isDark) Color(0xFF1C1C1F) else Color(0xFFF4F5F7), greySoft = greySoft,
            glass = if (isDark) glass else Color(0xF5FFFFFF), glassEdge = glassEdge,
            cardShadow = cardShadow, floatShadow = floatShadow, thumb = thumb, series = series, seriesOther = seriesOther,
            grid = grid, isDark = isDark,
        )
    }

    
    val userBubble: Color
        get() = accent.copy(alpha = if (isDark) 0.24f else 0.09f).compositeOver(if (isDark) bg else surface)

    /** Text and icons on a full [ok] or [bad]. Those are light in the dark palette, so white would not be readable on them. */
    val onSolid: Color
        get() = if (isDark) bg else Color.White
}

val LightColors = EzerColors(
    bg = Color(0xFFFFFFFF),
    surface = Color(0xFFFFFFFF),
    fill = Color(0x0A000000),
    ink = Color(0xFF1C1C1E),
    ink2 = Color(0xFF54555D),
    ink3 = Color(0xFF6D6E77),
    inkSoft = Color(0xFF4A4A50),
    hair = Color(0x12000000),
    edge = Color(0x17000000),
    accent = Color(0xFF0067DE),
    accentSoft = Color(0x1A0067DE),
    onAccent = Color(0xFFFFFFFF),
    ok = Color(0xFF187A42),
    okSoft = Color(0x1F187A42),
    warn = Color(0xFF9A5C00),
    warnSolid = Color(0xFFFF9F0A),
    warnSoft = Color(0x1FFF9F0A),
    bad = Color(0xFFCE271C),
    badSoft = Color(0x1ACE271C),
    neutralSoft = Color(0x0B000000),
    answer = Color(0x09000000),
    greySoft = Color(0x1F767680),
    glass = Color(0xB8FFFFFF),
    glassEdge = Color(0x0F000000),
    cardShadow = Color(0xFF000000),
    floatShadow = Color(0xFF000000),
    thumb = Color(0xFFFFFFFF),
    series = listOf(Color(0xFF2A78D6), Color(0xFFEB6834), Color(0xFF1BAF7A)),
    seriesOther = Color(0xFFB4B5BC),
    grid = Color(0x0F000000),
    isDark = false,
)

val DarkColors = EzerColors(
    bg = Color(0xFF0E0E10),
    surface = Color(0xFF1A1A1D),
    fill = Color(0x0FFFFFFF),
    ink = Color(0xFFF2F2F4),
    ink2 = Color(0xFFA4A5AD),
    ink3 = Color(0xFF94959D),
    inkSoft = Color(0xFFC6C6CD),
    hair = Color(0x14FFFFFF),
    edge = Color(0x17FFFFFF),
    accent = Color(0xFF3D97FF),
    accentSoft = Color(0x293D97FF),
    onAccent = Color(0xFF0E0E10),
    ok = Color(0xFF3CCF7A),
    okSoft = Color(0x243CCF7A),
    warn = Color(0xFFFFB340),
    warnSolid = Color(0xFFFF9F0A),
    warnSoft = Color(0x29FF9F0A),
    bad = Color(0xFFFF6961),
    badSoft = Color(0x24FF6961),
    neutralSoft = Color(0x12FFFFFF),
    answer = Color(0x0DFFFFFF),
    greySoft = Color(0x38767680),
    glass = Color(0xB81A1A1D),
    glassEdge = Color(0x14FFFFFF),
    cardShadow = Color.Transparent,
    floatShadow = Color(0xFF000000),
    thumb = Color(0xFFFFFFFF),
    series = listOf(Color(0xFF3987E5), Color(0xFFD95926), Color(0xFF199E70)),
    seriesOther = Color(0xFF5A5B62),
    grid = Color(0x12FFFFFF),
    isDark = true,
)

fun palette(dark: Boolean, accent: ThemeAccent): EzerColors {
    val base = if (dark) DarkColors else LightColors
    if (accent == ThemeAccent.Blue) return base
    val (color, on) = accentTone(accent, dark)
    return base.withAccent(color, on)
}

fun accentTone(accent: ThemeAccent, dark: Boolean): Pair<Color, Color> {
    val on = (if (dark) DarkColors else LightColors).onAccent
    return when (accent) {
        ThemeAccent.Blue -> (if (dark) DarkColors else LightColors).let { it.accent to it.onAccent }
        ThemeAccent.Indigo -> Color(if (dark) 0xFF8B89FF else 0xFF5856D6) to on
        ThemeAccent.Purple -> Color(if (dark) 0xFFC771F3 else 0xFF9A3BD8) to on
        ThemeAccent.Pink -> Color(if (dark) 0xFFFF5A88 else 0xFFCE1F58) to on
        ThemeAccent.Teal -> Color(if (dark) 0xFF1FA79F else 0xFF087874) to on
        ThemeAccent.Graphite -> if (dark) Color(0xFFE5E5EA) to Color(0xFF1C1C1E) else Color(0xFF3A3A3C) to Color.White
        ThemeAccent.Wallpaper -> WallpaperAccent.tone(dark)
    }
}

val LocalEzerColors = staticCompositionLocalOf { LightColors }
