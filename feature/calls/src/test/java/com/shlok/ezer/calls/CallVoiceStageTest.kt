package com.shlok.ezer.calls
import com.shlok.ezer.voice.*

import org.junit.Assert.assertEquals
import org.junit.Test

class CallVoiceStageTest {
    private fun run(vararg events: LiveVoiceEvent): CallVoiceStage =
        events.fold(CallVoiceStage.Listening) { stage, event -> CallVoiceStage.after(stage, event) }

    @Test fun `caller speech then a final transcript moves to thinking`() {
        assertEquals(CallVoiceStage.Listening, run(LiveVoiceEvent.UserSpeaking))
        assertEquals(CallVoiceStage.Thinking, run(LiveVoiceEvent.UserSpeaking, LiveVoiceEvent.UserSpeechEnded))
        assertEquals(CallVoiceStage.Thinking, run(
            LiveVoiceEvent.UserSpeaking,
            LiveVoiceEvent.UserTranscript("hello", isFinal = true, isCompleteFinal = true, isCurrentTurn = true),
        ))
    }

    @Test fun `a partial transcript is still listening`() {
        assertEquals(CallVoiceStage.Listening, run(LiveVoiceEvent.UserTranscript("you", isFinal = false)))
    }

    @Test fun `reply audio is speaking and its end goes back to listening`() {
        assertEquals(CallVoiceStage.Speaking, run(LiveVoiceEvent.UserSpeechEnded, LiveVoiceEvent.AssistantAudioStarted))
        assertEquals(CallVoiceStage.Speaking, run(LiveVoiceEvent.Audio(ByteArray(4))))
        assertEquals(CallVoiceStage.Listening, run(LiveVoiceEvent.Audio(ByteArray(4)), LiveVoiceEvent.AssistantAudioEnded))
    }

    @Test fun `talking over the reply or hearing nothing returns to listening`() {
        assertEquals(CallVoiceStage.Listening, run(LiveVoiceEvent.Audio(ByteArray(4)), LiveVoiceEvent.AssistantInterrupted))
        assertEquals(CallVoiceStage.Listening, run(LiveVoiceEvent.UserSpeechEnded, LiveVoiceEvent.UserTranscriptionEmpty))
        assertEquals(CallVoiceStage.Listening, run(LiveVoiceEvent.UserSpeechEnded, LiveVoiceEvent.UserTranscriptionFailed))
    }

    @Test fun `text deltas do not move the stage`() {
        assertEquals(CallVoiceStage.Thinking, run(LiveVoiceEvent.UserSpeechEnded, LiveVoiceEvent.AssistantTranscript("good")))
    }
}
