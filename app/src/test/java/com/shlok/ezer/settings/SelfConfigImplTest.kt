package com.shlok.ezer.settings

import com.shlok.ezer.capsule.CapsuleMode
import com.shlok.ezer.capsule.CapsulePrefs
import com.shlok.ezer.core.cap.phone.OperatingPace
import com.shlok.ezer.contracts.ThemeAccent
import com.shlok.ezer.contracts.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfConfigImplTest {
    private fun flags() = FeatureFlags(com.shlok.ezer.platform.MemoryPrefs())
    private fun config(f: FeatureFlags = flags()) = SelfConfigImpl(f, CapsulePrefs(SettingsStoreForTest.prefs(f)))

    @Test fun offersOnlyPreferencesAvailableToday() {
        val keys = config().options().map { it.key }.toSet()
        assertEquals(setOf("operating_pace", "appearance", "accent_color", "capsule"), keys)
    }

    @Test fun modelsKeysAndAnythingThatDeletesDataAreNotOffered() {
        val keys = config().options().map { it.key }
        assertTrue(keys.none { k -> listOf("model", "key", "delete", "reset", "clear").any { it in k } })
        assertTrue("container_network" !in keys)
    }

    @Test fun changingAPreferenceTakesEffect() {
        val f = flags()
        val s = config(f)
        assertNull(s.set("operating_pace", "fast"))
        assertEquals(OperatingPace.FAST, f.operatingPace())
        assertNull(s.set("appearance", "dark"))
        assertEquals(ThemeMode.Dark, f.themeMode())
        assertNull(s.set("accent_color", "Purple"))
        assertEquals(ThemeAccent.Purple, f.themeAccent())
        assertNull(s.set("capsule", "off"))
        assertEquals(CapsuleMode.Off, CapsulePrefs(SettingsStoreForTest.prefs(f)).capsuleMode())
    }

    @Test fun badValuesAndUnknownKeysAreReported() {
        val s = config()
        assertNotNull(s.set("operating_pace", "turbo"))
        assertNotNull(s.set("appearance", "sepia"))
        assertNotNull(s.set("accent_color", "green"))
        assertEquals("there is no such setting", s.set("mute_apps", "off"))
        assertEquals("there is no such setting", s.set("keep_screen_on", "off"))
        assertEquals("there is no such setting", s.set("api_key", "sk-123"))
        assertEquals("there is no such setting", s.set("container_network", "on"))
    }
}
