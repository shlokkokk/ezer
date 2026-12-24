package com.shlok.ezer.settings.ui.models

import com.shlok.ezer.core.model.ListFailure
import com.shlok.ezer.core.model.ModelListResult
import com.shlok.ezer.i18n.EnglishTexts
import com.shlok.ezer.i18n.ResFileTexts
import com.shlok.ezer.i18n.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

class ModelsCopyListFailureTest {
    @get:Rule val english = EnglishTexts()

    private val cjk = Regex("[\\u4e00-\\u9fff]")

    @Test fun everyFailureIsWordedInTheInterfaceLanguage() {
        val en = ResFileTexts.english
        assertEquals("The API key is invalid or lacks permission", ModelsCopy.listFailure(ModelListResult.Failed(ListFailure.Auth)))
        assertEquals(en.strings.getValue("model_url_scheme"), ModelsCopy.listFailure(ModelListResult.Failed(ListFailure.BadUrl)))
        assertEquals(en.strings.getValue("model_key_illegal_chars"), ModelsCopy.listFailure(ModelListResult.Failed(ListFailure.IllegalKey)))
        assertEquals(en.strings.getValue("net_proxy_auth_failed"), ModelsCopy.listFailure(ModelListResult.Failed(ListFailure.ProxyAuth)))
        for (reason in ListFailure.entries) {
            val text = ModelsCopy.listFailure(ModelListResult.Failed(reason))
            assertFalse(reason.name, cjk.containsMatchIn(text))
        }
    }

    @Test fun detailFollowsTheReason() {
        assertEquals("The API key is invalid or lacks permission(401)", ModelsCopy.listFailure(ModelListResult.Failed(ListFailure.Auth, "401")))
        assertEquals("Too many requests. Try again later", ModelsCopy.listFailure(ModelListResult.Failed(ListFailure.RateLimited, "")))
    }

    
    @Test fun englishKeepsTheCoreWording() {
        withTexts(ResFileTexts.english) {
            for (reason in listOf(ListFailure.Auth, ListFailure.Quota, ListFailure.RateLimited, ListFailure.Network,
                ListFailure.NotSupported, ListFailure.Server, ListFailure.BadResponse)) {
                assertEquals(reason.name, reason.text, ModelsCopy.listFailure(ModelListResult.Failed(reason)))
            }
            assertEquals(ListFailure.Quota.text + "(402)", ModelsCopy.listFailure(ModelListResult.Failed(ListFailure.Quota, "402")))
        }
    }

    
    @Test fun everyLanguagePackIsFreeOfChineseLeftovers() {
        for ((folder, locale) in ResFileTexts.languages.filter { (_, locale) -> locale.language !in setOf("zh", "ja") }) {
            withTexts(ResFileTexts(folder, locale)) {
                for (reason in ListFailure.entries) {
                    val text = ModelsCopy.listFailure(ModelListResult.Failed(reason))
                    assertFalse("$folder/${reason.name}: $text", text.isBlank() || cjk.containsMatchIn(text))
                }
            }
        }
    }

    private fun withTexts(texts: ResFileTexts, block: () -> Unit) {
        val previous = UiText.source
        UiText.source = texts
        try {
            block()
        } finally {
            UiText.source = previous
        }
    }
}
