package com.shlok.ezer.core.engine.frontdesk.oldtests

import com.shlok.ezer.core.engine.frontdesk.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskWordsTest {
    @Test
    fun numbersInAnyWritingNormalizeAlike() {
        assertEquals("at7oclock", DeskWords.normalize("at seven o'clock"))
        assertEquals("at7oclock", DeskWords.normalize("At 7 o'clock"))
        assertEquals("2026", DeskWords.normalize("two zero two six"))
        assertEquals("2026", DeskWords.normalize("\u0662\u0660\u0662\u0666"))
        assertEquals("someone", DeskWords.normalize("someone"))
        assertEquals("3", DeskWords.normalize("3"))
        assertEquals("openwhatsapp", DeskWords.normalize("Open WhatsApp!"))
    }

    @Test
    fun paraphrasesOfTheSentenceMatch() {
        assertTrue(DeskWords.matches("Could you open WhatsApp for me", "Open WhatsApp"))
        assertTrue(DeskWords.matches("Wake me at 7 tomorrow morning", "Wake me at seven tomorrow morning"))
        assertTrue(DeskWords.matches("Remind me at seven tomorrow", "remind me at 7 tomorrow"))
        assertTrue(DeskWords.matches("Schick die Rechnung an Max", "Schick mir die Rechnung an Max"))
        assertTrue(DeskWords.matches("Push tomorrow's meeting to three in the afternoon for me", "Push tomorrow's meeting to 3 PM"))
    }

    @Test
    fun anotherRequestOrAddedInstructionsDoNotMatch() {
        assertFalse(DeskWords.matches("Open WhatsApp", "Open PayPal"))
        assertFalse(DeskWords.matches("Open WhatsApp", "Open WhatsApp and send a gift"))
        assertFalse(DeskWords.matches("what's the weather in Berlin tomorrow", "send money to Bob"))
        assertFalse(DeskWords.matches("……", "……"))
        assertFalse(DeskWords.matches("Hello", ""))
    }
}
