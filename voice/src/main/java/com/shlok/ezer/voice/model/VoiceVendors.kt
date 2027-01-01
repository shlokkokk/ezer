package com.shlok.ezer.voice.model

import com.shlok.ezer.voice.GeminiLiveProtocol
import com.shlok.ezer.voice.OpenAiCallProtocol
import com.shlok.ezer.voice.RealtimeDialect
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.voice.BailianProtocol
import com.shlok.ezer.voice.BailianRegion
import com.shlok.ezer.voice.vendors.VendorModelLists
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** One field a vendor asks for. Labels live in the UI, keyed by [key]. */
data class VendorField(
    val key: String,
    val secret: Boolean = true,
    val optional: Boolean = false,
    /** Fixed choices (region); empty means free text. */
    val choices: List<String> = emptyList(),
)

data class ChatAccountLink(
    val host: String,
    val pathPrefix: String = "",
    val kinds: Set<ProviderConfig.Kind> = OPENAI_LIKE_KINDS,
    val variant: String? = null,
) {
    fun matches(provider: Provider): Boolean {
        val url = provider.baseUrl.trim().toHttpUrlOrNull() ?: return false
        return url.isHttps && url.host == host && url.encodedPath.startsWith(pathPrefix) && provider.kind in kinds
    }

    companion object {
        val OPENAI_LIKE_KINDS = setOf(ProviderConfig.Kind.OpenAiCompat, ProviderConfig.Kind.OpenAiResponses)
    }
}

/**
 * A built-in voice vendor: one account (the [fields]) and every listen / speak / realtime model it brings.
 * [plan] turns the filled fields into ordinary catalog entries, so a vendor never adds a code path of its own.
 */
data class VoiceVendor(
    val id: String,
    val name: String,
    val fields: List<VendorField>,
    /** Capability counts shown before the account exists. */
    val preview: List<VoiceModel>,
    private val build: (Map<String, String>) -> VoicePresetPlan,
    /** Asks the vendor for this account's full model (and voice) list; null when the vendor has no list endpoint. */
    val lister: VoiceModelLister? = null,
    /** Fixes up a model derived from another one's binding when the vendor ties a binding field to the model id. */
    val retarget: (VoiceModel) -> VoiceModel = { it },
    /** Service id prefixes earlier versions gave this vendor's accounts; such services are this vendor's too. */
    val legacyIds: List<String> = emptyList(),
    /** The vendor's built-in models as they would be under [serviceId]; region-bound vendors derive the region from the id. */
    private val builtins: ((String) -> List<VoiceModel>)? = null,
    
    val chatAccounts: List<ChatAccountLink> = emptyList(),
) {
    
    fun chatModels(provider: Provider, serviceId: String): List<VoiceModel> {
        val link = chatAccounts.firstOrNull { it.matches(provider) } ?: return emptyList()
        return models(link.variant ?: id).map { it.copy(serviceId = serviceId) }
    }

    /** This vendor's built-in models for one of its services, whose bindings models it lacks can borrow. */
    fun models(serviceId: String): List<VoiceModel> = builtins?.invoke(serviceId) ?: preview.map { it.copy(serviceId = serviceId) }

    fun plan(values: Map<String, String>): VoicePresetPlan = build(values.mapValues { it.value.trim() })

    /** True when [serviceId] is one of this vendor's accounts, made now or by an earlier version (any region). */
    fun owns(serviceId: String): Boolean = (listOf(id) + legacyIds).any { matches(serviceId, it) }

    /** True when [serviceId] is what [plan] makes; re-entering the key of such a service replaces it in place. */
    fun builds(serviceId: String): Boolean = matches(serviceId, id)

    private fun matches(serviceId: String, prefix: String) = serviceId == prefix || serviceId.startsWith("$prefix:")
}

object VoiceVendors {
    const val F_API_KEY = "apiKey"
    const val F_APP_ID = "appId"
    const val F_ACCESS_TOKEN = "accessToken"
    const val F_SECRET_ID = "secretId"
    const val F_SECRET_KEY = "secretKey"
    const val F_API_SECRET = "apiSecret"
    const val F_REGION = "region"
    const val F_WORKSPACE = "workspace"

