package com.shlok.ezer.settings

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object ProviderKeySites {
    private val byHost: Map<String, String> = mapOf(
        "api.deepseek.com" to "https://platform.deepseek.com/api_keys",
        "dashscope-intl.aliyuncs.com" to "https://bailian.console.alibabacloud.com/",
        "api.moonshot.ai" to "https://platform.moonshot.ai/console/api-keys",
        "api.z.ai" to "https://z.ai/manage-apikey/apikey-list",
        "api.siliconflow.com" to "https://cloud.siliconflow.com/account/ak",
        "api.minimax.io" to "https://www.minimax.io/platform/user-center/basic-information/interface-key",
        "openrouter.ai" to "https://openrouter.ai/settings/keys",
        "api.anthropic.com" to "https://console.anthropic.com/settings/keys",
        "generativelanguage.googleapis.com" to "https://aistudio.google.com/app/apikey",
        "api.openai.com" to "https://platform.openai.com/api-keys",
        "api.x.ai" to "https://console.x.ai/",
        "api.mistral.ai" to "https://console.mistral.ai/api-keys",
        "api.groq.com" to "https://console.groq.com/keys",
        "api.cloudflare.com" to "https://dash.cloudflare.com/profile/api-tokens",
    )

    fun forBaseUrl(baseUrl: String): String? = byHost[baseUrl.trim().toHttpUrlOrNull()?.host]
}
