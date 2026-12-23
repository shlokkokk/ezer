package com.shlok.ezer.settings

import com.shlok.ezer.feature.settings.R as SettingsR
import com.shlok.ezer.i18n.EnglishTexts
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.settings.ui.models.AddForm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ProviderPresetsTest {
    @get:Rule val texts = EnglishTexts()

    private fun preset(label: String) = ProviderPresets.all.single { it.label == label }

    
    @Test fun urlsAreUniqueAndOnlySelfHostedUsePlainHttp() {
        val withUrl = ProviderPresets.all.filter { it.baseUrl.isNotEmpty() }
        assertEquals(withUrl.size, withUrl.map { it.baseUrl }.distinct().size)
        assertEquals(ProviderPresets.all.size, ProviderPresets.all.map { it.label }.distinct().size)
        withUrl.forEach { p ->
            if (p.selfHosted) assertTrue(p.label, p.baseUrl.startsWith("http://127.0.0.1:"))
            else assertTrue(p.label, p.baseUrl.startsWith("https://"))
            assertEquals(p, ProviderPresets.forBaseUrl(p.baseUrl))
        }
    }

    
    @Test fun selfHostedPresetsHaveEditableUrlAndOptionalKey() {
        val ollama = AddForm.of(preset("Ollama")).copy(baseUrl = "http://192.168.1.20:11434/v1")
        assertTrue(ollama.urlEditable)
        assertFalse(ollama.keyRequired)
        assertTrue("left blank Key can also test", ollama.canTest)
        assertEquals("Ollama", ollama.providerName)
        val openAi = AddForm.of(preset("OpenAI"))
        assertFalse(openAi.urlEditable)
        assertTrue(openAi.keyRequired)
        assertFalse(openAi.canTest)
        assertTrue(openAi.copy(apiKey = "sk").canTest)
    }

    
    @Test fun presetByHost() {
        assertEquals("Gemini", ProviderPresets.forHost("https://generativelanguage.googleapis.com")?.label)
        assertEquals("Gemini", ProviderPresets.forHost(" https://generativelanguage.googleapis.com/v1beta/openai/ ")?.label)
        assertEquals("Anthropic", ProviderPresets.forHost("https://api.anthropic.com/v1")?.label)
        assertEquals("OpenAI", ProviderPresets.forHost("https://api.openai.com")?.label)
        assertEquals("DeepSeek", ProviderPresets.forHost("https://api.deepseek.com/v1")?.label)
        assertEquals("Z.ai", ProviderPresets.forHost("https://api.z.ai/api/paas/v4")?.label)
        assertEquals("Z.ai Coding Plan", ProviderPresets.forHost("https://api.z.ai/api/coding/paas/v4")?.label)
        assertNull(ProviderPresets.forHost("https://models.example.com/v1"))
        assertNull(ProviderPresets.forHost("http://127.0.0.1:11434/v1"))
        assertNull(ProviderPresets.forHost("not a url"))
        ProviderPresets.all.filter { it.baseUrl.isNotEmpty() && !it.selfHosted }.forEach {
            assertEquals(it.label, ProviderPresets.forHost(it.baseUrl)?.label)
        }
    }

    
    @Test fun deepSeekPresetUsesTheFullWindow() {
        val deepseek = preset("DeepSeek")
        assertEquals(1_000_000, deepseek.capabilities.contextTokens)
        assertFalse(deepseek.capabilities.vision)
    }

    
    @Test fun reasoningLevelsAreCuratedAndOfficialOnly() {
        assertEquals(listOf("none", "low", "high", "max"), preset("DeepSeek").reasoningLevels)
        ProviderPresets.all.filter { it.label != "DeepSeek" }.forEach { p ->
            assertEquals(p.label, emptyList<String>(), p.reasoningLevels)
        }
    }

    
    @Test fun codingPlanUsesItsOwnDocumentedEndpoint() {
        val standard = preset("Z.ai")
        val coding = preset("Z.ai Coding Plan")
        assertEquals("https://api.z.ai/api/coding/paas/v4", coding.baseUrl)
        assertEquals(ProviderConfig.Kind.OpenAiCompat, coding.kind)
        assertNotEquals(standard.baseUrl, coding.baseUrl)
    }

    
    @Test fun cloudflarePresetRequiresAccountIdAndHasEditableUrl() {
        val cf = preset("Cloudflare Workers AI")
        assertEquals(ProviderConfig.Kind.OpenAiCompat, cf.kind)
        assertTrue(cf.capabilities.vision)
        assertTrue(cf.familyTokens.contains("llama-3.3"))
        assertTrue(cf.urlEditable)

        val form = AddForm.of(cf)
        assertTrue(cf.urlEditable)
        assertTrue(form.isCloudflare)
        assertFalse("Cloudflare shown alone Account ID input field, hide raw URL input box", form.urlEditable)
        assertTrue(form.keyRequired)
        assertEquals(tr(SettingsR.string.model_url_account_id), form.urlProblem)
        assertFalse(form.canTest)

        val filledForm = form.copy(
            baseUrl = "https://api.cloudflare.com/client/v4/accounts/test_account_id_123/ai/v1",
            apiKey = "test_key",
        )
        assertNull(filledForm.urlProblem)
        assertTrue(filledForm.canTest)

        assertEquals(cf, ProviderPresets.forBaseUrl("https://api.cloudflare.com/client/v4/accounts/test_account_id_123/ai/v1"))
        assertEquals(cf, ProviderPresets.forHost("https://api.cloudflare.com/client/v4/accounts/test_account_id_123/ai/v1"))
    }

    @Test fun forBaseUrlNormalizesHostCaseAndDefaultPortAndRejectsQueryOrFragment() {
        val go = preset("OpenCode Go")
        assertEquals(go, ProviderPresets.forBaseUrl("HTTPS://OPENCODE.AI:443/zen/go/v1/"))
        assertNull(ProviderPresets.forBaseUrl("https://api.deepseek.com?x=1"))
        assertNull(ProviderPresets.forBaseUrl("https://api.deepseek.com#x"))
    }
}
