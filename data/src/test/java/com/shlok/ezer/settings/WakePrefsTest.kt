package com.shlok.ezer.settings

import com.shlok.ezer.core.voice.WakeWhen
import com.shlok.ezer.platform.MemoryPrefs
import com.shlok.ezer.strings.APP_NAME
import com.shlok.ezer.strings.Strings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakePrefsTest {
    private val store = MemoryPrefs()
    private val prefs = WakePrefs(store)

    @After fun back() = Strings.call(APP_NAME)

    @Test fun itIsOffUntilTheUserTurnsItOn() {
        assertEquals(WakeWhen.Off, prefs.choice())
        store.edit().putString("wake_when", "whatever").commit()
        assertEquals(WakeWhen.Off, prefs.choice())
        prefs.setChoice(WakeWhen.Charging)
        assertEquals(WakeWhen.Charging, WakePrefs(store).choice())
    }

    @Test fun thePhraseFollowsTheNameUntilTheUserPicksWords() {
        assertEquals("Hey Ezer", prefs.phrase())
        Strings.call("Nova")
        assertEquals("Hey Nova", prefs.phrase())
        prefs.setPhrase(" Okay Jarvis ")
        Strings.call("Luna")
        assertEquals("Okay Jarvis", prefs.phrase())
        prefs.setPhrase(null)
        assertEquals("Hey Luna", prefs.phrase())
        assertNull(prefs.ownPhrase())
        Strings.call("Nova 🦊")
        assertEquals("Hey Nova", prefs.phrase())
        Strings.call("🦊")
        assertEquals("a name that cannot be heard", "Hey Ezer", prefs.phrase())
    }

    @Test fun theYesToUnlockCountsForOneScreenLock() {
        prefs.setMayUnlock("pin-1")
        assertFalse("only together with the first switch", prefs.mayUnlock("pin-1"))
        prefs.setWhileLocked(true)
        prefs.setMayUnlock("pin-1")
        assertTrue(prefs.mayUnlock("pin-1"))
        assertFalse("another PIN", prefs.mayUnlock("pin-2"))
        assertFalse("no PIN saved", prefs.mayUnlock(null))
        prefs.setWhileLocked(false)
        prefs.setWhileLocked(true)
        assertFalse("off and on again asks again", prefs.mayUnlock("pin-1"))
    }

    @Test fun whatWasLearnedBelongsToOnePhrase() {
        prefs.teach("▁HE Y ▁AS ▁HER")
        prefs.teach("▁HE Y ▁AS ▁HER")
        assertEquals(listOf("▁HE Y ▁AS ▁HER"), prefs.taught())
        assertTrue("▁HE Y ▁AS ▁HER" in prefs.lines().lines())
        prefs.setPhrase("Okay Jarvis")
        assertEquals(emptyList<String>(), prefs.taught())
        repeat(9) { prefs.teach("▁HE Y ▁E Z ER${"S".repeat(it)}") }
        assertEquals(5, prefs.taught().size)
    }
}
