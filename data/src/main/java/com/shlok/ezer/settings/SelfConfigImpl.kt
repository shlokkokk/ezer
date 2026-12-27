package com.shlok.ezer.settings

import com.shlok.ezer.contracts.CapsuleModeAccess
import com.shlok.ezer.core.cap.phone.OperatingPace
import com.shlok.ezer.core.engine.self.SelfConfig
import com.shlok.ezer.contracts.ThemeAccent
import com.shlok.ezer.contracts.ThemeMode

class SelfConfigImpl(
    private val flags: FeatureFlags,
    private val capsule: CapsuleModeAccess,
) : SelfConfig {
    override fun options(): List<SelfConfig.Option> = listOf(
        SelfConfig.Option(KEY_PACE, "Operating pace", flags.operatingPace().name.lowercase(), listOf("fast", "standard", "human")),
        SelfConfig.Option(KEY_THEME, "Appearance", flags.themeMode().name.lowercase(), listOf("system", "light", "dark")),
        SelfConfig.Option(KEY_ACCENT, "Accent color", flags.themeAccent().name.lowercase(), ACCENTS),
        SelfConfig.Option(KEY_CAPSULE, "Floating capsule", capsule.currentModeName(), listOf("off", "duringtasks", "always")),
    )

    override fun set(key: String, value: String): String? {
        val v = value.trim().lowercase()
        return when (key) {
            KEY_PACE -> {
                val pace = OperatingPace.entries.firstOrNull { it.name.equals(v, true) }
                    ?: return "operating pace is one of fast, standard, human"
                flags.setOperatingPace(pace)
                null
            }
            KEY_THEME -> {
                val mode = ThemeMode.entries.firstOrNull { it.name.equals(v, true) }
                    ?: return "appearance is one of system, light, dark"
                flags.setThemeMode(mode)
                null
            }
            KEY_ACCENT -> {
                val accent = ThemeAccent.entries.firstOrNull { it.name.equals(v, true) }
                    ?: return "accent color is one of ${ACCENTS.joinToString(", ")}"
                flags.setThemeAccent(accent)
                null
            }
            KEY_CAPSULE -> capsule.setModeByName(v)
            else -> "there is no such setting"
        }
    }

    private companion object {
        const val KEY_PACE = "operating_pace"
        const val KEY_THEME = "appearance"
        const val KEY_ACCENT = "accent_color"
        val ACCENTS = ThemeAccent.entries.map { it.name.lowercase() }
        const val KEY_CAPSULE = "capsule"
    }
}
