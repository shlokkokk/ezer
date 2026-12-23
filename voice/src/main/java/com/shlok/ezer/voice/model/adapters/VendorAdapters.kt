package com.shlok.ezer.voice.model.adapters

import android.content.Context
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsModel
import com.shlok.ezer.voice.PcmRecorder
import com.shlok.ezer.voice.ProviderSpeech
import com.shlok.ezer.voice.SpeechEngineSpec
import com.shlok.ezer.voice.SpeechSession
import com.shlok.ezer.voice.model.ResolvedVoiceModel
import com.shlok.ezer.voice.model.SttProtocol
import com.shlok.ezer.voice.model.TtsProtocol
import com.shlok.ezer.voice.model.VoiceCapability
import com.shlok.ezer.voice.model.VoiceCredentials
import com.shlok.ezer.voice.model.VoiceModelError
import com.shlok.ezer.voice.model.VoiceVendors
import com.shlok.ezer.voice.vendors.PieceSynthesizer
import com.shlok.ezer.voice.vendors.UtteranceRecognizer
import com.shlok.ezer.voice.vendors.VendorStt
import com.shlok.ezer.voice.vendors.VendorTts
import com.shlok.ezer.voice.vendors.VendorTtsModel

/** Recognition through a vendor's own API: records (or is fed) one utterance, uploads it on release. */
class VendorSttAdapter(
    override val protocol: SttProtocol,
    private val sessionFactory: SttSessionFactory? = null,
) : SttAdapter {
    init {
        require(protocol in PROTOCOLS) { "Not a vendor STT protocol" }
    }

    override fun spec(model: ResolvedVoiceModel): SpeechEngineSpec {
        model.sttBinding(protocol)
        return SpeechEngineSpec.Vendor(model.model.id)
    }

    override fun start(context: Context, model: ResolvedVoiceModel, language: String?, hooks: SttHooks): SpeechSession {
        spec(model)
        val tag = languageTag(context, language)
        return categorizedSession {
            sessionFactory?.invoke(context, model, tag, hooks) ?: run {
                val recognizer = recognizer(model)
                ProviderSpeech(hooks.recorder ?: PcmRecorder(), { wav -> recognizer.recognize(wav, tag) })
            }
        }
    }

    override fun utterance(context: Context, model: ResolvedVoiceModel, language: String?): UtteranceTranscribe {
        spec(model)
        val tag = languageTag(context, language)
        val recognizer = recognizer(model)
        return { wav -> recognizer.recognize(wav, tag) }
    }

    internal fun recognizer(model: ResolvedVoiceModel): UtteranceRecognizer {
        val binding = model.sttBinding(protocol)
        val c = model.account.credentials
        return when (protocol) {
            SttProtocol.ElevenLabsUpload -> VendorStt.elevenLabs(c.need { apiKey }, model.model.id)
            SttProtocol.DeepgramUpload -> VendorStt.deepgram(c.need { apiKey }, model.model.id)
            SttProtocol.AzureShortAudio -> VendorStt.azure(c.need { apiKey }, binding.region.needRegion())
            SttProtocol.BailianQwenAsr ->
                VendorStt.qwenAsr(binding.endpoint.ifBlank { VoiceVendors.QWEN_TTS_SINGAPORE }, model.model.id, c.need { apiKey })
            else -> throw VoiceModelError.Unsupported(VoiceCapability.STT, protocol.name)
        }
    }

    companion object {
        val PROTOCOLS = setOf(
            SttProtocol.ElevenLabsUpload,
            SttProtocol.DeepgramUpload,
            SttProtocol.AzureShortAudio,
            SttProtocol.BailianQwenAsr,
        )
    }
}

/** Speech through a vendor's own API; long text is synthesized piece by piece and returned as one WAV. */
class VendorTtsAdapter(override val protocol: TtsProtocol) : TtsAdapter {
    init {
        require(protocol in PROTOCOLS) { "Not a vendor TTS protocol" }
    }

    override fun create(context: Context, model: ResolvedVoiceModel, capabilities: TtsCapabilities): TtsModel {
        val binding = model.ttsBinding(protocol)
        val c = model.account.credentials
        val id = model.model.id
        val (pieceChars, synth) = when (protocol) {
            TtsProtocol.BailianQwenTts -> 500 to VendorTts.qwen(binding.endpoint, id, c.need { apiKey })
            TtsProtocol.MiniMaxT2a -> 1000 to VendorTts.miniMax(binding.endpoint, id, c.need { apiKey })
            TtsProtocol.ElevenLabsSpeech -> 1500 to VendorTts.elevenLabs(id, c.need { apiKey })
            TtsProtocol.DeepgramSpeak -> 1500 to VendorTts.deepgram(c.need { apiKey })
            TtsProtocol.AzureSpeech -> 1000 to VendorTts.azure(binding.region.needRegion(), c.need { apiKey })
            TtsProtocol.ChatCompletionsAudio ->
                1000 to VendorTts.chatCompletionsAudio(model.legacyProvider(binding.endpoint).baseUrl, id, c.need { apiKey })
            else -> throw VoiceModelError.Unsupported(VoiceCapability.TTS, protocol.name)
        }
        val caps = capabilities.copy(voices = binding.voices.toSet().ifEmpty { null }, formats = setOf("wav"))
        return categorized(VendorTtsModel(id, caps, binding.voice, pieceChars, synth as PieceSynthesizer))
    }

    companion object {
        val PROTOCOLS = setOf(
            TtsProtocol.BailianQwenTts,
            TtsProtocol.MiniMaxT2a,
            TtsProtocol.ElevenLabsSpeech,
            TtsProtocol.DeepgramSpeak,
            TtsProtocol.AzureSpeech,
            TtsProtocol.ChatCompletionsAudio,
        )
    }
}

private inline fun VoiceCredentials.need(field: VoiceCredentials.() -> String): String =
    field().ifBlank { throw VoiceModelError.MissingCredentials() }

private fun String.needRegion(): String = ifBlank { throw VoiceModelError.IncompleteConfig("Region is missing") }
