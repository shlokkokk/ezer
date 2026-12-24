package com.shlok.ezer.voice.model

import android.content.Context
import com.shlok.ezer.voice.SpeechChoice
import com.shlok.ezer.voice.SpeechEngineSpec
import com.shlok.ezer.voice.SpeechSession
import com.shlok.ezer.voice.PcmRecorder
import com.shlok.ezer.voice.ProviderSpeech
import com.shlok.ezer.voice.model.adapters.SttHooks
import com.shlok.ezer.voice.model.adapters.UtteranceTranscribe
import com.shlok.ezer.voice.model.adapters.categorizedSession
import kotlinx.coroutines.withTimeoutOrNull
import com.shlok.ezer.core.model.ModelError
import java.net.SocketTimeoutException

/** Reads and writes only STT selection; resolution and protocol work happen when recognition is actually used. */
class SttSelectionController(private val environment: VoiceModelEnvironment) {
    val catalog: VoiceCatalogStore get() = environment.catalog
    internal val accounts: VoiceAccountResolver get() = environment.accountResolver
    val migrated: Boolean get() = environment.catalog.state.value.legacyMigrationComplete

    fun current(): SttSelection = environment.catalog.state.value.selections.stt

    fun select(choice: SpeechChoice) {
        val selection = when (choice) {
            SpeechChoice.Auto -> SttSelection.Auto
            SpeechChoice.Off -> SttSelection.Off
            SpeechChoice.System -> SttSelection.Model(SYSTEM_STT_REF)
            else -> throw IllegalArgumentException("Select a catalog model ref for this STT choice")
        }
        environment.catalog.setSttSelection(selection)
    }

    fun select(ref: VoiceModelRef) {
        environment.catalog.setSttSelection(SttSelection.Model(ref))
    }

    fun requireModel(ref: VoiceModelRef): ResolvedVoiceModel {
        if (ref == SYSTEM_STT_REF) {
            return environment.accountResolver.resolve(SYSTEM_STT_SERVICE, SYSTEM_STT_MODEL)
        }
        val snapshot = environment.catalog.state.value
        if (snapshot.error != null) throw VoiceModelError.IncompleteConfig("Voice catalog is not readable")
        if (ref.capability != VoiceCapability.STT) throw VoiceModelError.Unsupported(VoiceCapability.STT)
        val model = snapshot.models.firstOrNull { it.serviceId == ref.serviceId && it.id == ref.modelId }
            ?: throw VoiceModelError.IncompleteConfig("Selected STT model is not registered")
        if (model.stt == null) throw VoiceModelError.Unsupported(VoiceCapability.STT)
        val service = snapshot.services.firstOrNull { it.id == model.serviceId }
            ?: throw VoiceModelError.IncompleteConfig("Selected STT service is not registered")
        return environment.accountResolver.resolve(service, model)
    }

    fun spec(ref: VoiceModelRef): SpeechEngineSpec = spec(requireModel(ref))

    internal fun spec(model: ResolvedVoiceModel): SpeechEngineSpec = environment.registry.stt(model).spec(model)

    
    fun start(
        context: Context,
        ref: VoiceModelRef,
        language: String?,
        hooks: SttHooks,
        backups: List<VoiceModelRef> = emptyList(),
    ): SpeechSession {
        val model = requireModel(ref)
        val adapter = environment.registry.stt(model)
        val chained = VoiceFallbacks.eligible(model.model, VoiceCapability.STT) &&
            (backups.isNotEmpty() || environment.accountResolver.pooled(model))
        if (!chained) return adapter.start(context, model, spokenLanguage(model, language), hooks)
        adapter.spec(model)
        adapter.prewarm(model)
        val candidates = listOf(ref) + backups.filter { it != ref }.take(VoiceFallbacks.MAX)
        val onDeviceBudgetMs = if (hooks.recorder != null && candidates.size > 1) CALL_ON_DEVICE_BUDGET_MS else null
        val transcribe = transcribeChain(context, candidates, language, first = model, onDeviceBudgetMs = onDeviceBudgetMs)
        val timeoutMs = if (candidates.any { isOnDevice(it) }) Long.MAX_VALUE
        else ProviderSpeech.TRANSCRIBE_TIMEOUT_MS * candidates.size
        return categorizedSession {
            ProviderSpeech(hooks.recorder ?: PcmRecorder(), transcribe, timeoutMs = timeoutMs)
        }
    }

    
    internal fun transcribeChain(
        context: Context,
        candidates: List<VoiceModelRef>,
        language: String?,
        first: ResolvedVoiceModel? = null,
        attemptTimeoutMs: Long = ProviderSpeech.TRANSCRIBE_TIMEOUT_MS,
        
        onDeviceBudgetMs: Long? = null,
    ): UtteranceTranscribe = { wav ->
        VoiceFailover.run(
            candidates,
            resolve = { candidate ->
                val resolved = if (candidate == candidates.first() && first != null) first else requireModel(candidate)
                if (!VoiceFallbacks.eligible(resolved.model, VoiceCapability.STT)) {
                    throw VoiceModelError.Unsupported(VoiceCapability.STT, resolved.model.stt?.protocol?.name)
                }
                resolved
            },
        ) { resolved, _ ->
            environment.accountResolver.withPooledKey(resolved) { keyed ->
                val transcribe = environment.registry.stt(keyed).utterance(context, keyed, spokenLanguage(keyed, language))
                    ?: throw VoiceModelError.Unsupported(VoiceCapability.STT, keyed.model.stt?.protocol?.name)
                if (keyed.model.stt?.protocol == SttProtocol.OnDevice) {
                    if (onDeviceBudgetMs == null) transcribe(wav)
                    else withTimeoutOrNull(onDeviceBudgetMs) { transcribe(wav) }
                        ?: throw VoiceModelError.OnDeviceFailed("On-device recognition took longer than $onDeviceBudgetMs ms in a call")
                } else {
                    withTimeoutOrNull(attemptTimeoutMs) { transcribe(wav) }
                        ?: throw ModelError.Network(SocketTimeoutException("transcription timed out"))
                }
            }
        }
    }

    
    fun prewarm(ref: VoiceModelRef) {
        val model = runCatching { requireModel(ref) }.getOrNull() ?: return
        runCatching { environment.registry.stt(model).prewarm(model) }
    }

