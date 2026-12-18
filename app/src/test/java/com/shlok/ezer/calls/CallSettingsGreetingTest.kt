package com.shlok.ezer.calls

import com.shlok.ezer.settings.FeatureFlagsCapsuleTest.MemoryPrefs
import org.junit.Assert.assertEquals
import org.junit.Test

class CallSettingsGreetingTest {
    @Test fun customAndExplicitlyEmptyGreetingsSurviveReopeningSettings() {
        val prefs = MemoryPrefs()
        val settings = CallSettings(prefs)
        assertEquals(CallPolicy.DEFAULT_GREETING, settings.state.value.greeting)

        settings.save(settings.state.value.copy(greeting = "hello", systemPrompt = "hello"))
        assertEquals("hello", prefs.getString("greeting", null))
        val reopened = CallSettings(prefs)
        assertEquals("hello", reopened.state.value.greeting)
        assertEquals("hello", reopened.state.value.systemPrompt)

        reopened.save(reopened.state.value.copy(greeting = ""))
        assertEquals("", prefs.getString("greeting", null))
        val cleared = CallSettings(prefs).state.value
        assertEquals("", cleared.greeting)
        assertEquals("hello", cleared.systemPrompt)
    }
}
