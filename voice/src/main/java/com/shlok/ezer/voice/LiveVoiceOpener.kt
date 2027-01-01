package com.shlok.ezer.voice

/** Opens a live conversation in the way its service speaks. */
object LiveVoiceOpener {
    suspend fun open(
        protocol: CallVoiceProtocol, endpoint: String, credentials: LiveVoiceCredentials, config: LiveVoiceConfig,
    ): CallRealtimeSession = when (protocol) {
        CallVoiceProtocol.OPENAI_REALTIME -> LiveVoiceClient(endpoint = endpoint).connect(credentials, config)
        CallVoiceProtocol.GEMINI_LIVE -> GeminiLiveClient(endpoint = endpoint).connect(credentials, config)
    }
}
