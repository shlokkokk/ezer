package com.shlok.ezer.calls
import com.shlok.ezer.voice.*

import com.shlok.ezer.feature.calls.R
import com.shlok.ezer.voice.cascade.CallUse
import com.shlok.ezer.voice.model.CallEngine
import com.shlok.ezer.voice.model.RealtimeSelectionController
import com.shlok.ezer.voice.model.VoiceErrorCategory
import com.shlok.ezer.voice.model.VoiceModelError
import com.shlok.ezer.voice.model.VoiceModelRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.shlok.ezer.calls.CallRuntime.Companion.STANDARD_PROFILE_ID

fun CallRuntime.activeVoiceProfile(): CallVoiceProfile {
    val config = settings.state.value
    if (standardCalls) {
        val ready = cascade.blocker(CallUse.Phone) == null
        return CallVoiceProfile(id = STANDARD_PROFILE_ID, name = STANDARD_PROFILE_ID, credentialsConfigured = ready, connectionTested = ready)
    }
    if (realtimeController.migrated) {
        val ref = realtimeController.callCurrent()
        if (ref != null) {
            return runCatching { realtimeController.callProfile() }.getOrElse {
                CallVoiceProfile(id = ref.modelId, name = ref.modelId, credentialsConfigured = false, connectionTested = false)
            }
        }
        return CallVoiceProfile(id = config.activeVoiceProfileId, name = app.getString(R.string.calls_voice_default_name), credentialsConfigured = false, connectionTested = false)
    }
    return voiceProfiles.get(config.activeVoiceProfileId) ?: CallVoiceProfile(
        id = config.activeVoiceProfileId,
        name = app.getString(R.string.calls_voice_default_name),
        speaker = config.speaker,
        credentialsConfigured = config.credentialsConfigured,
        connectionTested = config.credentialsConfigured,
    )
}

