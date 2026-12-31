package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.context.SystemPrompt
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemPromptLanguageTest {

    @Test
    fun testLanguageDirectiveEnglish() {
        val directive = SystemPrompt.languageDirective("en")
        assertTrue(directive.contains("Communication & Reasoning Language"))
        assertTrue(directive.contains("formulate all progress notes, tool call reasons, and final replies in English"))
    }

    @Test
    fun testLanguageDirectiveJapanese() {
        val directive = SystemPrompt.languageDirective("ja")
        assertTrue(directive.contains("final replies in Japanese"))
    }

    @Test
    fun testLanguageDirectiveSystemOrEmpty() {
        val dirNull = SystemPrompt.languageDirective(null)
        val dirBlank = SystemPrompt.languageDirective("  ")
        val dirSystem = SystemPrompt.languageDirective("system")
        assertTrue(dirNull.contains("Always mirror the language of the user's prompt"))
        assertTrue(dirBlank.contains("Always mirror the language of the user's prompt"))
        assertTrue(dirSystem.contains("Always mirror the language of the user's prompt"))
    }

    @Test
    fun everyLanguageIsNamedAndWhatIsNoLanguageMirrorsThePrompt() {
        val expected = mapOf(
            "en" to "final replies in English",
            "ja" to "final replies in Japanese",
            "ko" to "한국어",
            "es" to "español",
            "pt" to "português",
            "ru" to "русском",
            "ar" to "العربية",
            "fa" to "فارسی",
            "ug" to "ئۇيغۇرچە (ئەرەب يېزىقىدا)",
            "ug-Latn" to "Uyghur Latin Yëziqi (ULY)",
            "id" to "bahasa Indonesia",
            "tr" to "Türkçe",
            "vi" to "final replies in Vietnamese",
            "hi-IN" to "final replies in Hindi",
            "zh" to "final replies in Chinese",
        )
        for ((tag, text) in expected) assertTrue(tag, SystemPrompt.languageDirective(tag).contains(text))
        for (tag in listOf("und", "not-a-language", "")) {
            assertTrue(tag, SystemPrompt.languageDirective(tag).contains("Always mirror the language of the user's prompt"))
        }
    }

    @Test
    fun testWithLanguageAppendsToPrompt() {
        val base = "You are Ezer."
        val withEn = SystemPrompt.withLanguage(base, "en")
        assertTrue(withEn.startsWith("You are Ezer."))
        assertTrue(withEn.contains("Communication & Reasoning Language"))
    }
}
