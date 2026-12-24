package com.shlok.ezer.settings

import android.content.Context
import android.content.SharedPreferences
import com.shlok.ezer.contracts.SkinBlur
import com.shlok.ezer.contracts.SkinSpec
import com.shlok.ezer.contracts.ThemeAccent
import com.shlok.ezer.contracts.ThemeMode
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

class AppearancePrefs(private val prefs: SharedPreferences) {
    fun splashSkip(): Boolean = prefs.getBoolean(SPLASH_SKIP, true)

    fun setSplashSkip(on: Boolean) {
        prefs.edit().putBoolean(SPLASH_SKIP, on).apply()
    }

    fun themeMode(): ThemeMode = ThemeMode.parse(prefs.getString(THEME_MODE, null))

    fun themeModeChanges(): Flow<ThemeMode> = prefs.changesFlow(setOf(THEME_MODE), ::themeMode)

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(THEME_MODE, mode.name).commit()
    }

    fun themeAccent(): ThemeAccent = ThemeAccent.parse(prefs.getString(THEME_ACCENT, null))

    fun themeAccentChanges(): Flow<ThemeAccent> = prefs.changesFlow(setOf(THEME_ACCENT), ::themeAccent)

    fun setThemeAccent(accent: ThemeAccent) {
        prefs.edit().putString(THEME_ACCENT, accent.name).commit()
    }

    fun skin(): SkinSpec = SkinSpec(
        version = prefs.getLong(SKIN_VERSION, 0L),
        scrim = prefs.getInt(SKIN_SCRIM, SkinSpec.DEFAULT_SCRIM).coerceIn(SkinSpec.MIN_SCRIM, SkinSpec.MAX_SCRIM),
        blur = SkinBlur.parse(prefs.getString(SKIN_BLUR, null)),
        focus = prefs.getFloat(SKIN_FOCUS, 0f).coerceIn(-1f, 1f),
        accentFromImage = prefs.getBoolean(SKIN_ACCENT_FOLLOW, true),
        hue = if (prefs.contains(SKIN_HUE)) prefs.getFloat(SKIN_HUE, 0f) else null,
    )

    fun skinChanges(): Flow<SkinSpec> = prefs.changesFlow(SKIN_KEYS, ::skin)

    fun setSkin(spec: SkinSpec) {
        prefs.edit()
            .putLong(SKIN_VERSION, spec.version)
            .putInt(SKIN_SCRIM, spec.scrim.coerceIn(SkinSpec.MIN_SCRIM, SkinSpec.MAX_SCRIM))
            .putString(SKIN_BLUR, spec.blur.name)
            .putFloat(SKIN_FOCUS, spec.focus.coerceIn(-1f, 1f))
            .putBoolean(SKIN_ACCENT_FOLLOW, spec.accentFromImage)
            .also { e -> spec.hue.let { hue -> if (hue == null) e.remove(SKIN_HUE) else e.putFloat(SKIN_HUE, hue) } }
            .commit()
    }

    /** Titles of chats on the home screen, where others can read them too. */
    fun homeTitles(): Boolean = prefs.getBoolean(HOME_TITLES, false)

    fun homeTitlesChanges(): Flow<Boolean> = prefs.changesFlow(setOf(HOME_TITLES), ::homeTitles)

    fun setHomeTitles(on: Boolean) {
        prefs.edit().putBoolean(HOME_TITLES, on).apply()
    }

    /** Short vibrations when a switch flips or something is moved. Android's own setting still comes first. */
    fun touchFeedback(): Boolean = prefs.getBoolean(TOUCH_FEEDBACK, true)

    fun touchFeedbackChanges(): Flow<Boolean> = prefs.changesFlow(setOf(TOUCH_FEEDBACK), ::touchFeedback)

    fun setTouchFeedback(on: Boolean) {
        prefs.edit().putBoolean(TOUCH_FEEDBACK, on).apply()
    }

    fun logoVersion(): Long = prefs.getLong(LOGO_VERSION, 0L)

    fun logoVersionChanges(): Flow<Long> = prefs.changesFlow(setOf(LOGO_VERSION), ::logoVersion)

    fun setLogoVersion(version: Long) {
        prefs.edit().putLong(LOGO_VERSION, version).commit()
    }

    companion object {
        private const val SPLASH_SKIP = "splash_skip"
        private const val THEME_MODE = "theme_mode"
        private const val THEME_ACCENT = "theme_accent"
        private const val SKIN_VERSION = "skin_version"
        private const val SKIN_SCRIM = "skin_scrim"
        private const val SKIN_BLUR = "skin_blur"
        private const val SKIN_FOCUS = "skin_focus"
        private const val SKIN_ACCENT_FOLLOW = "skin_accent_follow"
        private const val SKIN_HUE = "skin_hue"
        private const val TOUCH_FEEDBACK = "touch_feedback"
        private const val HOME_TITLES = "home_titles"
        private const val LOGO_VERSION = "logo_version"
        private val SKIN_KEYS = setOf(SKIN_VERSION, SKIN_SCRIM, SKIN_BLUR, SKIN_FOCUS, SKIN_ACCENT_FOLLOW, SKIN_HUE)

        fun get(context: Context) = AppearancePrefs(FeatureFlags.sharedPrefs(context))
    }
}

internal fun <T> SharedPreferences.changesFlow(keys: Set<String>, read: () -> T): Flow<T> = callbackFlow {
    val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key in keys) trySend(read())
    }
    registerOnSharedPreferenceChangeListener(listener)
    send(read())
    awaitClose { unregisterOnSharedPreferenceChangeListener(listener) }
}.distinctUntilChanged()
