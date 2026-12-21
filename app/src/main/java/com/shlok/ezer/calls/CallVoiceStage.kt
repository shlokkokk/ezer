package com.shlok.ezer.calls
import com.shlok.ezer.voice.*

/**
 * What Ezer is doing in a call right now: hearing the caller, working out a reply, or saying it.
 * Read from the session's own events, so both standard and realtime calls report it the same way.
 */
enum class CallVoiceStage {
    Listening, Thinking, Speaking;

    companion object {
        fun after(stage: CallVoiceStage, event: LiveVoiceEvent): CallVoiceStage = when (event) {
            LiveVoiceEvent.UserSpeaking, LiveVoiceEvent.AssistantInterrupted,
            LiveVoiceEvent.UserTranscriptionEmpty, LiveVoiceEvent.UserTranscriptionFailed,
            LiveVoiceEvent.AssistantAudioEnded -> Listening
            LiveVoiceEvent.UserSpeechEnded -> Thinking
            is LiveVoiceEvent.UserTranscript -> if (event.isFinal && event.isCurrentTurn) Thinking else stage
            LiveVoiceEvent.AssistantAudioStarted, is LiveVoiceEvent.Audio -> Speaking
            else -> stage
        }
    }
}
