package com.shlok.ezer.settings.ui.models

import com.shlok.ezer.core.model.ListFailure
import com.shlok.ezer.core.model.ModelListResult
import com.shlok.ezer.strings.EnglishStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings

class ModelsCopyListFailureTest {
    @get:Rule val english = EnglishStrings()

    private val cjk = Regex("[\\u4e00-\\u9fff]")

    @Test fun everyFailureIsWordedInTheInterfaceLanguage() {
        assertEquals("The API key is invalid or lacks permission", ModelsCopy.listFailure(ModelListResult.Failed(ListFailure.Auth)))
        assertEquals(S.settings.modelUrlScheme, ModelsCopy.listFailure(ModelListResult.Failed(ListFailure.BadUrl)))
        assertEquals(S.settings.modelKeyIllegalChars, ModelsCopy.listFailure(ModelListResult.Failed(ListFailure.IllegalKey)))
        assertEquals(S.settings.netProxyAuthFailed, ModelsCopy.listFailure(ModelListResult.Failed(ListFailure.ProxyAuth)))
        for (reason in ListFailure.entries) {
            val text = ModelsCopy.listFailure(ModelListResult.Failed(reason))
            assertFalse("${reason.name}: $text", text.isBlank() || cjk.containsMatchIn(text))
        }
    }

    @Test fun detailFollowsTheReason() {
        assertEquals("The API key is invalid or lacks permission(401)", ModelsCopy.listFailure(ModelListResult.Failed(ListFailure.Auth, "401")))
        assertEquals("Too many requests. Try again later", ModelsCopy.listFailure(ModelListResult.Failed(ListFailure.RateLimited, "")))
    }

    
    @Test fun englishKeepsTheCoreWording() {
        for (reason in listOf(ListFailure.Auth, ListFailure.Quota, ListFailure.RateLimited, ListFailure.Network,
            ListFailure.NotSupported, ListFailure.Server, ListFailure.BadResponse)) {
            assertEquals(reason.name, reason.text, ModelsCopy.listFailure(ModelListResult.Failed(reason)))
        }
        assertEquals(ListFailure.Quota.text + "(402)", ModelsCopy.listFailure(ModelListResult.Failed(ListFailure.Quota, "402")))
    }
}