    const val OPENAI_BASE = "https://api.openai.com/v1"
    const val GEMINI_BASE = "https://generativelanguage.googleapis.com/v1beta"
    const val SILICONFLOW_BASE = "https://api.siliconflow.com/v1"
    const val ZHIPU_BASE = "https://api.z.ai/api/paas/v4"
    const val GROQ_BASE = "https://api.groq.com/openai/v1"
    const val MIMO_BASE = "https://api.xiaomimimo.com/v1"
    const val MIMO_TTS = "mimo-v2.5-tts"

    const val OPENAI_STT = "gpt-transcribe"
    const val OPENAI_TTS = OpenAiCallProtocol.SPEECH_MODEL
    const val OPENAI_REALTIME = "gpt-realtime-2.1"
    const val GEMINI_STT = "gemini-2.5-flash"
    val GEMINI_LIVE = listOf(GeminiLiveProtocol.MODEL to "Gemini 4 Live", "gemini-3.8-live" to "Gemini 3.8 Live")
    const val XAI_REALTIME = "grok-voice-latest"
    const val INWORLD_REALTIME = "openai/gpt-4.1-mini"
    val GEMINI_TTS = listOf("gemini-3.8-flash-tts" to "Gemini 3.8 Flash TTS", "gemini-3.8-flash-lite-tts" to "Gemini 3.8 Flash Lite TTS")

    
    val MIMO_VOICES = listOf("mimo_default", "Mia", "Chloe", "Milo", "Dean")
    const val MINIMAX_INTL = "https://api.minimax.io/v1/t2a_v2"
    const val BAILIAN_INTL = "https://dashscope-intl.aliyuncs.com"
    const val QWEN_TTS_SINGAPORE = "https://dashscope-intl.aliyuncs.com/api/v1/services/aigc/multimodal-generation/generation"

    const val REGION_INTL = "intl"
    const val REGION_SINGAPORE = "singapore"

    private val key = VendorField(F_API_KEY)

    private fun owned(id: String, name: String) = VoiceService(id, name, VoiceAccount.VoiceOwned("preset:$id"))

    private fun need(values: Map<String, String>, field: String): String =
        values[field].orEmpty().ifEmpty { throw VoiceModelError.IncompleteConfig("Missing $field") }

    private fun stt(service: String, id: String, name: String, binding: SttBinding) = VoiceModel(service, id, name, stt = binding)
    private fun tts(service: String, id: String, name: String, binding: TtsBinding) = VoiceModel(service, id, name, tts = binding)

    private fun live(service: String, id: String, name: String, protocol: RealtimeProtocol, endpoint: String, voice: String) =
        VoiceModel(service, id, name, realtime = RealtimeBinding(protocol, endpoint, voice))

    /** A vendor whose account is one API key and whose models do not depend on a region. */
    private fun keyOnly(
        id: String, name: String, lister: VoiceModelLister? = null, retarget: (VoiceModel) -> VoiceModel = { it },
        chatAccounts: List<ChatAccountLink> = emptyList(),
        models: (String) -> List<VoiceModel>,
    ) = VoiceVendor(
        id = id, name = name, fields = listOf(key), preview = models(id),
        build = { values -> VoicePresetPlan(owned(id, name), VoiceCredentials(apiKey = need(values, F_API_KEY)), models(id)) },
        lister = lister, retarget = retarget, builtins = models, chatAccounts = chatAccounts,
    )

    // ---- Alibaba Cloud Bailian ----

