package com.shlok.ezer.voice.model

import com.shlok.ezer.calls.OpenAiCallProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceVoicesTest {
    @Test fun `the realtime default is in its protocol list`() {
        assertTrue(OpenAiCallProtocol.VOICE in VoiceVoices.realtime(RealtimeProtocol.OpenAiRealtime))
    }

    @Test fun `a saved custom voice is kept in front`() {
        val known = VoiceVoices.realtime(RealtimeProtocol.OpenAiRealtime)
        assertEquals(listOf("S_clone1") + known, VoiceVoices.withCurrent(known, "S_clone1"))
        assertEquals(known, VoiceVoices.withCurrent(known, known[1]))
        assertEquals(known, VoiceVoices.withCurrent(known, " "))
    }

    @Test fun `a voice without a fetched name is labelled by its id`() {
        assertEquals("S_clone1", VoiceVoices.label("S_clone1"))
        assertEquals("marin", VoiceVoices.label("marin"))
    }

    @Test fun `a fetched voice name wins over the id`() {
        val model = VoiceModel("el", "m", "m", tts = TtsBinding(TtsProtocol.ElevenLabsSpeech, voices = listOf("abc"), voiceNames = mapOf("abc" to "Rachel")))
        org.junit.Assert.assertEquals("Rachel", VoiceVoices.label(model, "abc"))
        org.junit.Assert.assertEquals("zzz", VoiceVoices.label(model, "zzz"))
    }
}
