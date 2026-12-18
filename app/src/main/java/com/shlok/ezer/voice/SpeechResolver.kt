package com.shlok.ezer.voice

import com.shlok.ezer.settings.Provider

data class SystemCapability(val available: Boolean, val onDevice: Boolean, val responsive: Boolean = true) {
    
    val usable get() = available && responsive
}

sealed interface SpeechEngineSpec {
    data class System(val onDevice: Boolean) : SpeechEngineSpec
    data class Provider(val provider: com.shlok.ezer.settings.Provider, val model: String, val method: TranscribeMethod) : SpeechEngineSpec
    data class FunAsr(val url: String, val language: AsrLanguage = AsrLanguage.Auto) : SpeechEngineSpec
    data class Bailian(val model: String, val region: BailianRegion, val workspace: String = "", val language: AsrLanguage = AsrLanguage.Auto) : SpeechEngineSpec
    /** A vendor's own recognition API (upload per utterance). */
    data class Vendor(val model: String) : SpeechEngineSpec
    
    data class OnDevice(val packId: String) : SpeechEngineSpec
    data class Unavailable(val why: Why) : SpeechEngineSpec
    
    enum class Why {
        Off, NoSystemNoModel, SystemGone, SystemNoResponse, SystemFailed, ProviderGone, BailianNotConfigured,
        VoicePackMissing, OnDeviceUnsupported,
    }
}

object SpeechResolver {
    
    fun resolve(
        choice: SpeechChoice,
        system: SystemCapability,
        providers: List<Provider>,
        autoPack: String? = null,
    ): SpeechEngineSpec = when (choice) {
        SpeechChoice.Off -> SpeechEngineSpec.Unavailable(SpeechEngineSpec.Why.Off)
        is SpeechChoice.FunAsr -> SpeechEngineSpec.FunAsr(choice.url, choice.language)
        is SpeechChoice.Bailian -> SpeechEngineSpec.Bailian(choice.model, choice.region, choice.workspace, choice.language)
        SpeechChoice.Auto -> when {
            system.usable -> SpeechEngineSpec.System(system.onDevice)
            autoPack != null -> SpeechEngineSpec.OnDevice(autoPack)
            system.available -> SpeechEngineSpec.Unavailable(SpeechEngineSpec.Why.SystemNoResponse)
            else -> SpeechEngineSpec.Unavailable(SpeechEngineSpec.Why.NoSystemNoModel)
        }
        SpeechChoice.System -> when {
            system.usable -> SpeechEngineSpec.System(system.onDevice)
            system.available -> SpeechEngineSpec.Unavailable(SpeechEngineSpec.Why.SystemNoResponse)
            else -> SpeechEngineSpec.Unavailable(SpeechEngineSpec.Why.SystemGone)
        }
        is SpeechChoice.Provider -> {
            val p = providers.firstOrNull { it.id == choice.providerId }
            when {
                p == null -> SpeechEngineSpec.Unavailable(SpeechEngineSpec.Why.ProviderGone)
                else -> SpeechEngineSpec.Provider(p, choice.model, choice.method)
            }
        }
    }
}
