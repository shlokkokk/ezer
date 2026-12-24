package com.shlok.ezer.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.withKeyRotationOnFailure
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.clientHeaders
import com.shlok.ezer.settings.keyRotation
import com.shlok.ezer.settings.providerKeys
import com.shlok.ezer.voice.model.SttProtocol
import com.shlok.ezer.voice.model.SttSelection
import com.shlok.ezer.voice.model.SttSelectionController
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import com.shlok.ezer.voice.model.VoiceModelError
import com.shlok.ezer.voice.model.adapters.SttHooks
import com.shlok.ezer.voice.ondevice.OnDeviceAuto
import com.shlok.ezer.voice.ondevice.OnDeviceCatalog
import kotlinx.coroutines.CancellationException
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.voiceEngine

interface VoiceSource {
    fun spec(): SpeechEngineSpec
    fun start(language: String? = null): SpeechSession
}

class VoiceInput(
    context: Context,
    private val settings: SpeechSettings,
    private val providers: ProviderStore,
    private val transcriber: (Provider) -> Transcriber = { p -> Transcriber(ProviderStore.modelHttp, providers.clientHeaders(p)) },
    private val voiceModels: VoiceModelEnvironment = VoiceModelEnvironment.get(context),
    private val systemCapability: () -> SystemCapability = {
        SystemSpeech.capability(context, settings.systemSilent.value)
    },
    private val systemCompatibility: () -> Boolean = { SystemSpeech.serviceCompatibility() },
    
    private val autoPack: (speechTag: String?) -> String? = { tag -> OnDeviceAuto.installedPack(voiceModels, tag) },
    
    private val appSpeechTag: () -> String = { SystemSpeech.speechTag(AppLanguage.current(context)) },
) : VoiceSource {
    private val context = context.applicationContext

    
    override fun spec(): SpeechEngineSpec {
        if (!voiceModels.stt.migrated) return legacySpec()
        return try {
            migratedSpec(appSpeechTag)
        } catch (error: VoiceModelError) {
            SpeechEngineSpec.Unavailable(onDeviceWhy(error) ?: SpeechEngineSpec.Why.ProviderGone)
        }
    }

    
    private fun onDeviceWhy(error: Throwable): SpeechEngineSpec.Why? = when {
        error is VoiceModelError.PackMissing -> SpeechEngineSpec.Why.VoicePackMissing
        error is VoiceModelError.Unsupported && error.protocol == SttProtocol.OnDevice.name ->
            SpeechEngineSpec.Why.OnDeviceUnsupported
        else -> null
    }

    private fun legacySpec(): SpeechEngineSpec =
        SpeechResolver.resolve(settings.choice.value, systemCapability(), providers.providers.value)

    
    private fun migratedSpec(speechTag: () -> String?): SpeechEngineSpec {
        if (voiceModels.stt.catalog.state.value.error != null) {
            throw VoiceModelError.IncompleteConfig("Voice catalog is not readable")
        }
        return when (val selection = voiceModels.stt.current()) {
            SttSelection.Auto -> {
                val system = systemCapability()
                val pack = if (system.usable) null else autoPack(speechTag())
                SpeechResolver.resolve(SpeechChoice.Auto, system, emptyList(), pack)
            }
            SttSelection.Off -> SpeechEngineSpec.Unavailable(SpeechEngineSpec.Why.Off)
            is SttSelection.Model -> if (selection.ref == SttSelectionController.SYSTEM_STT_REF) {
                SpeechResolver.resolve(SpeechChoice.System, systemCapability(), emptyList())
            } else {
                voiceModels.stt.spec(selection.ref)
            }
        }
    }

    
    override fun start(language: String?): SpeechSession =
        if (voiceModels.stt.migrated) startMigrated(language) else startLegacy(language)

    private fun startMigrated(language: String?): SpeechSession {
        val tag by lazy { language ?: appSpeechTag() }
        val spec = try {
            migratedSpec { tag }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            onDeviceWhy(error)?.let { return FailedSession(SpeechFailure.Unavailable(it)) }
            return FailedSession(SpeechFailure.Provider(VoiceModelError.from(error)))
        }
        if (spec is SpeechEngineSpec.Unavailable) return FailedSession(SpeechFailure.Unavailable(spec.why))
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return FailedSession(SpeechFailure.NoPermission)
        }
        val selection = voiceModels.stt.current()
        val ref = when (selection) {
            SttSelection.Auto -> (spec as? SpeechEngineSpec.OnDevice)?.let { OnDeviceCatalog.ref(it.packId) }
                ?: SttSelectionController.SYSTEM_STT_REF
            SttSelection.Off -> return FailedSession(SpeechFailure.Unavailable(SpeechEngineSpec.Why.Off))
            is SttSelection.Model -> selection.ref
        }
        val hooks = if (ref == SttSelectionController.SYSTEM_STT_REF) {
            SttHooks(
                onNoResponse = settings::noteSystemSilent,
                onAnswered = settings::noteSystemAnswered,
                systemCapability = systemCapability(),
                rememberedService = settings.systemService,
                compatibility = systemCompatibility(),
                serviceWithoutMic = { named, onDevice -> SpeechServiceMic.missing(context, named, onDevice) },
            )
        } else {
            SttHooks()
        }
        return try {
            val backups = if (selection == SttSelection.Auto) emptyList() else voiceModels.stt.backupsFor(ref)
            voiceModels.stt.start(context, ref, tag, hooks, backups)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            FailedSession(SpeechFailure.Provider(VoiceModelError.from(error)))
        }
    }

    private fun startLegacy(language: String?): SpeechSession {
        val spec = legacySpec()
        if (spec is SpeechEngineSpec.Unavailable) return FailedSession(SpeechFailure.Unavailable(spec.why))
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return FailedSession(SpeechFailure.NoPermission)
        }
        val tag = language ?: SystemSpeech.speechTag(AppLanguage.current(context))
        return when (spec) {
            is SpeechEngineSpec.FunAsr -> LiveSpeech(PcmRecorder(streaming = true, unbounded = true), FunAsrProtocol(spec.language), { LiveAsrTransport().connect(spec.url) })
            is SpeechEngineSpec.Bailian -> {
                val key = settings.bailianKey(spec.region)
                    ?: return FailedSession(SpeechFailure.Unavailable(SpeechEngineSpec.Why.BailianNotConfigured))
                LiveSpeech(PcmRecorder(streaming = true, unbounded = true), BailianProtocol(spec.model, spec.language), {
                    LiveAsrTransport().connect(spec.region.endpoint(spec.workspace), mapOf("Authorization" to "Bearer $key"))
                })
            }
            is SpeechEngineSpec.System -> {
                val compatibility = SystemSpeech.serviceCompatibility()
                SystemSpeechSession(
                    context, spec.onDevice, tag,
                    onNoResponse = settings::noteSystemSilent, onAnswered = settings::noteSystemAnswered,
                    attempts = SystemSpeech.attempts(context, settings.systemService, compatibility),
                    compatibility = compatibility,
                    serviceWithoutMic = { named, onDevice -> SpeechServiceMic.missing(context, named, onDevice) },
                )
            }
            is SpeechEngineSpec.Provider -> {
                val iso = SystemSpeech.isoCode(tag)
                ProviderSpeech(PcmRecorder(), { wav ->
                    val provider = providers.provider(spec.provider.id)
                        ?: throw ModelError.BadResponse(S.voiceEngine.unavailableProviderGone)
                    val pool = providers.keyRotation(provider.id)
                    withKeyRotationOnFailure(
                        pool?.nextKey ?: { providers.providerKeys(provider.id).firstOrNull() },
                        pool?.keyLedger,
                    ) { key ->
                        transcriber(provider).transcribe(provider, key, spec.model, spec.method, wav, iso)
                    }
                })
            }
            is SpeechEngineSpec.Unavailable -> FailedSession(SpeechFailure.Unavailable(spec.why))
            // Vendor and on-device recognition exist only in the catalog path; the legacy path never resolves to them.
            is SpeechEngineSpec.Vendor, is SpeechEngineSpec.OnDevice ->
                FailedSession(SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemGone))
        }
    }

    interface Owner {
        val voice: VoiceInput
    }

    companion object {
        fun of(context: Context): VoiceInput = (context.applicationContext as? Owner)?.voice
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement VoiceInput.Owner")
    }
}
