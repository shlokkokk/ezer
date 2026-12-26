package com.shlok.ezer.settings

import android.content.Context
import android.content.SharedPreferences
import com.shlok.ezer.core.engine.search.DeepSeekSearch
import com.shlok.ezer.core.engine.search.DirectFetch
import com.shlok.ezer.core.engine.search.ExaSearch
import com.shlok.ezer.core.engine.search.FallbackFetch
import com.shlok.ezer.core.engine.search.JinaSearch
import com.shlok.ezer.core.engine.search.OllamaFetch
import com.shlok.ezer.core.engine.search.OllamaSearch
import com.shlok.ezer.core.engine.search.SearxngSearch
import com.shlok.ezer.core.engine.search.YouSearch
import com.shlok.ezer.core.search.WebFetch
import com.shlok.ezer.core.search.WebSearch
import com.shlok.ezer.core.search.WebSearchProvider
import okhttp3.OkHttpClient
import java.util.Base64

data class WebSearchEntry(val endpoint: String = "", val apiKey: String = "")

/** Whether Google Search grounding is available for the current main model. */
data class GroundingStatus(
    val available: Boolean = false,
    val providerName: String? = null,
)

data class WebSearchConfig(
    val enabled: Boolean = false,
    val provider: WebSearchProvider = WebSearchProvider.You,
    val entries: Map<WebSearchProvider, WebSearchEntry> = emptyMap(),
    val grounding: GroundingStatus = GroundingStatus(),
) {
    val current: WebSearchEntry get() = entries[provider] ?: WebSearchEntry()

    /** What still has to be filled in before search can run. Turning it off never needs anything. */
    val problem: WebSearchProvider.Problem?
        get() = if (enabled) provider.problem(current.endpoint, current.apiKey, grounding.available) else null
}

class WebSearchSettings(
    private val prefs: SharedPreferences,
    private val cipher: KeyCipher = KeystoreKeyCipher("ezer-web-search-key"),
    private val groundingStatus: () -> GroundingStatus = { GroundingStatus() },
    private val googleSearch: () -> WebSearch? = { null },
    private val http: () -> OkHttpClient = { ProviderStore.modelHttp },
) {
    fun get(): WebSearchConfig {
        val grounding = groundingStatus()
        val stored = WebSearchProvider.entries.associateWith { p ->
            WebSearchEntry(
                if (p.needsEndpoint) prefs.getString(endpointKey(p), null).orEmpty() else "",
                if (p.takesKey) decrypt(prefs.getString(apiKeyKey(p), null)) else "",
            )
        }
        val enabled = prefs.getBoolean(ENABLED, false)
        val saved = WebSearchProvider.of(prefs.getString(PROVIDER, null))
        if (saved != null) return WebSearchConfig(enabled, saved, stored, grounding)
        val legacyEndpoint = prefs.getString(LEGACY_ENDPOINT, null).orEmpty()
        val official = legacyOfficial(legacyEndpoint)
        return when {
            official != null -> WebSearchConfig(
                enabled,
                official,
                stored + (official to WebSearchEntry(apiKey = decrypt(prefs.getString(LEGACY_API_KEY, null)))),
                grounding,
            )
            legacyEndpoint.isNotBlank() -> WebSearchConfig(false, WebSearchProvider.You, stored, grounding)
            grounding.available -> WebSearchConfig(false, WebSearchProvider.Google, stored, grounding)
            else -> WebSearchConfig(enabled, WebSearchProvider.You, stored, grounding)
        }
    }

    @Synchronized
    fun set(config: WebSearchConfig) {
        require(config.problem == null) { "Invalid web search configuration: ${config.problem}" }
        val edit = prefs.edit().putBoolean(ENABLED, config.enabled).putString(PROVIDER, config.provider.wire)
            .remove(LEGACY_ENDPOINT).remove(LEGACY_API_KEY)
        for (p in WebSearchProvider.entries) {
            val entry = config.entries[p] ?: continue
            if (p.needsEndpoint) edit.putString(endpointKey(p), entry.endpoint.trim())
            if (p.takesKey) {
                val key = entry.apiKey.trim()
                if (key.isEmpty()) edit.remove(apiKeyKey(p))
                else edit.putString(apiKeyKey(p), Base64.getEncoder().encodeToString(cipher.encrypt(key.toByteArray(Charsets.UTF_8))))
            }
        }
        check(edit.commit()) { "Cannot save web search settings" }
    }

    
    fun service(): WebSearch? {
        val config = get()
        if (!config.enabled || config.problem != null) return null
        val entry = config.current
        val client = http()
        return when (config.provider) {
            WebSearchProvider.Google -> if (config.grounding.available) googleSearch() else null
            WebSearchProvider.You -> YouSearch(entry.apiKey, client)
            WebSearchProvider.Jina -> JinaSearch(entry.apiKey, client)
            WebSearchProvider.Exa -> ExaSearch(entry.apiKey, client)
            WebSearchProvider.DeepSeek -> DeepSeekSearch(entry.apiKey, client)
            WebSearchProvider.SearXNG -> SearxngSearch(checkNotNull(WebSearch.parseEndpoint(entry.endpoint)), client)
            WebSearchProvider.Ollama -> OllamaSearch(entry.apiKey, client)
        }
    }

    
    fun fetch(): WebFetch {
        val config = get()
        val client = http()
        val direct = DirectFetch(client)
        if (!config.enabled || config.problem != null || config.provider != WebSearchProvider.Ollama) return direct
        return FallbackFetch(OllamaFetch(config.current.apiKey, client), direct)
    }

    
    private fun legacyOfficial(endpoint: String): WebSearchProvider? = when (WebSearch.parseEndpoint(endpoint)?.host) {
        "api.exa.ai" -> WebSearchProvider.Exa
        "s.jina.ai" -> WebSearchProvider.Jina
        else -> null
    }

    private fun decrypt(encoded: String?): String = encoded?.let {
        runCatching { String(cipher.decrypt(Base64.getDecoder().decode(it)), Charsets.UTF_8) }.getOrDefault("")
    }.orEmpty()

    companion object {
        private const val PREFS = "web_search"
        private const val ENABLED = "enabled"
        private const val PROVIDER = "provider"
        private const val LEGACY_ENDPOINT = "endpoint"
        private const val LEGACY_API_KEY = "api_key_encrypted"

        private fun endpointKey(p: WebSearchProvider) = "endpoint_${p.wire}"
        private fun apiKeyKey(p: WebSearchProvider) = "api_key_encrypted_${p.wire}"

        fun get(context: Context): WebSearchSettings {
            val app = context.applicationContext
            val providers = { (app as? ProviderStore.Owner)?.providers }
            return WebSearchSettings(
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE),
                groundingStatus = { providers()?.groundingStatus() ?: GroundingStatus() },
                googleSearch = { providers()?.googleGroundingSearch() },
            )
        }
    }
}
