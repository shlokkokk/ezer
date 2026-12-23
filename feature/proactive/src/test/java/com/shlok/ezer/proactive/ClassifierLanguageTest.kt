package com.shlok.ezer.proactive

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class ClassifierLanguageTest {
    @Test
    fun namesTheLanguageInEnglish() {
        assertEquals("English", classifierLanguage(Locale.ENGLISH))
        assertEquals("Spanish", classifierLanguage(Locale.forLanguageTag("es")))
        assertEquals("Chinese", classifierLanguage(Locale.forLanguageTag("zh-Hant")))
    }

    @Test
    fun regionDoesNotChangeTheLanguage() {
        assertEquals("English", classifierLanguage(Locale.forLanguageTag("en-HK")))
        assertEquals("Portuguese", classifierLanguage(Locale.forLanguageTag("pt-BR")))
    }
}
