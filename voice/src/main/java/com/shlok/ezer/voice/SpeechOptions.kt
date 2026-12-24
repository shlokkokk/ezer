package com.shlok.ezer.voice

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.voiceEngine

object SpeechOptions {
    
    data class Group(val provider: Provider, val models: List<String>)

    
    fun groups(providers: List<Provider>): List<Group> =
        providers.filter(Transcriber::supports).map { provider ->
            Group(provider, provider.models.orEmpty().map { it.id })
        }

    
    data class Summary(val title: String, val sub: String?, val subOk: Boolean)

    fun summary(choice: SpeechChoice, system: SystemCapability, providers: List<Provider>): Summary {
        val unset = Summary(S.design.settingsNotSet, null, false)
        val silent = Summary(S.voiceEngine.speechSystem, S.voiceEngine.speechSystemSilent, false)
        return when (choice) {
            SpeechChoice.Off -> Summary(S.design.modelsOff, null, false)
            is SpeechChoice.FunAsr -> Summary(S.voiceEngine.speechFunasrModel, FunAsrProtocol.hostOf(choice.url), false)
            is SpeechChoice.Bailian -> Summary(
                choice.model,
                S.voiceEngine.speechBailianProvider + " · " + S.voiceEngine.speechBailianSingapore,
                false,
            )
            SpeechChoice.Auto -> when {
                system.usable -> systemSummary(system)
                system.available -> silent
                else -> unset
            }
            SpeechChoice.System -> when {
                system.usable -> systemSummary(system)
                system.available -> silent
                else -> Summary(S.voiceEngine.speechSystem, S.voiceEngine.speechSystemGone, false)
            }
            is SpeechChoice.Provider -> {
                val p = providers.firstOrNull { it.id == choice.providerId } ?: return unset
                Summary(choice.model, p.name, false)
            }
        }
    }

    
    fun probeFailure(e: Throwable): String = when {
        e is ModelError.Auth || e is LiveAsrError && e.auth -> S.voiceEngine.speechLiveAuth
        e is LiveAsrError -> S.voiceEngine.speechLiveRefused(code = e.code)
        e is ModelError.RateLimited -> S.voiceEngine.speechLiveRefused(code = "429")
        e is ModelError.Server -> S.voiceEngine.speechLiveRefused(code = e.status.toString())
        else -> S.voiceEngine.speechLiveUnreachable
    }

    private fun systemSummary(system: SystemCapability) = Summary(
        S.voiceEngine.speechSystem,
        if (system.onDevice) S.voiceEngine.speechSystemOffline else S.voiceEngine.speechSystemOnline,
        subOk = system.onDevice,
    )
}
