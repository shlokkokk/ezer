package com.shlok.ezer.settings

import com.shlok.ezer.core.engine.phone.OperatingPace
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureFlagsAppPaceTest {
    private fun flags() = FeatureFlags(com.shlok.ezer.platform.MemoryPrefs())

    @Test fun seedsBuiltInCarefulAppsOnFirstRead() {
        val f = flags()
        val overrides = f.appPaceOverrides()
        val careful = GuideCatalog.loadBundled().carefulApps()
        assertTrue(careful.isNotEmpty())
        assertEquals(careful.associateWith { OperatingPace.HUMAN }, overrides)
        assertEquals(overrides, f.appPaceOverrides())
    }

    @Test fun keepsEditsAndEmptyMeansEmpty() {
        val f = flags()
        f.appPaceOverrides()
        f.setAppPaceOverrides(mapOf("com.xing" to OperatingPace.FAST))
        assertEquals(mapOf("com.xing" to OperatingPace.FAST), f.appPaceOverrides())
        f.setAppPaceOverrides(emptyMap())
        assertEquals(emptyMap<String, OperatingPace>(), f.appPaceOverrides())
    }

    @Test fun survivesOddPackageNamesAndUnknownPaces() {
        val f = flags()
        f.setAppPaceOverrides(mapOf("com.\"we\\ird\"" to OperatingPace.HUMAN))
        assertEquals(mapOf("com.\"we\\ird\"" to OperatingPace.HUMAN), f.appPaceOverrides())
        val prefs = com.shlok.ezer.platform.MemoryPrefs()
        prefs.edit().putString("app_pace_overrides", """{"com.a":"FAST","com.b":"quick"}""").commit()
        assertEquals(mapOf("com.a" to OperatingPace.FAST), FeatureFlags(prefs).appPaceOverrides())
    }

    
    @Test fun storedFormatIsSortedCompactJson() {
        val prefs = com.shlok.ezer.platform.MemoryPrefs()
        FeatureFlags(prefs).setAppPaceOverrides(mapOf("com.b" to OperatingPace.HUMAN, "com.a" to OperatingPace.FAST, "com.\"q\\" to OperatingPace.HUMAN))
        assertEquals("""{"com.\"q\\":"HUMAN","com.a":"FAST","com.b":"HUMAN"}""", prefs.getString("app_pace_overrides", null))
    }

    @Test fun corruptStoredJsonFallsBackToSeeding() {
        val prefs = com.shlok.ezer.platform.MemoryPrefs()
        prefs.edit().putString("app_pace_overrides", "{oops").commit()
        val overrides = FeatureFlags(prefs).appPaceOverrides()
        assertEquals(GuideCatalog.loadBundled().carefulApps().associateWith { OperatingPace.HUMAN }, overrides)
    }
}
