package com.shlok.ezer.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class IdeaLibraryTest {
    @Test fun keyIsTheLocaleLanguage() {
        assertEquals("en", IdeaLibrary.languageKey(Locale.forLanguageTag("en-US")))
        assertEquals("ja", IdeaLibrary.languageKey(Locale.JAPAN))
        assertEquals("ug", IdeaLibrary.languageKey(Locale.forLanguageTag("ug-Latn")))
    }

    @Test fun legacyIndonesianCodeIsModernized() {
        assertEquals("id", IdeaLibrary.languageKey(Locale("in", "ID")))
        assertEquals("id", IdeaLibrary.languageKey(Locale.forLanguageTag("id-ID")))
    }
}