    private fun isOnDevice(ref: VoiceModelRef): Boolean =
        environment.catalog.state.value.models.firstOrNull { it.serviceId == ref.serviceId && it.id == ref.modelId }
            ?.stt?.protocol == SttProtocol.OnDevice

    
    private fun spokenLanguage(model: ResolvedVoiceModel, language: String?): String? {
        val binding = model.model.stt ?: throw VoiceModelError.Unsupported(VoiceCapability.STT)
        return when (binding.protocol) {
            in SERVICE_LANGUAGE_PROTOCOLS -> binding.language
            in EXPLICIT_ASR_LANGUAGE_PROTOCOLS -> binding.language.ifBlank { null } ?: language
            else -> language
        }
    }

    
    fun backupsFor(ref: VoiceModelRef): List<VoiceModelRef> {
        val snapshot = environment.catalog.state.value
        val selections = snapshot.selections
        if ((selections.stt as? SttSelection.Model)?.ref != ref) return emptyList()
        val head = snapshot.models.firstOrNull { it.serviceId == ref.serviceId && it.id == ref.modelId } ?: return emptyList()
        if (!VoiceFallbacks.eligible(head, VoiceCapability.STT)) return emptyList()
        return selections.sttFallbacks
    }

    /** The model that transcribes an existing file first, or null when none can. */
    fun batchModel(): ResolvedVoiceModel? = batchModels().firstOrNull()

    /**
     * The chosen model and its backups, as far as they can transcribe an existing file: system and streaming models cannot.
     * A backup that is gone is left out. The chosen model being gone is only an error when no backup is left.
     */
    fun batchModels(): List<ResolvedVoiceModel> {
        if (!migrated) return emptyList()
        val chosen = (current() as? SttSelection.Model)?.ref ?: return emptyList()
        val tried = (listOf(chosen) + catalog.state.value.selections.sttFallbacks).distinct().map { runCatching { requireModel(it) } }
        val able = tried.mapNotNull { it.getOrNull() }.filter { it.model.stt?.protocol in BATCH_PROTOCOLS }
        if (able.isEmpty()) tried.first().getOrThrow()
        return able
    }

    companion object {
        
        const val CALL_ON_DEVICE_BUDGET_MS = 2_500L
        val SYSTEM_STT_REF = VoiceModelRef("android-system", "system-stt", VoiceCapability.STT)
        val SYSTEM_STT_SERVICE = VoiceService("android-system", "Android", VoiceAccount.None)
        val SYSTEM_STT_MODEL = VoiceModel(
            serviceId = "android-system",
            id = "system-stt",
            displayName = "Android system speech recognition",
            stt = SttBinding(SttProtocol.AndroidSystem),
        )

        private val BATCH_PROTOCOLS = setOf(
            SttProtocol.AudioTranscriptions,
            SttProtocol.ChatInputAudio,
            SttProtocol.GeminiInline,
        )
        /** The service's own language setting decides, blank meaning automatic; the app language is never used. */
        private val SERVICE_LANGUAGE_PROTOCOLS = setOf(SttProtocol.FunAsrStreaming)

        /** A language set on the binding wins; blank follows the caller's language. */
        private val EXPLICIT_ASR_LANGUAGE_PROTOCOLS = setOf(SttProtocol.BailianStreaming)
    }
}
