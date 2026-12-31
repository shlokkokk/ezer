package com.shlok.ezer.voice.model

import com.shlok.ezer.core.engine.agent.model.FailoverPolicy
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.settings.movedFallbacks
import com.shlok.ezer.voice.model.adapters.callProtocol
import kotlinx.coroutines.CancellationException

object VoiceFallbacks {
    
    const val MAX = 3

    
    val UTTERANCE_STT_PROTOCOLS: Set<SttProtocol> = setOf(
        SttProtocol.AudioTranscriptions,
        SttProtocol.ChatInputAudio,
        SttProtocol.GeminiInline,
        SttProtocol.ElevenLabsUpload,
        SttProtocol.DeepgramUpload,
        SttProtocol.AzureShortAudio,
        SttProtocol.BailianQwenAsr,
        SttProtocol.OnDevice,
    )

    
    fun eligible(model: VoiceModel, capability: VoiceCapability): Boolean = when (capability) {
        VoiceCapability.STT -> model.stt?.protocol in UTTERANCE_STT_PROTOCOLS
        VoiceCapability.TTS -> model.tts != null
        VoiceCapability.REALTIME -> model.realtime?.callProtocol()?.supportsInAppCall == true
    }

    
    fun set(chain: List<VoiceModelRef>, slot: Int, ref: VoiceModelRef?): List<VoiceModelRef>? {
        if (slot < 0 || slot >= MAX) return null
        return when {
            ref == null -> if (slot in chain.indices) chain.toMutableList().apply { removeAt(slot) } else chain
            ref in chain -> {
                val rest = chain.filter { it != ref }
                rest.toMutableList().apply { add(minOf(slot, rest.size), ref) }
            }
            slot in chain.indices -> chain.toMutableList().apply { this[slot] = ref }
            chain.size < MAX -> chain + ref
            else -> null
        }
    }

    
    fun moved(chain: List<VoiceModelRef>, from: Int, to: Int): List<VoiceModelRef>? = movedFallbacks(chain, from, to)

    
    fun normalized(
        chain: List<VoiceModelRef>,
        primary: VoiceModelRef?,
        capability: VoiceCapability,
        usable: (VoiceModelRef) -> Boolean,
    ): List<VoiceModelRef> = chain
        .asSequence()
        .distinct()
        .filter { it.capability == capability && it != primary && usable(it) }
        .take(MAX)
        .toList()
}

object VoiceFailover {
    fun canTryNext(error: Throwable): Boolean {
        if (error is CancellationException || error is VoiceModelError.Cancelled) return false
        val modelError = generateSequence(error) { it.cause }.take(8).firstOrNull { it is ModelError }
        if (modelError != null) return FailoverPolicy.canFailover(modelError)
        return when (VoiceModelError.from(error).category) {
            VoiceErrorCategory.TIMEOUT,
            VoiceErrorCategory.NETWORK,
            VoiceErrorCategory.RATE_LIMITED,
            VoiceErrorCategory.AUTH_FAILED,
            VoiceErrorCategory.MISSING_CREDENTIALS,
            VoiceErrorCategory.INCOMPLETE_CONFIG,
            VoiceErrorCategory.SYSTEM_UNAVAILABLE -> true
            VoiceErrorCategory.UNSUPPORTED,
            VoiceErrorCategory.PROTOCOL_ERROR,
            VoiceErrorCategory.CANCELLED -> false
        }
    }

    
    suspend fun <C, M, T> run(
        candidates: List<C>,
        resolve: (C) -> M,
        mayContinue: () -> Boolean = { true },
        attempt: suspend (model: M, index: Int) -> T,
    ): T {
        require(candidates.isNotEmpty())
        var lastAttemptError: Throwable? = null
        var lastConfigError: Throwable? = null
        for ((index, candidate) in candidates.withIndex()) {
            val model = try {
                resolve(candidate)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (index == 0) throw e
                lastConfigError = e
                continue
            }
            try {
                return attempt(model, index)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastAttemptError = e
                if (!canTryNext(e) || !mayContinue()) throw e
            }
        }
        throw lastAttemptError ?: lastConfigError!!
    }
}
