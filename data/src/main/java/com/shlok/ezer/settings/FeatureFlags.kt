package com.shlok.ezer.settings

import android.content.Context
import android.content.SharedPreferences
import com.shlok.ezer.contracts.SkinSpec
import com.shlok.ezer.contracts.ThemeAccent
import com.shlok.ezer.contracts.ThemeMode
import com.shlok.ezer.core.engine.phone.OperatingPace
import com.shlok.ezer.core.engine.agent.loop.SpeedFlags
import com.shlok.ezer.core.run.PhonePause
import kotlinx.coroutines.flow.Flow

/**
 * Facade over the `"feature_flags"` [SharedPreferences] file, delegating to
 * [AppearancePrefs], [PhonePrefs], and [SpeedPrefs] on the same shared instance.
 */
class FeatureFlags(internal val prefs: SharedPreferences) {
    val appearance = AppearancePrefs(prefs)
    val phone = PhonePrefs(prefs)
    val speed = SpeedPrefs(prefs)

    fun splashSkip(): Boolean = appearance.splashSkip()
    fun setSplashSkip(on: Boolean) = appearance.setSplashSkip(on)

    fun speedFlags(): SpeedFlags = speed.speedFlags()
    fun setSpeed(flags: SpeedFlags) = speed.setSpeed(flags)

    fun operatingPace(): OperatingPace = phone.operatingPace()
    fun setOperatingPace(pace: OperatingPace) = phone.setOperatingPace(pace)
    fun appPaceOverrides(): Map<String, OperatingPace> = phone.appPaceOverrides()
    fun setAppPaceOverrides(overrides: Map<String, OperatingPace>) = phone.setAppPaceOverrides(overrides)

    fun themeMode(): ThemeMode = appearance.themeMode()
    fun themeModeChanges(): Flow<ThemeMode> = appearance.themeModeChanges()
    fun setThemeMode(mode: ThemeMode) = appearance.setThemeMode(mode)

    fun themeAccent(): ThemeAccent = appearance.themeAccent()
    fun themeAccentChanges(): Flow<ThemeAccent> = appearance.themeAccentChanges()
    fun setThemeAccent(accent: ThemeAccent) = appearance.setThemeAccent(accent)

    fun skin(): SkinSpec = appearance.skin()
    fun skinChanges(): Flow<SkinSpec> = appearance.skinChanges()
    fun setSkin(spec: SkinSpec) = appearance.setSkin(spec)

    fun homeTitles(): Boolean = appearance.homeTitles()
    fun homeTitlesChanges(): Flow<Boolean> = appearance.homeTitlesChanges()
    fun setHomeTitles(on: Boolean) = appearance.setHomeTitles(on)

    fun touchFeedback(): Boolean = appearance.touchFeedback()
    fun touchFeedbackChanges(): Flow<Boolean> = appearance.touchFeedbackChanges()
    fun setTouchFeedback(on: Boolean) = appearance.setTouchFeedback(on)

    fun logoVersion(): Long = appearance.logoVersion()
    fun logoVersionChanges(): Flow<Long> = appearance.logoVersionChanges()
    fun setLogoVersion(version: Long) = appearance.setLogoVersion(version)

    fun proactive(): Boolean = phone.proactive()
    fun setProactive(on: Boolean) = phone.setProactive(on)
    fun proactiveChanges(): Flow<Boolean> = phone.proactiveChanges()

    fun persona(): Boolean = phone.persona()
    fun setPersona(on: Boolean) = phone.setPersona(on)

    fun phonePause(): PhonePause? = phone.phonePause()
    fun setPhonePause(pause: PhonePause?) = phone.setPhonePause(pause)
    fun phonePauseChanges(): Flow<PhonePause?> = phone.phonePauseChanges()

    /** Ids of the settings last opened from the search in the settings, the newest first. */
    fun settingsFound(): List<String> = prefs.getString(SETTINGS_FOUND, null)?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
    fun addSettingFound(id: String) =
        prefs.edit().putString(SETTINGS_FOUND, (listOf(id) + settingsFound().filter { it != id }).take(MAX_FOUND).joinToString(",")).apply()

    companion object {
        private const val SETTINGS_FOUND = "settings_found"
        private const val MAX_FOUND = 8

        const val PREFS = "feature_flags"

        fun sharedPrefs(context: Context): SharedPreferences =
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        fun get(context: Context) = FeatureFlags(sharedPrefs(context))
    }
}
