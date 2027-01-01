package com.shlok.ezer.voice

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject

interface CallRealtimeSession : AutoCloseable {
    val events: Flow<LiveVoiceEvent>
    val playbackTruncation: CallPlaybackTruncation? get() = null
    val inputSampleRate: Int get() = LiveVoiceClient.INPUT_SAMPLE_RATE
    val outputSampleRate: Int get() = LiveVoiceClient.OUTPUT_SAMPLE_RATE
    
    val playbackBufferBytes: Int get() = LiveVoiceClient.OUTPUT_SAMPLE_RATE * 2 * 20
    val inputChunkBytes: Int get() = LiveVoiceClient.INPUT_CHUNK_BYTES
    fun sendPcm16(bytes: ByteArray, byteCount: Int = bytes.size): Boolean
    fun sendGreeting(text: String): Boolean
    fun setMuted(muted: Boolean): Boolean
    fun sendToolResult(callId: String, result: JsonObject): Boolean = false
    
    fun sendNotice(text: String, ended: (spoken: Boolean) -> Unit = {}): Boolean = false
    
    fun sendCue(text: String, ended: (spoken: Boolean) -> Unit = {}): Boolean = false

    
    fun sendContext(text: String): Boolean = false

    
    val tracksPlayback: Boolean get() = false

    
    fun playbackPending(ms: Long) {}

    
    fun prepareSpeech(text: String) {}

    
    fun sendUserText(text: String): Boolean = false

    /** Returns once the connection is really gone. */
    suspend fun awaitClosed() {}
    override fun close()
}

interface CallRealtimeProvider {
    /** Local validation only: invalid config must fail before an outgoing carrier call is placed. */
    fun validate(profile: CallVoiceProfile, systemPrompt: String, enablePhoneDtmf: Boolean = false) {}

    suspend fun connect(
        profile: CallVoiceProfile,
        credentials: LiveVoiceCredentials,
        systemPrompt: String,
        enablePhoneDtmf: Boolean = false,
        
        languageTag: String? = null,
    ): CallRealtimeSession
}

class ProfileRealtimeProvider : CallRealtimeProvider {
    private fun config(profile: CallVoiceProfile, systemPrompt: String, enablePhoneDtmf: Boolean, languageTag: String? = null): LiveVoiceConfig {
        return LiveVoiceConfig(systemPrompt = systemPrompt, speaker = profile.speaker, model = profile.model, enablePhoneDtmf = enablePhoneDtmf, languageTag = languageTag)
    }

    override fun validate(profile: CallVoiceProfile, systemPrompt: String, enablePhoneDtmf: Boolean) {
        config(profile, systemPrompt, enablePhoneDtmf)
    }

    override suspend fun connect(
        profile: CallVoiceProfile,
        credentials: LiveVoiceCredentials,
        systemPrompt: String,
        enablePhoneDtmf: Boolean,
        languageTag: String?,
    ): CallRealtimeSession {
        return LiveVoiceOpener.open(profile.protocol, profile.endpoint, credentials, config(profile, systemPrompt, enablePhoneDtmf, languageTag))
    }
}
