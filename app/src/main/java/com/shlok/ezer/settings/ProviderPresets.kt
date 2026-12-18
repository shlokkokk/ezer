package com.shlok.ezer.settings

import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.PromptCaching
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class ProviderPreset(
    val label: String,
    val kind: ProviderConfig.Kind,
    val baseUrl: String,
    val capabilities: Capabilities,
    val sessionHeader: String? = null,
    val selfHosted: Boolean = false,
    val familyTokens: List<String> = emptyList(),
    
    val reasoningLevels: List<String> = emptyList(),
    
    val urlEditable: Boolean = false,
)

object ProviderPresets {
    private fun caps(vision: Boolean = false, context: Int = 64_000, caching: PromptCaching = PromptCaching.Implicit) =
        Capabilities(toolCalls = true, vision = vision, contextTokens = context, reasoning = false, promptCaching = caching)

    
    fun forBaseUrl(url: String): ProviderPreset? {
        val raw = url.trim().trimEnd('/')
        val normalized = Provider.cleanBaseUrl(url) ?: raw
        return all.firstOrNull { preset ->
            preset.baseUrl.isNotEmpty() && (
                raw == preset.baseUrl.trimEnd('/') ||
                normalized == preset.baseUrl.trimEnd('/') ||
                (preset.baseUrl.contains('{') && (matchesTemplate(preset.baseUrl, raw) || matchesTemplate(preset.baseUrl, normalized)))
            )
        }
    }

    private fun matchesTemplate(template: String, url: String): Boolean {
        val parts = template.split("{account_id}")
        if (parts.size != 2) return false
        val prefix = parts[0]
        val suffix = parts[1].trimEnd('/')
        val trimmed = url.trim().trimEnd('/')
        if (!trimmed.startsWith(prefix) || !trimmed.endsWith(suffix)) return false
        val middle = trimmed.substring(prefix.length, trimmed.length - suffix.length)
        return middle.isNotEmpty() && !middle.contains('/')
    }

    
    fun forHost(url: String): ProviderPreset? {
        val host = url.trim().toHttpUrlOrNull()?.host ?: return null
        return all.filter { !it.selfHosted && it.baseUrl.isNotEmpty() && it.baseUrl.toHttpUrlOrNull()?.host == host }
            .maxByOrNull { pathOverlap(it.baseUrl, url) }
    }

    val all: List<ProviderPreset> = listOf(
        ProviderPreset("DeepSeek", ProviderConfig.Kind.OpenAiCompat, "https://api.deepseek.com", caps(context = 1_000_000),
            familyTokens = listOf("deepseek"), reasoningLevels = listOf("none", "low", "high", "max")),
        ProviderPreset("Qwen", ProviderConfig.Kind.OpenAiCompat, "https://dashscope-intl.aliyuncs.com/compatible-mode/v1", caps(caching = PromptCaching.Explicit), familyTokens = listOf("qwen")),
        ProviderPreset("Kimi", ProviderConfig.Kind.OpenAiCompat, "https://api.moonshot.ai/v1", caps(), familyTokens = listOf("kimi", "moonshot")),
        ProviderPreset("Z.ai", ProviderConfig.Kind.OpenAiCompat, "https://api.z.ai/api/paas/v4", caps(), familyTokens = listOf("glm")),
        ProviderPreset("Z.ai Coding Plan", ProviderConfig.Kind.OpenAiCompat, "https://api.z.ai/api/coding/paas/v4", caps(), familyTokens = listOf("glm")),
        ProviderPreset("SiliconFlow", ProviderConfig.Kind.OpenAiCompat, "https://api.siliconflow.com/v1", caps()),
        ProviderPreset("MiniMax", ProviderConfig.Kind.OpenAiCompat, "https://api.minimax.io/v1", caps(vision = true, context = 200_000), familyTokens = listOf("minimax")),
        ProviderPreset("OpenRouter", ProviderConfig.Kind.OpenAiCompat, "https://openrouter.ai/api/v1", caps()),
        ProviderPreset("OpenCode Go", ProviderConfig.Kind.OpenAiCompat, "https://opencode.ai/zen/go/v1", caps(), sessionHeader = "x-opencode-session"),
        ProviderPreset("Anthropic", ProviderConfig.Kind.Anthropic, "https://api.anthropic.com", caps(vision = true, context = 200_000), familyTokens = listOf("claude")),
        ProviderPreset("Gemini", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com", caps(vision = true, context = 128_000), familyTokens = listOf("gemini")),
        ProviderPreset("OpenAI", ProviderConfig.Kind.OpenAiResponses, "https://api.openai.com/v1", caps(vision = true, context = 400_000), familyTokens = listOf("gpt")),
        ProviderPreset("xAI", ProviderConfig.Kind.OpenAiCompat, "https://api.x.ai/v1", caps(vision = true, context = 256_000), familyTokens = listOf("grok")),
        ProviderPreset("Mistral", ProviderConfig.Kind.OpenAiCompat, "https://api.mistral.ai/v1", caps(vision = true, context = 128_000), familyTokens = listOf("mistral")),
        ProviderPreset("Groq", ProviderConfig.Kind.OpenAiCompat, "https://api.groq.com/openai/v1", caps(context = 128_000)),
        ProviderPreset("Cloudflare Workers AI", ProviderConfig.Kind.OpenAiCompat, "https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/v1", caps(vision = true, context = 128_000), familyTokens = listOf("llama-3.3", "gpt-oss", "llama-4", "llama", "gemma", "mistral"), urlEditable = true),
        ProviderPreset("Ollama", ProviderConfig.Kind.OpenAiCompat, "http://127.0.0.1:11434/v1", caps(), selfHosted = true),
        ProviderPreset("LM Studio", ProviderConfig.Kind.OpenAiCompat, "http://127.0.0.1:1234/v1", caps(), selfHosted = true),
        ProviderPreset("Custom", ProviderConfig.Kind.OpenAiCompat, "", caps()),
    )

    val custom: ProviderPreset get() = all.last()

    
    private fun pathOverlap(presetUrl: String, inputUrl: String): Int {
        val preset = presetUrl.trimEnd('/').toHttpUrlOrNull()?.pathSegments?.filter { it.isNotBlank() } ?: return 0
        val input = inputUrl.trim().toHttpUrlOrNull()?.pathSegments?.filter { it.isNotBlank() } ?: return 0
        return preset.indices.count { preset[it] == input.getOrNull(it) }
    }
}
