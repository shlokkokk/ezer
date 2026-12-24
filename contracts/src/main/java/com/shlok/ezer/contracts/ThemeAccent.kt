package com.shlok.ezer.contracts

enum class ThemeAccent {
    Blue, Indigo, Purple, Pink, Teal, Graphite, Wallpaper;

    companion object {
        fun parse(s: String?): ThemeAccent = entries.firstOrNull { it.name == s } ?: Blue
    }
}
