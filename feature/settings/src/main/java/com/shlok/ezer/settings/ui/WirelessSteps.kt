package com.shlok.ezer.settings.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.shlok.ezer.cap.phone.setup.PhoneSetupCopy
import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellFix
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.HelperRestart
import com.shlok.ezer.core.device.shell.SetupStep
import com.shlok.ezer.core.device.shell.StepMark
import com.shlok.ezer.settings.SystemStatus
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

class WirelessActions(
    /** The guided setup. It turns on what it can by itself and takes the pairing code. */
    val onGuided: () -> Unit = {},
    val onPairAgain: () -> Unit = {},
    val onFix: (Fix) -> Unit = {},
)

/** Accessibility is not one of them: pairing works without it. */
internal val WIRELESS_STEPS = listOf(
    SetupStep.DeveloperOptions, SetupStep.UsbDebugging, SetupStep.WirelessDebugging, SetupStep.PairingCode, SetupStep.Connect,
)

internal val SystemStatus.connectedWirelessly: Boolean
    get() = builtinShell == BuiltinShellStatus.Running && !shizuku.ready && !rootStart &&
        (helperRestart == HelperRestart.Wireless || helperRestart == HelperRestart.None)

internal val SystemStatus.pairedWirelessly: Boolean get() = wirelessPaired ?: (builtinShell != BuiltinShellStatus.NotPaired)

/** The step to do now, or null once Ezer is connected this way. A switch that was turned off later comes back as the step to do. */
internal fun currentWirelessStep(s: SystemStatus): SetupStep? {
    val failed = s.builtinShell as? BuiltinShellStatus.Failed
    return when {
        s.connectedWirelessly -> null
        !s.developerOptions -> SetupStep.DeveloperOptions
        !s.usbDebugging -> SetupStep.UsbDebugging
        !s.wirelessDebugging -> SetupStep.WirelessDebugging
        !s.pairedWirelessly || failed?.reason?.duringPairing == true || failed?.fix == BuiltinShellFix.RePair -> SetupStep.PairingCode
        else -> SetupStep.Connect
    }
}

/** What went wrong on another way of connecting is not a wireless problem. */
private val OTHER_WAYS = PhoneSetupCopy.SHIZUKU_FAILURES + PhoneSetupCopy.ROOT_FAILURES + BuiltinShellFailure.UsbHelperStopped

/** The way from a phone with nothing turned on to a helper connected over wireless debugging. */
@Composable
internal fun WirelessSteps(status: SystemStatus, actions: WirelessActions) {
    val now = currentWirelessStep(status)
    val failed = (status.builtinShell as? BuiltinShellStatus.Failed)
        ?.takeIf { (now == SetupStep.PairingCode || now == SetupStep.Connect) && it.reason !in OTHER_WAYS }
    ConnectionSteps("wireless-steps") {
        if (status.wirelessDebuggingMissing) {
            StepLine(S.settings.phoneWirelessMissing)
            return@ConnectionSteps
        }
        WIRELESS_STEPS.forEachIndexed { i, step ->
            val at = WIRELESS_STEPS.indexOf(now)
            val mark = when {
                now == null || i < at -> StepMark.Done
                i > at -> StepMark.Todo
                failed != null -> StepMark.Failed
                else -> StepMark.Current
            }
            val copy = PhoneSetupCopy.step(step)
            ConnectionStep(i + 1, if (step == SetupStep.Connect && mark == StepMark.Done) copy.done else copy.title, mark, "wireless-step-${step.name}") {
                if (failed != null) PhoneSetupCopy.failure(failed.reason).let { StepLine(it.title); StepLine(it.body) }
                else {
                    StepLine(if (step == SetupStep.Connect && status.builtinShell == BuiltinShellStatus.Running) S.settings.phoneWirelessOtherWay else copy.body)
                    if (step == SetupStep.PairingCode) StepLine(S.settings.phoneWirelessPairCode)
                }
                StepButtons {
                    if (step == SetupStep.Connect) {
                        if (failed != null) StepButton(PhoneSetupCopy.fixLabel(failed.fix), "wireless-fix", ButtonKind.Primary) { actions.onFix(fixFor(failed.fix)) }
                    } else {
                        StepButton(S.settings.phoneWirelessGuided, "wireless-guided", ButtonKind.Primary, if (failed != null) actions.onPairAgain else actions.onGuided)
                        // The pairing code is taken by the guided setup, so that step has no page to open by hand.
                        manualFix(step)?.let { fix -> StepButton(S.settings.phoneShizukuSettings, "wireless-settings", ButtonKind.Tonal) { actions.onFix(fix) } }
                    }
                }
            }
        }
        Text(S.settings.phoneWirelessRestartNote, Modifier.padding(start = StepTextStart, top = 12.dp), style = EzerType.Caption, color = EzerTheme.colors.ink3)
        if (status.pairedWirelessly && now != SetupStep.PairingCode) {
            StepButtons(Modifier.padding(start = StepTextStart)) { StepButton(PhoneSetupCopy.REPAIR, "wireless-pair-again", ButtonKind.Tonal, actions.onPairAgain) }
        }
    }
}

private fun manualFix(step: SetupStep): Fix? = when (step) {
    SetupStep.DeveloperOptions -> Fix.OpenAboutPhone
    SetupStep.UsbDebugging -> Fix.OpenUsbDebugging
    SetupStep.WirelessDebugging -> Fix.OpenDeveloperOptions
    else -> null
}

private fun fixFor(fix: BuiltinShellFix): Fix = when (fix) {
    BuiltinShellFix.Retry -> Fix.RetryPhoneHelper
    BuiltinShellFix.RePair -> Fix.RepairPhoneHelper
    BuiltinShellFix.OpenWifi -> Fix.OpenWifi
    BuiltinShellFix.OpenWirelessDebugging -> Fix.OpenWirelessDebugging
    // Belongs to starting from a computer, see OTHER_WAYS.
    BuiltinShellFix.RunUsbCommand -> Fix.RetryPhoneHelper
}
