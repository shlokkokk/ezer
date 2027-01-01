package com.shlok.ezer.voice.model

import com.shlok.ezer.voice.model.adapters.AndroidSystemSttAdapter
import com.shlok.ezer.voice.model.adapters.AndroidSystemTtsAdapter
import com.shlok.ezer.voice.model.adapters.BailianSttAdapter
import com.shlok.ezer.voice.model.adapters.FunAsrSttAdapter
import com.shlok.ezer.voice.model.adapters.GeminiLiveAdapter
import com.shlok.ezer.voice.model.adapters.GeminiTtsAdapter
import com.shlok.ezer.voice.model.adapters.OpenAiRealtimeAdapter
import com.shlok.ezer.voice.model.adapters.OpenAiRealtimeSpeechTtsAdapter
import com.shlok.ezer.voice.model.adapters.OpenAiSpeechTtsAdapter
import com.shlok.ezer.voice.model.adapters.ProviderSttAdapter
import com.shlok.ezer.voice.model.adapters.RealtimeAdapter
import com.shlok.ezer.voice.model.adapters.SttAdapter
import com.shlok.ezer.voice.model.adapters.TtsAdapter
import com.shlok.ezer.voice.model.adapters.VendorSttAdapter
import com.shlok.ezer.voice.model.adapters.VendorTtsAdapter

class VoiceAdapterRegistry(
    sttAdapters: List<SttAdapter> = defaultSttAdapters(),
    ttsAdapters: List<TtsAdapter> = listOf(
        OpenAiSpeechTtsAdapter(),
        OpenAiRealtimeSpeechTtsAdapter(),
        GeminiTtsAdapter(),
        AndroidSystemTtsAdapter(),
    ) + VendorTtsAdapter.PROTOCOLS.map(::VendorTtsAdapter),
    realtimeAdapters: List<RealtimeAdapter> = listOf(
        OpenAiRealtimeAdapter(),
        GeminiLiveAdapter(),
    ),
) {
    private val stt = sttAdapters.associateBy { it.protocol }
    private val tts = ttsAdapters.associateBy { it.protocol }
    private val realtime = realtimeAdapters.associateBy { it.protocol }

    fun stt(model: ResolvedVoiceModel): SttAdapter {
        val binding = model.model.stt ?: throw VoiceModelError.Unsupported(VoiceCapability.STT)
        return stt[binding.protocol] ?: throw VoiceModelError.Unsupported(VoiceCapability.STT, binding.protocol.name)
    }

    fun tts(model: ResolvedVoiceModel): TtsAdapter {
        val binding = model.model.tts ?: throw VoiceModelError.Unsupported(VoiceCapability.TTS)
        return tts[binding.protocol] ?: throw VoiceModelError.Unsupported(VoiceCapability.TTS, binding.protocol.name)
    }

    companion object {
        
        fun defaultSttAdapters(): List<SttAdapter> = listOf(
            AndroidSystemSttAdapter(),
            ProviderSttAdapter(SttProtocol.AudioTranscriptions),
            ProviderSttAdapter(SttProtocol.ChatInputAudio),
            ProviderSttAdapter(SttProtocol.GeminiInline),
            FunAsrSttAdapter(),
            BailianSttAdapter(),
        ) + VendorSttAdapter.PROTOCOLS.map(::VendorSttAdapter)
    }

    fun realtime(model: ResolvedVoiceModel): RealtimeAdapter {
        val binding = model.model.realtime ?: throw VoiceModelError.Unsupported(VoiceCapability.REALTIME)
        return realtime[binding.protocol]
            ?: throw VoiceModelError.Unsupported(VoiceCapability.REALTIME, binding.protocol.name)
    }
}
