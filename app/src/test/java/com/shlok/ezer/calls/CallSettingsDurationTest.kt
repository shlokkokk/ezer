package com.shlok.ezer.calls

import com.shlok.ezer.settings.FeatureFlagsCapsuleTest.MemoryPrefs
import org.junit.Assert.assertEquals
import org.junit.Test

class CallSettingsDurationTest {
    @Test fun durationIsAlwaysTheDefault() {
        for (stored in listOf(0, 5, 120, 9_999)) {
            val prefs = MemoryPrefs()
            prefs.edit().putInt("max_seconds", stored).commit()
            assertEquals(CallPolicy.DEFAULT_SECONDS, CallSettings(prefs).state.value.maxCallSeconds)
        }
    }

    
    @Test fun audioCheckFailureSurvivesReloadUntilCleared() {
        val prefs = MemoryPrefs()
        val settings = CallSettings(prefs)
        settings.save(settings.state.value.copy(audioCheckFailed = true))
        assertEquals(true, CallSettings(prefs).state.value.audioCheckFailed)
        settings.save(settings.state.value.copy(audioMode = CallAudioMode.REDIRECT, audioCheckFailed = false))
        assertEquals(false, CallSettings(prefs).state.value.audioCheckFailed)
    }
}
