package com.shlok.ezer.voice.ui

import com.shlok.ezer.voice.model.RealtimeBinding
import com.shlok.ezer.voice.model.RealtimeProtocol
import com.shlok.ezer.voice.model.SttBinding
import com.shlok.ezer.voice.model.SttProtocol
import com.shlok.ezer.voice.model.TtsBinding
import com.shlok.ezer.voice.model.TtsProtocol
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceCatalogEditBindingTest {
    @Test fun `editing keeps stt parameters the form does not show`() {
        val saved = SttBinding(
            SttProtocol.BailianStreaming, endpoint = "wss://old", region = "singapore",
            businessSpace = "space-1", language = "en",
        )
        val edited = editedSttBinding(saved, SttProtocol.BailianStreaming, "wss://new")
        assertEquals(saved.copy(endpoint = "wss://new"), edited)
    }

    @Test fun `switching stt protocol drops the old protocol's parameters`() {
        val saved = SttBinding(SttProtocol.BailianStreaming, region = "singapore", businessSpace = "llm-1", language = "en")
        assertEquals(
            SttBinding(SttProtocol.AudioTranscriptions, endpoint = "https://x"),
            editedSttBinding(saved, SttProtocol.AudioTranscriptions, "https://x"),
        )
    }

    @Test fun `new stt binding has only protocol and endpoint`() {
        assertEquals(SttBinding(SttProtocol.FunAsrStreaming, endpoint = "ws://h"), editedSttBinding(null, SttProtocol.FunAsrStreaming, "ws://h"))
    }

    @Test fun `editing keeps the realtime speaker`() {
        val saved = RealtimeBinding(RealtimeProtocol.OpenAiRealtime, endpoint = "wss://a", speaker = "warm-voice")
        assertEquals(saved.copy(endpoint = "wss://b"), editedRealtimeBinding(saved, RealtimeProtocol.OpenAiRealtime, "wss://b"))
        assertEquals(RealtimeBinding(RealtimeProtocol.OpenAiRealtime, endpoint = "wss://c"), editedRealtimeBinding(null, RealtimeProtocol.OpenAiRealtime, "wss://c"))
    }

    @Test fun `tts binding follows the same rule`() {
        val saved = TtsBinding(TtsProtocol.OpenAiSpeech, endpoint = "https://a")
        assertEquals(TtsBinding(TtsProtocol.OpenAiSpeech, endpoint = "https://b"), editedTtsBinding(saved, TtsProtocol.OpenAiSpeech, "https://b"))
        assertEquals(TtsBinding(TtsProtocol.GeminiTts, endpoint = ""), editedTtsBinding(saved, TtsProtocol.GeminiTts, ""))
    }
}
