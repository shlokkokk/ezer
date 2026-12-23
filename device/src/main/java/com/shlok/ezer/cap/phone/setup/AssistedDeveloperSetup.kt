package com.shlok.ezer.cap.phone.setup

import android.content.Context
import android.content.Intent
import com.shlok.ezer.cap.phone.PhoneServices
import com.shlok.ezer.cap.phone.a11y.ScreenAccessibility
import com.shlok.ezer.core.device.shell.BuiltinShellFix
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.PhoneSetupFlow
import com.shlok.ezer.cap.phone.shell.SystemIntents

internal enum class AssistOutcome { Done, Stopped, Failed, NeedsComputer }

internal suspend fun runAssistedDeveloperSetup(
    phone: PhoneServices,
    source: Context,
    service: ScreenAccessibility,
    profile: DeveloperOptionsProfile,
): AssistOutcome {
    val outcome = assist(phone, source, service, profile)
    if ((outcome == AssistOutcome.Failed || outcome == AssistOutcome.NeedsComputer) && DeveloperOptionsNavigator.hasForegroundSettings(service)) {
        runCatching { service.startActivity(Intent().setClassName(service, SystemIntents.MAIN_PAGE_CLASS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
    return outcome
}

private suspend fun assist(
    phone: PhoneServices,
    source: Context,
    service: ScreenAccessibility,
    profile: DeveloperOptionsProfile,
): AssistOutcome {
    val app = service.applicationContext
    val resolver = app.contentResolver
    fun canContinue(from: Context) = ScreenAccessibility.instance.value === service &&
        (from !== service || DeveloperOptionsNavigator.hasForegroundSettings(service))

    var from = source
    if (!canContinue(from)) return AssistOutcome.Stopped
    val progress = PhoneSetupProgress(service)
    try {
        if (!runCatching { DeveloperSettings.developerOptions(resolver) }.getOrDefault(false)) {
            val entry = when (profile.start) {
                DeveloperOptionsStart.AboutPhone -> DeveloperSettings.aboutPhone().take(1)
                DeveloperOptionsStart.DeveloperOptions -> DeveloperSettings.developerOptionsPage().take(1)
            }
            if (!openSetupSettings(from, entry) || !DeveloperOptionsNavigator.enable(app, profile, progress::waitingForConfirmation)) return AssistOutcome.Failed
            from = service
        }

        fun needsPairing(): Boolean = when (val status = PhoneSetupFlow.effectiveStatus(phone.shellControl.status.value, phone.pairing.repairing.value)) {
            BuiltinShellStatus.NotPaired -> true
            is BuiltinShellStatus.Failed -> status.reason.duringPairing || status.fix == BuiltinShellFix.RePair
            else -> false
        }
        if (!needsPairing()) return AssistOutcome.Done
        if (!canContinue(from)) return AssistOutcome.Stopped
        if (!runCatching { DeveloperSettings.usbDebugging(resolver) }.getOrDefault(false)) {
            if (!openSetupSettings(from, DeveloperSettings.usbDebuggingPage()) ||
                !DeveloperOptionsNavigator.enableUsbDebugging(app, service, progress::waitingForConfirmation)
            ) return AssistOutcome.Failed
            from = service
        }
        if (!needsPairing()) return AssistOutcome.Done
        if (DeveloperSettings.wirelessDebuggingMissing(resolver)) return AssistOutcome.NeedsComputer
        if (!canContinue(from)) return AssistOutcome.Stopped
        if (!openSetupSettings(from, DeveloperSettings.wirelessDebuggingPage())) return AssistOutcome.Failed
        phone.pairing.begin()
        return if (WirelessPairingNavigator.openPairing(app, profile.wirelessLayout, progress::waitingForConfirmation)) AssistOutcome.Done
            else AssistOutcome.Failed
    } finally {
        progress.close()
    }
}

private fun openSetupSettings(source: Context, intents: List<Intent>): Boolean = intents.any { intent ->
    val target = DeveloperOptionsNavigator.trustedSettingsIntent(source, intent) ?: return@any false
    if (source is ScreenAccessibility) target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { source.startActivity(target) }.isSuccess
}
