package com.shlok.ezer.voice.cascade

import com.shlok.ezer.diag.EzerLog
import android.content.Context
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.frontdesk.DeskBackground
import com.shlok.ezer.core.engine.frontdesk.LlmBrain
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.model.StreamingTtsModel
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.TtsAudioPart
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.core.engine.model.ConversationMeter
import com.shlok.ezer.contracts.DeskModelAccess
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.VoiceSettings
import com.shlok.ezer.settings.modelFor
import com.shlok.ezer.core.engine.model.Pcm16
import com.shlok.ezer.voice.model.CallEngine
import com.shlok.ezer.voice.model.SttSelection
import com.shlok.ezer.voice.model.SttSelectionController
import com.shlok.ezer.voice.model.VoiceErrorCategory
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import com.shlok.ezer.voice.model.VoiceModelError
import com.shlok.ezer.voice.model.VoiceModelRef
import com.shlok.ezer.voice.model.VoiceSelections
import com.shlok.ezer.voice.model.adapters.SttHooks
import com.shlok.ezer.voice.ondevice.OnDeviceCatalog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** Which call is asking: the in-app voice call or an AI phone call (which may have its own models). */
enum class CallUse { InApp, Phone }

/** Why a standard call cannot start; each one has a settings page that fixes it. */
enum class StandardBlocker { NoListenModel, ListenNotConfigured, NoSpeakModel, SpeakNotConfigured, NoThinkModel }

/**
 * Builds standard (listen → think → speak) calls from the voice selections. Device speech recognition cannot hear
 * a call's audio, so listening always uses a service model.
 */
class CascadeEngine(private val context: Context, private val environment: VoiceModelEnvironment = VoiceModelEnvironment.get(context)) {
    private val selections: VoiceSelections get() = environment.catalog.state.value.selections

    fun engine(use: CallUse): CallEngine = when (use) {
        CallUse.InApp -> selections.resolvedEngine
        CallUse.Phone -> selections.resolvedCallEngine
    }

    
    fun listenRef(use: CallUse): VoiceModelRef? {
        val shared = (selections.stt as? SttSelection.Model)?.ref
            ?.takeIf { it != SttSelectionController.SYSTEM_STT_REF && listenableInCall(it) }
        return when (use) {
            CallUse.InApp -> shared
            CallUse.Phone -> when (val own = selections.callStt) {
                null -> shared
                else -> own.takeIf(::listenableInCall)
            }
        }
    }

    private fun listenableInCall(ref: VoiceModelRef) = !OnDeviceCatalog.isOnDevice(ref) || OnDeviceCatalog.callCapable(ref)

    
    private fun listenBackups(listen: VoiceModelRef): List<VoiceModelRef> {
        val chain = environment.stt.backupsFor(listen).filter(::listenableInCall)
        if (!OnDeviceCatalog.isOnDevice(listen)) return chain
        val cloud = (selections.stt as? SttSelection.Model)?.ref
            ?.takeIf { it != listen && it != SttSelectionController.SYSTEM_STT_REF && !OnDeviceCatalog.isOnDevice(it) && configured(it) }
        return (chain + listOfNotNull(cloud)).distinct()
    }

    fun speakRef(use: CallUse): VoiceModelRef? = when (use) {
        CallUse.InApp -> selections.tts
        CallUse.Phone -> selections.callTts ?: selections.tts
    }

    /** The phone's own voice when calls have their own speak model, else the voice chosen for reading aloud. */
    private fun voice(use: CallUse): String? =
        selections.callTtsVoice.takeIf { use == CallUse.Phone && selections.callTts != null && it.isNotBlank() }
            ?: VoiceSettings.get(context).state.value.voice.takeIf { it.isNotBlank() && !(use == CallUse.Phone && selections.callTts != null) }

    
    private val deskModels: DeskModelAccess by lazy { (context.applicationContext as DeskModelAccess.Owner).deskModelAccess }

    private fun thinkModel(): ChatModel? = deskModels.model(context)

    
    private fun judgeModel(): ChatModel? = ProviderStore.get(context).modelFor(ModelRole.Light)

    
    internal fun standardBrain(
        think: ChatModel,
        system: String,
        tools: List<ToolSpec>,
        background: DeskBackground?,
        judge: ChatModel?,
        recordRequest: Boolean,
    ): LlmBrain = LlmBrain(think, system, tools, background = background, log = { EzerLog.w(TAG, it) }, recordRequest = recordRequest,
        judge = judge ?: think)

    /** The first thing missing, or null when a standard call can start. Reads no secrets. */
    fun blocker(use: CallUse): StandardBlocker? {
        val listen = listenRef(use) ?: return StandardBlocker.NoListenModel
        if (!configured(listen)) return StandardBlocker.ListenNotConfigured
        val speak = speakRef(use) ?: return StandardBlocker.NoSpeakModel
        if (!configured(speak)) return StandardBlocker.SpeakNotConfigured
        if (thinkModel() == null) return StandardBlocker.NoThinkModel
        return null
    }

