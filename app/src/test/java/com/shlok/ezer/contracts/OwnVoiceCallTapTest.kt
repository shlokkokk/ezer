package com.shlok.ezer.contracts

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnVoiceCallTapTest {
    @Test fun aPassWorksExactlyOnce() {
        val pass = OwnVoiceCallTap.newPass()
        assertTrue(OwnVoiceCallTap.use(pass))
        assertFalse(OwnVoiceCallTap.use(pass))
    }

    @Test fun anotherAppCannotStartACall() {
        val pass = OwnVoiceCallTap.newPass()
        assertFalse(OwnVoiceCallTap.use(null))
        assertFalse(OwnVoiceCallTap.use(""))
        assertFalse(OwnVoiceCallTap.use("guess"))
        assertTrue("a wrong pass does not block the button", OwnVoiceCallTap.use(pass))
    }

    @Test fun onlyTheNewestTapCounts() {
        val old = OwnVoiceCallTap.newPass()
        val new = OwnVoiceCallTap.newPass()
        assertNotEquals(old, new)
        assertFalse(OwnVoiceCallTap.use(old))
        assertTrue(OwnVoiceCallTap.use(new))
    }
}
