package com.shlok.ezer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shlok.ezer.capsule.CapsuleDock
import com.shlok.ezer.capsule.CapsuleStyle
import com.shlok.ezer.capsule.DockSide
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.contracts.ThemeAccent
import com.shlok.ezer.contracts.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device instrumentation check that saved preference keys for theme and capsule position
 * round-trip through Android's real SharedPreferences across upgrades.
 */
@RunWith(AndroidJUnit4::class)
class UpgradeCompatibilityDeviceTest {
    @Test
    fun savedThemeAndCapsulePrefsRoundTripOnDevice() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefsName = "upgrade_compat_test_${System.currentTimeMillis()}"
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        try {
            prefs.edit()
                .putString("theme_mode", "Dark")
                .putString("theme_accent", "Teal")
                .putString("capsule_style", "DynamicIsland")
                .putString("capsule_side", "Left")
                .putFloat("capsule_height", 0.35f)
                .putFloat("capsule_card_height", 0.42f)
                .commit()

            val flags = FeatureFlags(prefs)
            val capsule = com.shlok.ezer.capsule.CapsulePrefs(prefs)
            assertEquals(ThemeMode.Dark, flags.themeMode())
            assertEquals(ThemeAccent.Teal, flags.themeAccent())
            assertEquals(CapsuleStyle.DynamicIsland, capsule.capsuleStyle())
            assertEquals(CapsuleDock(DockSide.Left, 0.35f), capsule.capsuleDock())
            assertEquals(0.42f, capsule.capsuleCardFraction(), 0.0001f)
        } finally {
            context.deleteSharedPreferences(prefsName)
        }
    }
}
