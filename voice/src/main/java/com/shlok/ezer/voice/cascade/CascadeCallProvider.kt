package com.shlok.ezer.voice.cascade

import com.shlok.ezer.voice.CallRealtimeProvider
import com.shlok.ezer.voice.CallRealtimeSession
import com.shlok.ezer.voice.CallVoiceProfile
import com.shlok.ezer.voice.LiveVoiceCredentials
import com.shlok.ezer.voice.LiveVoiceProtocol
import com.shlok.ezer.core.engine.frontdesk.DeskBackground
import com.shlok.ezer.core.engine.frontdesk.LlmBrain
import com.shlok.ezer.core.engine.model.ConversationMeter
import com.shlok.ezer.voice.model.VoiceModelError
import kotlinx.serialization.json.JsonObject

/**
 * A standard call behind the realtime provider seam. The phone call's prompt becomes the thinking model's
 * instructions, and its keypad and ask-the-owner tools are offered as functions; credentials come from the voice models themselves.
 */
class CascadeCallProvider(
    private val engine: CascadeEngine,
    private val use: CallUse,
    private val language: String? = null,
    
    private val background: DeskBackground? = null,
    private val meter: ConversationMeter? = null,
    private val planner: TurnPlanner? = null,
    private val ignoreMarks: List<String> = emptyList(),
) : CallRealtimeProvider {
    override fun validate(profile: CallVoiceProfile, systemPrompt: String, enablePhoneDtmf: Boolean) {
        engine.blocker(use)?.let { throw VoiceModelError.IncompleteConfig("Standard call is not ready: $it") }
    }

    override suspend fun connect(
        profile: CallVoiceProfile,
        credentials: LiveVoiceCredentials,
        systemPrompt: String,
        enablePhoneDtmf: Boolean,
        languageTag: String?,
    ): CallRealtimeSession {
        val tools = if (enablePhoneDtmf) LiveVoiceProtocol.phoneCallTools(languageTag).map { LlmBrain.toolSpec(it as JsonObject) } else emptyList()
        return engine.open(use, systemPrompt, tools, language, background = background, meter = meter,
            planner = planner, ignoreMarks = ignoreMarks)
    }
}