internal suspend fun CallRuntime.loadVoiceProfiles() {
    if (realtimeController.migrated) {
        syncRealtimeState()
        return
    }
    val ready = withContext(Dispatchers.IO) {
        try {
            voiceProfiles.ensureDefault(settings.state.value.speaker)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }
    if (!ready) return
    val config = settings.state.value
    val profile = voiceProfiles.get(config.activeVoiceProfileId)
    val next = config.copy(credentialsConfigured = profile?.credentialsConfigured == true)
    if (next != config) runCatching { settings.save(next) }
}

/** Mirrors whether the call voice has credentials into [CallSettings] so every gate reads one source. */
internal fun CallRuntime.syncRealtimeState() {
    val ref = callVoiceRef()
    runCatching {
        synchronized(settings) {
            settings.mirrorRealtimeState(
                credentialsConfigured = if (standardCalls) cascade.blocker(CallUse.Phone) == null
                else ref?.let { realtimeController.credentialsConfigured(it) } ?: false,
            )
        }
    }
}

/** Legacy connection path uses the plain provider; after migration the catalog creates it. */
internal fun CallRuntime.realtimeProvider(): CallRealtimeProvider =
    if (realtimeController.migrated) realtimeController.callProvider() else ProfileRealtimeProvider()

suspend fun CallRuntime.selectVoiceProfile(id: String): CallActionResult = onMain {
    if (work != null || lockedDial != null) return@onMain fail(CallMsg.END_CALL_FIRST())
    if (realtimeController.migrated) {
        val profile = voiceProfiles.get(id) ?: return@onMain fail(CallMsg.VOICE_PROFILE_MISSING())
        val ref = RealtimeSelectionController.legacyProfileRef(id, profile.model)
        realtimeController.select(ref)
        settings.save(settings.state.value.copy(credentialsConfigured = realtimeController.credentialsConfigured(ref)))
        publish()
        return@onMain ok(CallMsg.VOICE_PROFILE_SELECTED(profile.name))
    }
    val profile = voiceProfiles.get(id) ?: return@onMain fail(CallMsg.VOICE_PROFILE_MISSING())
    settings.save(settings.state.value.copy(
        activeVoiceProfileId = profile.id,
        speaker = profile.speaker,
        credentialsConfigured = profile.credentialsConfigured,
    ))
    publish()
    ok(CallMsg.VOICE_PROFILE_SELECTED(profile.name))
}

suspend fun CallRuntime.selectCallVoice(ref: VoiceModelRef?, speaker: String = ""): CallActionResult = onMain {
    if (work != null || lockedDial != null) return@onMain fail(CallMsg.END_CALL_FIRST())
    if (!realtimeController.migrated) return@onMain fail(CallMsg.VOICE_NOT_MIGRATED())
    val before = realtimeController.callCurrent()
    try {
        realtimeController.selectForCalls(ref, speaker)
    } catch (_: VoiceModelError) {
        return@onMain fail(CallMsg.VOICE_MODEL_MISSING())
    }
    val now = realtimeController.callCurrent()
    settings.save(settings.state.value.copy(
        credentialsConfigured = now?.let { realtimeController.credentialsConfigured(it) } ?: false,
    ))
    publish()
    ok(if (now == before) CallMsg.PHONE_VOICE_SAVED() else CallMsg.PHONE_VOICE_CHANGED())
}

/**
 * Phone calls' own engine and listen/speak models ([com.shlok.ezer.voice.model.VoiceCatalogStore.setPhoneVoice]);
 * a null [engine] with no models makes phone calls follow the voice settings again, realtime choice included.
 */
suspend fun CallRuntime.selectPhoneVoice(engine: CallEngine?, stt: VoiceModelRef?, tts: VoiceModelRef?, ttsVoice: String = ""): CallActionResult = onMain {
    if (work != null || lockedDial != null) return@onMain fail(CallMsg.END_CALL_FIRST())
    if (!realtimeController.migrated) return@onMain fail(CallMsg.VOICE_NOT_MIGRATED())
    val before = standardCalls to callVoiceRef()
    realtimeController.catalog.setPhoneVoice(engine, stt, tts, ttsVoice)
    if (engine == null && stt == null && tts == null) realtimeController.selectForCalls(null)
    syncRealtimeState()
    val changed = (standardCalls to callVoiceRef()) != before
    publish()
    ok(if (changed) CallMsg.PHONE_VOICE_CHANGED() else CallMsg.PHONE_VOICE_SAVED())
}

suspend fun CallRuntime.saveVoiceProfile(profile: CallVoiceProfile, credentials: LiveVoiceCredentials? = null): CallActionResult = onMain {
    if (work != null || lockedDial != null) return@onMain fail(CallMsg.END_CALL_FIRST())
    if (realtimeController.migrated) {
        val ref = realtimeController.callCurrent() ?: return@onMain fail(CallMsg.PICK_REALTIME_MODEL())
        val model = runCatching { realtimeController.model(ref) }.getOrNull()
            ?: return@onMain fail(CallMsg.VOICE_MODEL_MISSING())
        val binding = model.realtime ?: return@onMain fail(CallMsg.REALTIME_NO_CALL_SUPPORT())
        if (binding.speaker != profile.speaker) {
            realtimeController.catalog.upsertModel(model.copy(realtime = binding.copy(speaker = profile.speaker)))
        }
        publish()
        return@onMain ok(CallMsg.VOICE_PROFILE_SAVED())
    }
    val saved = withContext(Dispatchers.IO) { voiceProfiles.save(profile, credentials) }
    if (settings.state.value.activeVoiceProfileId == saved.id) {
        settings.save(settings.state.value.copy(speaker = saved.speaker, credentialsConfigured = saved.credentialsConfigured))
    }
    publish()
    ok(CallMsg.VOICE_PROFILE_SAVED())
}

suspend fun CallRuntime.deleteVoiceProfile(id: String): CallActionResult = onMain {
    if (work != null || lockedDial != null) return@onMain fail(CallMsg.END_CALL_FIRST())
    if (realtimeController.migrated) return@onMain fail(CallMsg.DELETE_IN_CATALOG())
    withContext(Dispatchers.IO) { voiceProfiles.delete(id, settings.state.value.activeVoiceProfileId) }
    publish()
    ok(CallMsg.VOICE_PROFILE_DELETED())
}

suspend fun CallRuntime.testVoiceProfile(id: String): CallActionResult = onMain {
    if (work != null || lockedDial != null) return@onMain fail(CallMsg.END_CALL_FIRST())
    if (realtimeController.migrated) {
        val legacy = voiceProfiles.get(id) ?: return@onMain fail(CallMsg.VOICE_PROFILE_MISSING())
        val ref = RealtimeSelectionController.legacyProfileRef(id, legacy.model)
        val provider = try {
            realtimeController.provider(ref)
        } catch (e: VoiceModelError) {
            return@onMain fail(CallMsg.VOICE_PROFILE_UNAVAILABLE_CHECK())
        }
        realtimeController.markConnectionTested(ref, false)
        publish()
        val result = try {
            val session = provider.connect(CallVoiceProfile(), LiveVoiceCredentials(), "Connection test. Do not generate speech.")
            session.close()
            realtimeController.markConnectionTested(ref, true)
            if (realtimeController.callCurrent() == ref) publish()
            ok(CallMsg.VOICE_CONNECTED())
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            val reason = when ((error as? VoiceModelError)?.category) {
                VoiceErrorCategory.AUTH_FAILED -> CallMsg.VOICE_AUTH_INVALID()
                VoiceErrorCategory.RATE_LIMITED -> CallMsg.VOICE_RATE_LIMITED()
                VoiceErrorCategory.TIMEOUT -> CallMsg.VOICE_TIMEOUT()
                else -> CallMsg.VOICE_CONNECT_FAILED()
            }
            fail(reason)
        }
        return@onMain result
    }
    val profile = voiceProfiles.get(id) ?: return@onMain fail(CallMsg.VOICE_PROFILE_MISSING())
    val credentials = voiceProfiles.credentials(id) ?: return@onMain fail(CallMsg.CONFIGURE_CREDENTIALS_FIRST())
    voiceProfiles.markConnectionTested(id, false)
    publish()
    try {
        val session = realtimeProvider().connect(profile, credentials, "Connection test. Do not generate speech.")
        session.close()
        voiceProfiles.markConnectionTested(id, true)
        if (settings.state.value.activeVoiceProfileId == id) publish()
        ok(CallMsg.VOICE_CONNECTED())
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        val reason = when ((error as? LiveVoiceException)?.kind) {
            LiveVoiceException.Kind.AUTH -> CallMsg.VOICE_AUTH_INVALID()
            LiveVoiceException.Kind.RATE_LIMITED -> CallMsg.VOICE_RATE_LIMITED()
            LiveVoiceException.Kind.TIMEOUT -> CallMsg.VOICE_TIMEOUT()
            else -> CallMsg.VOICE_CONNECT_FAILED()
        }
        fail(reason)
    }
}
