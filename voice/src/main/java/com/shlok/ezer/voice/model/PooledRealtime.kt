package com.shlok.ezer.voice.model

import com.shlok.ezer.core.model.KeyRejection
import com.shlok.ezer.voice.CallRealtimeProvider
import com.shlok.ezer.voice.CallRealtimeSession
import com.shlok.ezer.voice.CallVoiceProfile
import com.shlok.ezer.voice.LiveVoiceCredentials
import com.shlok.ezer.voice.LiveVoiceEvent
import com.shlok.ezer.voice.LiveVoiceException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.onEach

/** Live calls take the keys of an account in turn, like chat does: a key that is over its limit or wrong hands over to the next. */
internal suspend fun VoiceAccountResolver.openPooled(
    model: ResolvedVoiceModel, connect: suspend (ResolvedVoiceModel) -> CallRealtimeSession,
): CallRealtimeSession = withPooledKey(model, rejectionOf = ::liveKeyRejection) { keyed ->
    KeyWatchingSession(connect(keyed)) { keyRefused(keyed, it) }
}

/** What a failed live call says about its key. A 403 is about the model, so the key stays in use for others. */
internal fun liveKeyRejection(error: Throwable): KeyRejection? {
    val live = generateSequence(error) { it.cause }.take(MAX_CAUSES).filterIsInstance<LiveVoiceException>().firstOrNull() ?: return null
    return when (live.kind) {
        LiveVoiceException.Kind.AUTH -> if (live.code == 403L) KeyRejection(403, null, record = false) else KeyRejection(401, null)
        LiveVoiceException.Kind.RATE_LIMITED -> KeyRejection(429, null)
        else -> null
    }
}

private const val MAX_CAUSES = 8

/** A limit can also be reached in the middle of a call. */
private class KeyWatchingSession(
    private val session: CallRealtimeSession, private val refused: (KeyRejection) -> Unit,
) : CallRealtimeSession by session {
    override val events: Flow<LiveVoiceEvent> = session.events
        .onEach { if (it is LiveVoiceEvent.Failed) note(it.error) }
        .catch { note(it); throw it }

    private fun note(error: Throwable) { liveKeyRejection(error)?.let(refused) }
}

internal class PooledRealtimeProvider(
    private val model: ResolvedVoiceModel, private val resolver: VoiceAccountResolver, private val registry: VoiceAdapterRegistry,
) : CallRealtimeProvider {
    private val first = registry.realtime(model).create(model)

    override fun validate(profile: CallVoiceProfile, systemPrompt: String, enablePhoneDtmf: Boolean) =
        first.validate(profile, systemPrompt, enablePhoneDtmf)

    override suspend fun connect(
        profile: CallVoiceProfile, credentials: LiveVoiceCredentials, systemPrompt: String, enablePhoneDtmf: Boolean, languageTag: String?,
    ): CallRealtimeSession = resolver.openPooled(model) { keyed ->
        registry.realtime(keyed).create(keyed).connect(profile, credentials, systemPrompt, enablePhoneDtmf, languageTag)
    }
}
