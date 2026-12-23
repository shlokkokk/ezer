package com.shlok.ezer.contracts

import androidx.compose.runtime.Immutable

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
