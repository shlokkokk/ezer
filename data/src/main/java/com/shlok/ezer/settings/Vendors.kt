package com.shlok.ezer.settings

import com.shlok.ezer.core.engine.model.VideoBackends
import com.shlok.ezer.core.search.WebSearchProvider

enum class Ability { Chat, Image, Video, Listen, Speak, Realtime, Search }

data class ImageLine(val protocol: ImageProtocol, val models: List<String>, val presets: List<String>? = null)

data class Vendor(
    val id: String,
    val name: String,
    val presets: List<String> = emptyList(),
    val voice: String? = null,
    val image: ImageLine? = null,
    val video: List<String> = emptyList(),
    val search: WebSearchProvider? = null,
    val separate: Set<Ability> = emptySet(),
    val keyUrl: String? = null,
    private val voiceAbilities: Set<Ability> = emptySet(),
    private val voiceSharedWithChat: Boolean = false,
) {
    
    fun imageFor(p: Provider): ImageLine? = image?.takeIf { line ->
        line.presets == null || ProviderPresets.forBaseUrl(p.baseUrl)?.label in line.presets
    }

    
    val abilities: List<Ability> by lazy {
        buildList {
            if (presets.isNotEmpty()) add(Ability.Chat)
            if (image != null) add(Ability.Image)
            if (video.isNotEmpty()) add(Ability.Video)
            if (Ability.Listen in voiceAbilities) add(Ability.Listen)
            if (Ability.Speak in voiceAbilities) add(Ability.Speak)
            if (Ability.Realtime in voiceAbilities) add(Ability.Realtime)
            if (search != null) add(Ability.Search)
        }
    }

    fun can(a: Ability) = a in abilities

    
    fun sharesKey(a: Ability): Boolean = presets.isNotEmpty() && a !in separate && when (a) {
        Ability.Listen, Ability.Speak, Ability.Realtime -> voiceSharedWithChat
        else -> true
    }
}

object Vendors {
    private const val OPENAI_VIDEOS = "openai-videos"
    private const val DASHSCOPE_WAN = "dashscope-wan"
    private const val MINIMAX_HAILUO = "minimax-hailuo"
    private const val ZHIPU_COGVIDEO = "zhipu-cogvideo"
    private const val SILICONFLOW_VIDEO = "siliconflow-video"
    private const val KLING = "kling"

