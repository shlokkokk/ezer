package com.shlok.ezer.settings

import com.shlok.ezer.core.voice.VoicePrint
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
        val voice = checkNotNull(VoicePrint.read("2 0.4 " + java.util.Base64.getEncoder().encodeToString(ByteArray(192) { it.toByte() })))
        store.edit().putString("wake_taught", "Hey Ezer\n▁HE Y ▁AS ▁HER").commit()
        assertNull("letters of an older version are no voice", prefs.voice())
        prefs.setVoice(voice)
        assertEquals(voice, WakePrefs(store).voice())
        assertEquals(voice, prefs.saved().voice)
        assertFalse(store.contains("wake_taught"))
        prefs.setPhrase("Okay Jarvis")
        assertNull(prefs.voice())
        prefs.setPhrase(null)
        assertEquals("back to the first words", voice, prefs.voice())
        store.edit().putString("wake_voice", "Hey Ezer\nbroken").commit()
        assertNull(prefs.voice())
    }

    @Test fun theHintAboutAShortPhraseStaysAwayForThatPhraseOnly() {
        prefs.setPhrase("Jarvis")
        assertFalse(prefs.shortIsFine())
        prefs.setShortIsFine()
        assertTrue(prefs.saved().shortIsFine)
        prefs.setPhrase("Nova")
        assertFalse(prefs.shortIsFine())
    }
}
