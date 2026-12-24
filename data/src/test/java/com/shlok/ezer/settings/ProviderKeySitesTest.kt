package com.shlok.ezer.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProviderKeySitesTest {

    @Test
    fun `known providers give the official one by host name Key signup page`() {
        assertEquals("https://platform.deepseek.com/api_keys", ProviderKeySites.forBaseUrl("https://api.deepseek.com"))
        assertEquals("https://platform.openai.com/api-keys", ProviderKeySites.forBaseUrl("https://api.openai.com/v1"))
        assertEquals("https://aistudio.google.com/app/apikey", ProviderKeySites.forBaseUrl("https://generativelanguage.googleapis.com"))
        assertEquals("https://console.anthropic.com/settings/keys", ProviderKeySites.forBaseUrl("https://api.anthropic.com"))
        assertEquals("https://console.groq.com/keys", ProviderKeySites.forBaseUrl("https://api.groq.com/openai/v1"))
    }

    @Test
    fun `same host with a different path is also recognized`() {
        assertEquals("https://platform.deepseek.com/api_keys", ProviderKeySites.forBaseUrl("https://api.deepseek.com/v1"))
        assertEquals("https://z.ai/manage-apikey/apikey-list", ProviderKeySites.forBaseUrl("https://api.z.ai/api/paas/v4"))
        assertEquals("https://z.ai/manage-apikey/apikey-list", ProviderKeySites.forBaseUrl("https://api.z.ai/api/coding/paas/v4/"))
    }

    @Test
    fun `unrecognized addresses get no link`() {
        assertNull(ProviderKeySites.forBaseUrl("https://llm.example.com/v1"))
        assertNull(ProviderKeySites.forBaseUrl("http://127.0.0.1:11434/v1"))
        assertNull(ProviderKeySites.forBaseUrl(""))
        assertNull(ProviderKeySites.forBaseUrl("not a url"))
    }

    @Test
    fun `every cloud provider preset recognizes its signup page`() {
        val unmapped = setOf("OpenCode Go")
        val missing = ProviderPresets.all
            .filter { !it.selfHosted && it.baseUrl.isNotEmpty() }
            .filter { it.label !in unmapped }
            .filter { ProviderKeySites.forBaseUrl(it.baseUrl) == null }
            .map { it.label }
        assertEquals("these presets lack an official Key signup page mapping: $missing", emptyList<String>(), missing)
    }
}