    val all: List<Vendor> = listOf(
        Vendor("deepseek", "DeepSeek", presets = listOf("DeepSeek"), search = WebSearchProvider.DeepSeek,
            keyUrl = "https://platform.deepseek.com/api_keys"),
        Vendor("bailian", "Qwen (Alibaba Cloud)", presets = listOf("Qwen"), voice = "bailian",
            image = ImageLine(ImageProtocol.DashScope, listOf("wan2.7-image", "wan2.7-image-pro", "qwen-image-2.0", "qwen-image-2.0-pro"), listOf("Qwen")),
            video = listOf(DASHSCOPE_WAN),
            keyUrl = "https://modelstudio.console.alibabacloud.com/?tab=model#/api-key",
            voiceAbilities = setOf(Ability.Listen, Ability.Speak), voiceSharedWithChat = true),
        Vendor("zhipu", "Z.ai (GLM)", presets = listOf("Z.ai", "Z.ai Coding Plan"), voice = "zhipu",
            image = ImageLine(ImageProtocol.Zhipu, listOf("glm-image", "cogview-4-250304", "cogview-3-flash"), listOf("Z.ai")),
            video = listOf(ZHIPU_COGVIDEO),
            keyUrl = "https://z.ai/manage-apikey/apikey-list",
            voiceAbilities = setOf(Ability.Listen), voiceSharedWithChat = true),
        Vendor("kimi", "Kimi (Moonshot AI)", presets = listOf("Kimi"), keyUrl = "https://platform.moonshot.ai/console/api-keys"),
        Vendor("siliconflow", "SiliconFlow", presets = listOf("SiliconFlow"), voice = "siliconflow",
            image = ImageLine(ImageProtocol.SiliconFlow, listOf("Qwen/Qwen-Image", "Kwai-Kolors/Kolors", "Qwen/Qwen-Image-Edit-2509")),
            video = listOf(SILICONFLOW_VIDEO),
            keyUrl = "https://cloud.siliconflow.com/account/ak",
            voiceAbilities = setOf(Ability.Listen, Ability.Speak), voiceSharedWithChat = true),
        Vendor("minimax", "MiniMax", presets = listOf("MiniMax"), voice = "minimax",
            image = ImageLine(ImageProtocol.MiniMax, listOf("image-01")), video = listOf(MINIMAX_HAILUO),
            keyUrl = "https://www.minimax.io/platform/user-center/basic-information/interface-key",
            voiceAbilities = setOf(Ability.Speak), voiceSharedWithChat = true),
        Vendor("openai", "OpenAI", presets = listOf("OpenAI"), voice = "openai",
            image = ImageLine(ImageProtocol.OpenAiImages, listOf("gpt-image-1", "gpt-image-1-mini")),
            video = listOf(OPENAI_VIDEOS), keyUrl = "https://platform.openai.com/api-keys",
            voiceAbilities = setOf(Ability.Listen, Ability.Speak, Ability.Realtime), voiceSharedWithChat = true),
        Vendor("gemini", "Google Gemini", presets = listOf("Gemini"), voice = "gemini",
            image = ImageLine(ImageProtocol.GeminiImage, listOf("gemini-2.5-flash-image")),
            search = WebSearchProvider.Google, keyUrl = "https://aistudio.google.com/apikey",
            voiceAbilities = setOf(Ability.Listen, Ability.Speak, Ability.Realtime), voiceSharedWithChat = true),
        Vendor("anthropic", "Anthropic", presets = listOf("Anthropic"), keyUrl = "https://console.anthropic.com/settings/keys"),
        Vendor("xai", "xAI", presets = listOf("xAI"), voice = "xai",
            image = ImageLine(ImageProtocol.Xai, listOf("grok-imagine-image-2.0")), keyUrl = "https://console.x.ai",
            voiceAbilities = setOf(Ability.Realtime), voiceSharedWithChat = true),
        Vendor("mistral", "Mistral", presets = listOf("Mistral"), keyUrl = "https://console.mistral.ai/api-keys"),
        Vendor("groq", "Groq", presets = listOf("Groq"), voice = "groq", keyUrl = "https://console.groq.com/keys",
            voiceAbilities = setOf(Ability.Listen, Ability.Speak), voiceSharedWithChat = true),
        Vendor("openrouter", "OpenRouter", presets = listOf("OpenRouter"), keyUrl = "https://openrouter.ai/settings/keys"),
        Vendor("opencode", "OpenCode Go", presets = listOf("OpenCode Go")),
        Vendor("cloudflare", "Cloudflare Workers AI", presets = listOf("Cloudflare Workers AI")),
        Vendor("mimo", "Xiaomi MiMo", voice = "mimo", voiceAbilities = setOf(Ability.Speak), voiceSharedWithChat = true),
        Vendor("azure", "Azure Speech", voice = "azure", voiceAbilities = setOf(Ability.Listen, Ability.Speak)),
        Vendor("inworld", "Inworld", voice = "inworld", voiceAbilities = setOf(Ability.Realtime)),
        Vendor("elevenlabs", "ElevenLabs", voice = "elevenlabs", voiceAbilities = setOf(Ability.Listen, Ability.Speak)),
        Vendor("deepgram", "Deepgram", voice = "deepgram", voiceAbilities = setOf(Ability.Listen, Ability.Speak)),
        Vendor("kling", "Kling AI", video = listOf(KLING), keyUrl = "https://app.klingai.com/global/dev/api-key"),
        Vendor("you", "You.com", search = WebSearchProvider.You, keyUrl = "https://you.com/platform"),
        Vendor("exa", "Exa", search = WebSearchProvider.Exa, keyUrl = "https://dashboard.exa.ai/api-keys"),
        Vendor("jina", "Jina", search = WebSearchProvider.Jina, keyUrl = "https://jina.ai/api-dashboard"),
        Vendor("ollama-cloud", "Ollama Web Search", search = WebSearchProvider.Ollama, keyUrl = "https://ollama.com/settings/keys"),
    )

    fun byId(id: String?): Vendor? = all.firstOrNull { it.id == id }

    fun byPreset(label: String?): Vendor? = label?.let { l -> all.firstOrNull { l in it.presets } }

    fun byVoice(voiceVendorId: String?): Vendor? = all.firstOrNull { it.voice != null && it.voice == voiceVendorId }

    fun bySearch(p: WebSearchProvider?): Vendor? = all.firstOrNull { it.search != null && it.search == p }

    
    fun of(provider: Provider): Vendor? = byPreset(ProviderPresets.forBaseUrl(provider.baseUrl)?.label)

    
    fun offering(a: Ability): List<Vendor> = all.filter { it.can(a) }
}