    private fun bailianModels(service: String, region: BailianRegion, workspace: String) = BailianProtocol.MODELS.take(2).map { model ->
        stt(service, model, if (model == BailianProtocol.DEFAULT_MODEL) "Fun-ASR Realtime" else "Paraformer Realtime v2",
            SttBinding(SttProtocol.BailianStreaming, endpoint = region.endpoint(workspace), region = region.name, businessSpace = workspace))
    } + stt(service, "qwen3-asr-flash", "Qwen3 ASR Flash",
        SttBinding(SttProtocol.BailianQwenAsr, QWEN_TTS_SINGAPORE),
    ) + tts(service, "qwen3-tts-flash", "Qwen TTS Flash",
        TtsBinding(TtsProtocol.BailianQwenTts, QWEN_TTS_SINGAPORE, voice = "Cherry"))

    private val bailian = VoiceVendor(
        id = "bailian", name = "Alibaba Cloud Bailian",
        fields = listOf(key, VendorField(F_WORKSPACE, secret = false, optional = true)),
        preview = bailianModels("bailian:$REGION_SINGAPORE", BailianRegion.Singapore, ""),
        build = { v ->
            val apiKey = need(v, F_API_KEY)
            val region = BailianRegion.Singapore
            val workspace = BailianProtocol.workspace(v[F_WORKSPACE].orEmpty())
                ?: throw VoiceModelError.IncompleteConfig("Business space ID is not valid")
            val id = "bailian:${region.name.lowercase()}"
            VoicePresetPlan(owned(id, "Bailian ${region.name}"), VoiceCredentials(apiKey = apiKey), bailianModels(id, region, workspace))
        },
        lister = VendorModelLists.bailian(BAILIAN_INTL),
        legacyIds = listOf("stt-bailian"),
        builtins = { id -> bailianModels(id, BailianRegion.Singapore, "") },
        chatAccounts = listOf(ChatAccountLink("dashscope-intl.aliyuncs.com", variant = "bailian:$REGION_SINGAPORE")),
    )

    // ---- MiniMax ----

    private fun miniMaxModels(service: String, endpoint: String): List<VoiceModel> {
        val voices = listOf("English_expressive_narrator", "English_radiant_girl", "English_magnetic_voiced_man",
            "English_CalmWoman", "English_Aussie_Bloke")
        return listOf(
            "speech-2.8-hd" to "Speech 2.8 HD", "speech-2.8-turbo" to "Speech 2.8 Turbo",
            "speech-2.6-hd" to "Speech 2.6 HD", "speech-2.6-turbo" to "Speech 2.6 Turbo",
            "speech-02-hd" to "Speech 02 HD", "speech-02-turbo" to "Speech 02 Turbo",
        ).map { (id, name) ->
            tts(service, id, name, TtsBinding(TtsProtocol.MiniMaxT2a, endpoint, voice = voices.first(), voices = voices))
        }
    }

    private val miniMax = VoiceVendor(
        id = "minimax", name = "MiniMax",
        fields = listOf(key),
        preview = miniMaxModels("minimax:$REGION_INTL", MINIMAX_INTL),
        build = { v ->
            val apiKey = need(v, F_API_KEY)
            val id = "minimax:$REGION_INTL"
            VoicePresetPlan(owned(id, "MiniMax"), VoiceCredentials(apiKey = apiKey), miniMaxModels(id, MINIMAX_INTL))
        },
        lister = VendorModelLists.miniMax(),
        builtins = { id -> miniMaxModels(id, MINIMAX_INTL) },
        chatAccounts = listOf(ChatAccountLink("api.minimax.io", variant = "minimax:$REGION_INTL")),
    )

    // ---- OpenAI-shaped vendors ----

    private val openAi = keyOnly("openai", "OpenAI", VendorModelLists.openAi(OPENAI_BASE),
        chatAccounts = listOf(ChatAccountLink(RetiredVoiceModels.OPENAI_HOST))) { s ->
        listOf(OPENAI_STT).map {
            stt(s, it, it, SttBinding(SttProtocol.AudioTranscriptions, endpoint = OPENAI_BASE))
        } + tts(s, OPENAI_TTS, OPENAI_TTS, TtsBinding(TtsProtocol.OpenAiRealtimeSpeech, OpenAiCallProtocol.ENDPOINT,
            voice = OpenAiCallProtocol.VOICE, voices = VoiceVoices.tts(TtsProtocol.OpenAiRealtimeSpeech))) + VoiceModel(s, OPENAI_REALTIME, OPENAI_REALTIME,
            realtime = RealtimeBinding(RealtimeProtocol.OpenAiRealtime, OpenAiCallProtocol.ENDPOINT, OpenAiCallProtocol.VOICE))
    }

