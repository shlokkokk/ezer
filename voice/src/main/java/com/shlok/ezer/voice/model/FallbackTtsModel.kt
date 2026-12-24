package com.shlok.ezer.voice.model

import com.shlok.ezer.core.model.StreamingTtsModel
import com.shlok.ezer.core.model.TtsAudioPart
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsModel
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.core.model.TtsResponse
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

internal class FallbackTtsModel(
    private val chain: List<VoiceModelRef>,
    private val first: ResolvedVoiceModel,
    private val resolve: (VoiceModelRef) -> ResolvedVoiceModel,
    private val accounts: VoiceAccountResolver,
    private val create: (ResolvedVoiceModel) -> TtsModel,
    private val head: TtsModel,
) : TtsModel {
    override val name: String get() = head.name
    override val capabilities: TtsCapabilities get() = head.capabilities

    
    private val built = mutableMapOf<Pair<Int, String>, TtsModel>()

    @Synchronized
    private fun modelFor(index: Int, keyed: ResolvedVoiceModel): TtsModel {
        val key = index to keyed.account.credentials.apiKey
        if (index == 0 && keyed.account.credentials.apiKey == first.account.credentials.apiKey) return head
        return built.getOrPut(key) { create(keyed) }
    }

    private fun resolveAt(ref: VoiceModelRef): ResolvedVoiceModel = if (ref == chain.first()) first else resolve(ref)

    private fun TtsRequest.forIndex(index: Int): TtsRequest = if (index == 0) this else copy(voice = null)

    override suspend fun synthesize(request: TtsRequest): TtsResponse =
        VoiceFailover.run(chain, ::resolveAt) { resolved, index ->
            accounts.withPooledKey(resolved) { keyed -> modelFor(index, keyed).synthesize(request.forIndex(index)) }
        }

    
    fun streamAudio(request: TtsRequest): Flow<TtsAudioPart> = flow {
        var started = false
        VoiceFailover.run(chain, ::resolveAt, mayContinue = { !started }) { resolved, index ->
            accounts.withPooledKey(resolved, mayRetry = { !started }) { keyed ->
                val model = modelFor(index, keyed)
                val piece = request.forIndex(index)
                if (model is StreamingTtsModel) {
                    model.streamAudio(piece).collect { part ->
                        started = true
                        emit(part)
                    }
                } else {
                    val response = model.synthesize(piece)
                    started = true
                    emit(TtsAudioPart.Complete(response))
                }
            }
        }
    }

    companion object {
        
        fun of(
            chain: List<VoiceModelRef>,
            first: ResolvedVoiceModel,
            resolve: (VoiceModelRef) -> ResolvedVoiceModel,
            accounts: VoiceAccountResolver,
            create: (ResolvedVoiceModel) -> TtsModel,
        ): TtsModel {
            val head = create(first)
            val model = FallbackTtsModel(chain, first, resolve, accounts, create, head)
            if (head !is StreamingTtsModel) return model
            return object : StreamingTtsModel {
                override val name: String get() = model.name
                override val capabilities: TtsCapabilities get() = model.capabilities
                override suspend fun synthesize(request: TtsRequest): TtsResponse = model.synthesize(request)
                override fun streamAudio(request: TtsRequest): Flow<TtsAudioPart> = model.streamAudio(request)
            }
        }
    }
}
