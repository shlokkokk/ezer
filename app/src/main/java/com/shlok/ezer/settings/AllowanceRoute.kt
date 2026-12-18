package com.shlok.ezer.settings

import com.shlok.ezer.core.net.LocalHosts
import com.shlok.ezer.core.model.usage.AllowanceSource
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class AllowanceRoute(
    val source: AllowanceSource? = null,
    val selfHosted: Boolean = false,
) {
    companion object {
        fun forProvider(provider: Provider): AllowanceRoute {
            val url = provider.baseUrl.trim().toHttpUrlOrNull() ?: return AllowanceRoute()
            if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) {
                return AllowanceRoute()
            }
            val preset = ProviderPresets.forBaseUrl(url.toString())
            if (LocalHosts.bypassesProxy(url.host) && (preset?.selfHosted == true || provider.name in selfHostedNames)) {
                return AllowanceRoute(selfHosted = true)
            }
            val label = if (url.toString().trimEnd('/') == "https://api.deepseek.com/v1") "DeepSeek" else preset?.label
            return when (label) {
                "DeepSeek" -> AllowanceRoute(AllowanceSource.DeepSeek)
                "Kimi" -> AllowanceRoute(AllowanceSource.Kimi)
                "SiliconFlow" -> AllowanceRoute(AllowanceSource.SiliconFlow)
                "OpenRouter" -> AllowanceRoute(AllowanceSource.OpenRouter)
                else -> AllowanceRoute()
            }
        }

        private val selfHostedNames = ProviderPresets.all.filter { it.selfHosted }.map { it.label }.toSet()
    }
}