    private val gemini = keyOnly("gemini", "Google Gemini", VendorModelLists.gemini(GEMINI_BASE),
        chatAccounts = listOf(ChatAccountLink("generativelanguage.googleapis.com", kinds = setOf(ProviderConfig.Kind.Gemini)))) { s ->
        listOf(stt(s, GEMINI_STT, "Gemini 2.5 Flash", SttBinding(SttProtocol.GeminiInline, endpoint = GEMINI_BASE))) +
            GEMINI_TTS.map { (id, name) ->
                tts(s, id, name, TtsBinding(TtsProtocol.GeminiTts, GEMINI_BASE, voice = "Kore"))
            } + GEMINI_LIVE.map { (id, name) ->
                live(s, id, name, RealtimeProtocol.GeminiLive, GeminiLiveProtocol.ENDPOINT, GeminiLiveProtocol.VOICE)
            }
    }

    // ---- Live voices that speak OpenAI's protocol ----

    private val xai = keyOnly("xai", "xAI Grok", chatAccounts = listOf(ChatAccountLink("api.x.ai"))) { s ->
        listOf(live(s, XAI_REALTIME, "Grok Voice", RealtimeProtocol.OpenAiRealtime, RealtimeDialect.XAI_ENDPOINT, "eve"))
    }

    private val inworld = keyOnly("inworld", "Inworld") { s ->
        listOf(live(s, INWORLD_REALTIME, "Inworld Realtime", RealtimeProtocol.OpenAiRealtime, RealtimeDialect.INWORLD_ENDPOINT, "Clive"))
    }

    private val siliconFlow = keyOnly("siliconflow", "SiliconFlow", VendorModelLists.siliconFlow(SILICONFLOW_BASE),
        chatAccounts = listOf(ChatAccountLink("api.siliconflow.com")), retarget = { m ->
        m.tts?.takeIf { it.voices.all { v -> !v.startsWith("${m.id}:") } }?.let { b ->
            val (voices, names) = VendorModelLists.siliconFlowModelVoices(m.id, emptyList())
            m.copy(tts = b.copy(voice = voices.first(), voices = voices, voiceNames = names))
        } ?: m
    }) { s ->
        val cosy = "FunAudioLLM/CosyVoice2-0.5B"
        val voices = VendorModelLists.SILICONFLOW_VOICES.map { "$cosy:$it" }
        listOf(
            stt(s, "FunAudioLLM/SenseVoiceSmall", "SenseVoice Small", SttBinding(SttProtocol.AudioTranscriptions, endpoint = SILICONFLOW_BASE)),
            tts(s, cosy, "CosyVoice2", TtsBinding(TtsProtocol.OpenAiSpeech, SILICONFLOW_BASE, voice = voices[1], voices = voices)),
        )
    }

    /** Z.ai hosts speech recognition outside mainland China but no speech synthesis. */
    private val zhipu = keyOnly("zhipu", "Z.ai", chatAccounts = listOf(ChatAccountLink("api.z.ai", pathPrefix = "/api/paas/"))) { s ->
        listOf(stt(s, "glm-asr-2512", "GLM-ASR-2512", SttBinding(SttProtocol.AudioTranscriptions, endpoint = ZHIPU_BASE)))
    }