    private fun configured(ref: VoiceModelRef): Boolean = runCatching {
        val snapshot = environment.catalog.state.value
        val service = snapshot.services.firstOrNull { it.id == ref.serviceId } ?: return false
        snapshot.models.any { it.serviceId == ref.serviceId && it.id == ref.modelId } &&
            environment.accountResolver.credentialsConfigured(service)
    }.getOrDefault(false)

    /**
     * Opens a standard call. [instructions] are the call's own rules (phone policy, or the in-app voice rules);
     * [tools] are offered to the thinking model and surface as function calls. Throws [VoiceModelError] when
     * something is missing. [prior] seeds the thinking model's history with the conversation so far (only when the
     * brain has none yet); [background] is fetched before every model call (the front desk's task board and memory).
     */
    fun open(
        use: CallUse,
        instructions: String,
        tools: List<ToolSpec>,
        language: String?,
        prior: List<Turn> = emptyList(),
        background: DeskBackground? = null,
        meter: ConversationMeter? = null,
        
        planner: TurnPlanner? = null,
        
        ignoreMarks: List<String> = emptyList(),
    ): CascadeVoiceSession {
        blocker(use)?.let { throw VoiceModelError.IncompleteConfig("Standard call is not ready: $it") }
        val listen = listenRef(use)!!
        val speakRef = speakRef(use)!!
        val think = (if (use == CallUse.Phone) deskModels.model(context, effortCap = deskModels.phoneEffortCap) else thinkModel())
            ?: throw VoiceModelError.IncompleteConfig("No chat model")
        val tts = environment.tts.createSpeaker(context, speakRef, TtsCapabilities())
        val listenBackups = listenBackups(listen)
        environment.stt.prewarm(listen)
        val voice = voice(use)
        val speed = VoiceSettings.get(context).state.value.speed.takeIf { it > 0f && it != 1f }
        val system = if (instructions.startsWith(LlmBrain.SPOKEN_STYLE)) instructions else LlmBrain.SPOKEN_STYLE + "\n\n" + instructions
        val brain = standardBrain(think, system, tools, background, judgeModel(), recordRequest = use == CallUse.InApp)
        brain.seed(prior)
        val s = selections
        return CascadeVoiceSession(
            brain = brain,
            listen = { feed -> environment.stt.start(context, listen, language, SttHooks(recorder = feed), listenBackups) },
            speak = { text ->
                val response = tts.synthesize(TtsRequest(text, voice = voice, speed = speed, format = "wav"))
                val wav = Pcm16.parseWav(response.bytes)
                    ?: throw VoiceModelError.Protocol(VoiceErrorCategory.UNSUPPORTED, "Speech is not WAV audio")
                CascadeVoiceSession.PcmAudioOut(Pcm16.toBytes(wav.samples), wav.sampleRate)
            },
            speakStream = if (use == CallUse.Phone) streamSpeaker(speakRef, voice, speed) else null,
            silenceMs = (if (use == CallUse.Phone) minOf(s.silenceMs, PHONE_SILENCE_MS) else s.silenceMs)
                .coerceIn(VoiceSelections.MIN_SILENCE_MS, VoiceSelections.MAX_SILENCE_MS),
            bargeIn = s.bargeIn,
            echoTailMs = if (use == CallUse.Phone) PHONE_ECHO_TAIL_MS else 0L,
            strictTailMs = if (use == CallUse.Phone) PHONE_STRICT_TAIL_MS else 0L,
            listenLevels = if (use == CallUse.Phone) PHONE_LEVELS else null,
            meter = meter,
            planner = planner,
            ignoreMarks = ignoreMarks,
        )
    }

    
    private fun streamSpeaker(ref: VoiceModelRef, voice: String?, speed: Float?): ((String) -> Flow<CascadeVoiceSession.PcmAudioOut>)? {
        if (speed != null) return null
        val tts = runCatching { environment.tts.createSpeaker(context, ref, TtsCapabilities(formats = setOf("wav", "mp3", "pcm"))) }
            .getOrNull() as? StreamingTtsModel ?: return null
        return { text ->
            flow {
                tts.streamAudio(TtsRequest(text, voice = voice, format = "wav")).collect { part ->
                    when (part) {
                        is TtsAudioPart.Pcm -> emit(CascadeVoiceSession.PcmAudioOut(Pcm16.toBytes(Pcm16.downmix(Pcm16.toSamples(part.bytes), part.channels)), part.sampleRate))
                        is TtsAudioPart.Complete -> {
                            val wav = Pcm16.parseWav(part.response.bytes)
                                ?: throw VoiceModelError.Protocol(VoiceErrorCategory.UNSUPPORTED, "Speech is not WAV audio")
                            emit(CascadeVoiceSession.PcmAudioOut(Pcm16.toBytes(wav.samples), wav.sampleRate))
                        }
                    }
                }
            }
        }
    }

    internal companion object {
        const val TAG = "EzerCascade"
        
        const val PHONE_ECHO_TAIL_MS = 600L
        
        
        val PHONE_LEVELS = UtteranceDetector.Levels(start = 0.0008f, keep = 0.00056f, relativeKeep = 0.05f, minFloor = 0.00002f)
        
        const val PHONE_SILENCE_MS = 700
        
        const val PHONE_STRICT_TAIL_MS = 1_500L
    }
}
