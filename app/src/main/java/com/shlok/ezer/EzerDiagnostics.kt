package com.shlok.ezer

import android.content.Context
import com.shlok.ezer.about.Diagnostics
import com.shlok.ezer.about.DiagnosticsCollector
import com.shlok.ezer.about.DiagnosticsSnapshot
import com.shlok.ezer.core.device.shell.SetupInputs
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.SystemStatus
import com.shlok.ezer.voice.ServiceMic
import com.shlok.ezer.voice.SpeechChoice
import com.shlok.ezer.voice.SpeechServiceMic
import com.shlok.ezer.voice.SpeechSettings
import com.shlok.ezer.voice.SystemSpeech

/** The full diagnostics text, with the parts each feature owns. */
internal fun renderDiagnostics(context: Context, status: SystemStatus, setup: SetupInputs? = null): String =
    Diagnostics.render(DiagnosticsCollector.collect(context, status, speechDiagnostics(context.applicationContext), setup))

private fun speechDiagnostics(app: Context): DiagnosticsSnapshot.Speech? = runCatching {
    val settings = SpeechSettings.of(app)
    val cap = SystemSpeech.capability(app, settings.systemSilent.value)
    val choice = when (val c = settings.choice.value) {
        SpeechChoice.Auto -> "auto"
        SpeechChoice.System -> "system"
        SpeechChoice.Off -> "off"
        is SpeechChoice.FunAsr -> "funasr-ws @ ${Diagnostics.host(c.url)}"
        is SpeechChoice.Bailian -> "bailian-asr / ${c.model} / ${c.region.name}" + if (c.workspace.isNotEmpty()) " / workspace" else ""
        is SpeechChoice.Provider -> c.model + (ProviderStore.get(app).providers.value.firstOrNull { it.id == c.providerId }?.let { " @ ${Diagnostics.host(it.baseUrl)}" } ?: " (provider removed)")
    }
    DiagnosticsSnapshot.Speech(
        choice = choice,
        systemAvailable = cap.available,
        onDevice = cap.onDevice,
        silent = settings.systemSilent.value,
        remembered = settings.systemService,
        services = SystemSpeech.services(app).map { svc ->
            val mic = when (SpeechServiceMic.state(app, svc.component.substringBefore('/'))) {
                ServiceMic.Granted -> "granted"
                ServiceMic.Missing -> "NOT granted"
                ServiceMic.NotRequested -> "not requested"
                ServiceMic.Unknown -> "unknown"
            }
            svc.component + (if (svc.open) "" else " (not exported)") + (svc.permission?.let { " needs $it" } ?: "") + ", its own mic permission: $mic"
        },
        defaultService = SpeechServiceMic.defaultService(app)?.flattenToShortString(),
    )
}.getOrNull()