    private val groq = keyOnly("groq", "Groq", VendorModelLists.groq(GROQ_BASE), chatAccounts = listOf(ChatAccountLink("api.groq.com"))) { s ->
        val voices = listOf("autumn", "diana", "hannah", "austin", "daniel", "troy")
        listOf("whisper-large-v3-turbo", "whisper-large-v3").map {
            stt(s, it, it, SttBinding(SttProtocol.AudioTranscriptions, endpoint = GROQ_BASE))
        } + tts(s, "canopylabs/orpheus-v1-english", "Orpheus English",
            TtsBinding(TtsProtocol.OpenAiSpeech, GROQ_BASE, voice = voices.first(), voices = voices))
    }

    private val mimo = keyOnly("mimo", "Xiaomi MiMo", chatAccounts = listOf(ChatAccountLink("api.xiaomimimo.com"))) { s ->
        listOf(tts(s, MIMO_TTS, "MiMo V2.5 TTS",
            TtsBinding(TtsProtocol.ChatCompletionsAudio, MIMO_BASE, voice = MIMO_VOICES.first(), voices = MIMO_VOICES)))
    }

    // ---- Vendors with their own protocols ----

    private val elevenLabs = keyOnly("elevenlabs", "ElevenLabs", VendorModelLists.elevenLabs()) { s ->
        val voices = listOf("21m00Tcm4TlvDq8ikWAM", "EXAVITQu4vr4xnSDxMaL", "pNInz6obpgDQGcFmaJgB", "ErXwobaYiN019PkySvjV")
        listOf(stt(s, "scribe_v1", "Scribe", SttBinding(SttProtocol.ElevenLabsUpload))) +
            listOf("eleven_multilingual_v2" to "Multilingual v2", "eleven_flash_v2_5" to "Flash v2.5").map { (id, name) ->
                tts(s, id, name, TtsBinding(TtsProtocol.ElevenLabsSpeech, voice = voices.first(), voices = voices))
            }
    }

    private val deepgram = keyOnly("deepgram", "Deepgram", VendorModelLists.deepgram()) { s ->
        val voices = listOf("aura-2-thalia-en", "aura-2-andromeda-en", "aura-2-helena-en", "aura-2-apollo-en", "aura-2-arcas-en")
        listOf(
            stt(s, "nova-3", "Nova-3", SttBinding(SttProtocol.DeepgramUpload)),
            tts(s, "aura-2", "Aura 2", TtsBinding(TtsProtocol.DeepgramSpeak, voice = voices.first(), voices = voices)),
        )
    }

    private fun azureModels(service: String, region: String): List<VoiceModel> {
        val voices = listOf("en-US-JennyNeural", "en-US-GuyNeural", "en-US-AriaNeural", "en-GB-SoniaNeural", "en-GB-RyanNeural")
        return listOf(
            stt(service, "speech-to-text", "Speech to Text", SttBinding(SttProtocol.AzureShortAudio, region = region)),
            tts(service, "neural-tts", "Neural TTS", TtsBinding(TtsProtocol.AzureSpeech, region = region, voice = voices.first(), voices = voices)),
        )
    }

    private val azure = VoiceVendor(
        id = "azure", name = "Azure Speech",
        fields = listOf(key, VendorField(F_REGION, secret = false)),
        preview = azureModels("azure:eastasia", "eastasia"),
        build = { v ->
            val apiKey = need(v, F_API_KEY)
            val region = need(v, F_REGION).lowercase()
            if (!region.matches(Regex("[a-z0-9]{2,32}"))) throw VoiceModelError.IncompleteConfig("Region is not valid")
            val id = "azure:$region"
            VoicePresetPlan(owned(id, "Azure Speech $region"), VoiceCredentials(apiKey = apiKey), azureModels(id, region))
        },
        lister = VendorModelLists.azure(),
    )

    val all: List<VoiceVendor> = listOf(
        openAi, gemini, xai, inworld, elevenLabs, deepgram, azure, groq,
        bailian, miniMax, siliconFlow, zhipu, mimo,
    )

    fun byId(id: String): VoiceVendor? = all.firstOrNull { it.id == id }

    /** The vendor that created [serviceId], if any. */
    fun forService(serviceId: String): VoiceVendor? = all.firstOrNull { it.owns(serviceId) }
}
