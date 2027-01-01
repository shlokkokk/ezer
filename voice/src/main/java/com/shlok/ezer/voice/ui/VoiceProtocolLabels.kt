package com.shlok.ezer.voice.ui

import androidx.compose.runtime.Composable
import com.shlok.ezer.voice.model.RealtimeProtocol
import com.shlok.ezer.voice.model.SttProtocol
import com.shlok.ezer.voice.model.TtsProtocol
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.voiceEngine

@Composable
internal fun sttProtocolLabel(protocol: SttProtocol): String = vendorProtocolName(protocol.name) ?: when (protocol) {
    SttProtocol.AndroidSystem -> S.voiceEngine.catalogProtocolSttAndroidSystem
    SttProtocol.AudioTranscriptions -> S.voiceEngine.catalogProtocolSttAudioTranscriptions
    SttProtocol.ChatInputAudio -> S.voiceEngine.catalogProtocolSttChatInputAudio
    SttProtocol.GeminiInline -> S.voiceEngine.catalogProtocolSttGeminiInline
    SttProtocol.FunAsrStreaming -> S.voiceEngine.catalogProtocolSttFunasrStreaming
    SttProtocol.BailianStreaming -> S.voiceEngine.catalogProtocolSttBailianStreaming
    else -> S.voiceEngine.catalogProtocolSttAudioTranscriptions
}

@Composable
internal fun ttsProtocolLabel(protocol: TtsProtocol): String = vendorProtocolName(protocol.name) ?: when (protocol) {
    TtsProtocol.AndroidSystem -> S.voiceEngine.catalogProtocolTtsAndroidSystem
    TtsProtocol.OpenAiSpeech -> S.voiceEngine.catalogProtocolTtsOpenaiSpeech
    TtsProtocol.GeminiTts -> S.voiceEngine.catalogProtocolTtsGeminiTts
    TtsProtocol.ChatCompletionsAudio -> S.voiceEngine.catalogProtocolTtsChatCompletionsAudio
    else -> S.voiceEngine.catalogProtocolTtsOpenaiSpeech
}

/** Vendor-specific protocols are labelled by the vendor's own (untranslated) product name. */
private fun vendorProtocolName(name: String): String? = when (name) {
    "ElevenLabsUpload", "ElevenLabsSpeech" -> "ElevenLabs"
    "DeepgramUpload", "DeepgramSpeak" -> "Deepgram"
    "AzureShortAudio", "AzureSpeech" -> "Azure Speech"
    "BailianQwenTts" -> "Qwen TTS"
    "BailianQwenAsr" -> "Qwen ASR"
    "MiniMaxT2a" -> "MiniMax T2A"
    "OpenAiRealtimeSpeech" -> "OpenAI Realtime"
    else -> null
}

@Composable
internal fun realtimeProtocolLabel(protocol: RealtimeProtocol): String = when (protocol) {
    RealtimeProtocol.OpenAiRealtime -> S.voiceEngine.catalogProtocolRealtimeOpenaiRealtime
    RealtimeProtocol.GeminiLive -> S.voiceEngine.catalogProtocolRealtimeGeminiLive
}
