package com.shlok.ezer.settings

import com.shlok.ezer.core.engine.agent.loop.SpeedFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureFlagsSpeedTest {
    private val promoted = SpeedFlags(inlineScreen = true, batchSteps = true, replay = true, lightSteps = true, adaptiveVision = true, tablesAtBirth = true)

    @Test fun freshInstallTurnsOnPromotedSpeedups() {
        assertEquals(promoted, FeatureFlags(com.shlok.ezer.platform.MemoryPrefs()).speedFlags())
    }

    @Test fun promotedSpeedupsTurnBackOnOnceAndDeepLinksStayAsTheyWere() {
        val prefs = com.shlok.ezer.platform.MemoryPrefs()
        prefs.edit().putString("speed_flags", "deepLinks,inlineScreen")
            .putBoolean("speed_defaults_applied_v2", true).putBoolean("speed_defaults_applied_v3", true)
            .putBoolean("speed_defaults_applied_v4", true).putBoolean("speed_defaults_applied_v5", true).commit()
        val flags = FeatureFlags(prefs)
        assertEquals(promoted.copy(deepLinks = true), flags.speedFlags())
        flags.setSpeed(flags.speedFlags().copy(replay = false))
        assertFalse(FeatureFlags(prefs).speedFlags().replay)
        assertTrue(FeatureFlags(prefs).speedFlags().batchSteps)
    }
}
