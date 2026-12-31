package com.shlok.ezer.cap.phone.setup

import android.content.res.Configuration
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Checked on Android's own texts, which come in every language here. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsLabelsTest {
    private fun labels(language: String, wanted: Set<String>, english: Boolean = true): SettingsLabels {
        val app = RuntimeEnvironment.getApplication()
        fun of(locale: Locale) = app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(locale) }).resources
        return SettingsLabels(of(Locale.forLanguageTag(language)), if (english) of(Locale.US) else null, "android", wanted)
    }

    @Test fun anEnglishLabelIsReadInThePhonesLanguage() {
        val wanted = setOf("Airplane mode", "Select all")
        assertTrue("Flugmodus" in labels("de", wanted).meaning(setOf("airplane MODE")))
        assertTrue("全選択" in labels("ja", wanted).meaning(setOf("Select all")) || "すべて選択" in labels("ja", wanted).meaning(setOf("Select all")))
        assertTrue(labels("hi", wanted).meaning(setOf("Select all")).single() != "Select all")
    }

    @Test fun whatIsNotThereStaysUnknown() {
        val german = labels("de", setOf("Wireless debugging of nothing"))
        assertEquals(emptySet<String>(), german.meaning(setOf("Wireless debugging of nothing", "Never asked for")))
        assertEquals(emptySet<String>(), german.named("no_such_text"))
        assertEquals(setOf("Abbrechen"), german.named("cancel"))
    }

    @Test fun anEnglishPhoneNeedsNoSearch() {
        assertEquals(emptySet<String>(), labels("en-US", setOf("Select all"), english = false).meaning(setOf("Select all")))
    }
}
