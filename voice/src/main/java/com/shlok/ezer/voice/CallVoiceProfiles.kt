package com.shlok.ezer.voice

import kotlinx.serialization.Serializable

@Serializable
enum class CallVoiceProtocol {
    OPENAI_REALTIME,
    GEMINI_LIVE,
    ;

    /** The in-app call needs a bidirectional realtime dialogue with tool calls. */
    val supportsInAppCall: Boolean get() = when (this) {
        OPENAI_REALTIME, GEMINI_LIVE -> true
    }
}

@Serializable
data class CallVoiceProfile(
    val id: String = "",
    val name: String = "",
    val protocol: CallVoiceProtocol = CallVoiceProtocol.OPENAI_REALTIME,
    val endpoint: String = OpenAiCallProtocol.ENDPOINT,
    val model: String = OpenAiCallProtocol.MODEL,
    val speaker: String = OpenAiCallProtocol.VOICE,
    val credentialsConfigured: Boolean = false,
    val connectionTested: Boolean = false,
    val audioVerifications: Set<String> = emptySet(),
) {
    override fun toString(): String =
        "CallVoiceProfile(id=$id, protocol=$protocol, model=$model, configured=$credentialsConfigured, tested=$connectionTested)"

    companion object {
        const val DEFAULT_ID = "default"
        const val MAX_PROFILES = 20
        const val MAX_NAME = 64
        const val MAX_ENDPOINT = 2_048
        const val MAX_MODEL = 128
    }
}
