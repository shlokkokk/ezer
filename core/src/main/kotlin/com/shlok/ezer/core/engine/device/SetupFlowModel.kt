package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.HelperRestart
import com.shlok.ezer.core.device.shell.PairingChannelHealth
import com.shlok.ezer.core.device.shell.PairingDiscovery
import com.shlok.ezer.core.device.shell.PairingNotifyIssue
import com.shlok.ezer.core.device.shell.SetupInputs
import com.shlok.ezer.core.device.shell.SetupPhase
import com.shlok.ezer.core.device.shell.SetupStep
import com.shlok.ezer.core.device.shell.SetupSuspect
import com.shlok.ezer.core.device.shell.SetupView
import com.shlok.ezer.core.device.shell.StepMark

/**
 * Pure state-machine mapping phone setup inputs to step marks, active step, and failure guidance.
 */
object SetupFlowModel {
    const val STALL_MS = 45_000L
    val REVISITABLE = setOf(SetupStep.DeveloperOptions, SetupStep.UsbDebugging, SetupStep.Accessibility, SetupStep.WirelessDebugging)
    val CONFIRMABLE = setOf(SetupStep.DeveloperOptions, SetupStep.UsbDebugging, SetupStep.Accessibility)

    fun order(i: SetupInputs): List<SetupStep> = if (i.accessibilityFirst) {
        listOf(
            SetupStep.Accessibility,
            SetupStep.DeveloperOptions,
            SetupStep.UsbDebugging,
            SetupStep.WirelessDebugging,
            SetupStep.PairingCode,
            SetupStep.Connect,
        )
    } else {
        SetupStep.entries
    }

    fun unavailable(i: SetupInputs): Boolean =
        unavailable(i.developerSettingsMissing, i.wirelessMissing, i.status, i.restart)

    fun unavailable(
        developerSettingsMissing: Boolean,
        wirelessMissing: Boolean,
        status: BuiltinShellStatus,
        restart: HelperRestart,
    ): Boolean {
        if (status == BuiltinShellStatus.Running) return false
        if (restart == HelperRestart.Shizuku || restart == HelperRestart.LocalPort) return false
        return developerSettingsMissing || wirelessMissing
    }

    fun effectiveStatus(status: BuiltinShellStatus, repair: Boolean): BuiltinShellStatus =
        if (repair && status is BuiltinShellStatus.Failed && status.reason == BuiltinShellFailure.KeyUnreadable) {
            BuiltinShellStatus.NotPaired
        } else {
            status
        }

    fun detected(step: SetupStep, i: SetupInputs): Boolean? = when (step) {
        SetupStep.DeveloperOptions -> i.developerOptions
        SetupStep.UsbDebugging -> i.usbDebugging
        SetupStep.Accessibility -> i.accessibility
        SetupStep.WirelessDebugging -> i.wirelessDebugging
        SetupStep.PairingCode -> i.status != BuiltinShellStatus.NotPaired
        SetupStep.Connect -> i.status == BuiltinShellStatus.Running
    }

    fun view(i: SetupInputs): SetupView {
        val eff = effectiveStatus(i.status, i.repair)
        val steps = order(i)
        val marks = LinkedHashMap<SetupStep, StepMark>()
        val portFound = i.discovery is PairingDiscovery.Found

        val notifyIssue = when {
            !i.notificationsAllowed -> PairingNotifyIssue.NotificationsOff
            i.pairingChannel == PairingChannelHealth.Off -> PairingNotifyIssue.ChannelOff
            i.pairingChannel == PairingChannelHealth.Lowered -> PairingNotifyIssue.NotHeadsUp
            else -> null
        }

        if (unavailable(i.developerSettingsMissing, i.wirelessMissing, eff, i.restart)) {
            steps.forEach { marks[it] = if (detected(it, i) == true) StepMark.Done else StepMark.Todo }
            return SetupView(
                phase = SetupPhase.Unavailable,
                marks = marks,
                current = null,
                failure = eff as? BuiltinShellStatus.Failed,
                portFound = portFound,
                notifyIssue = notifyIssue,
                restart = i.restart,
                order = steps,
            )
        }

        if (eff == BuiltinShellStatus.Running) {
            steps.forEach {
                marks[it] = if (it == SetupStep.Accessibility && !i.accessibility) StepMark.Skipped else StepMark.Done
            }
            return SetupView(
                phase = SetupPhase.Success,
                marks = marks,
                current = null,
                portFound = portFound,
                notifyIssue = notifyIssue,
                restart = i.restart,
                order = steps,
            )
        }

        var current: SetupStep? = i.revisit?.takeIf { it in REVISITABLE }
        val revisiting = current != null

        if (current == null) {
            for (step in steps) {
                val done = when (step) {
                    SetupStep.Accessibility -> i.accessibility || i.accessibilitySkipped
                    SetupStep.DeveloperOptions -> i.developerOptions || step in i.confirmed
                    SetupStep.UsbDebugging -> i.usbDebugging || step in i.confirmed
                    SetupStep.WirelessDebugging -> i.wirelessDebugging == true || eff == BuiltinShellStatus.Connecting
                    SetupStep.PairingCode -> eff != BuiltinShellStatus.NotPaired && eff != BuiltinShellStatus.WirelessDebuggingOff &&
                        !(eff is BuiltinShellStatus.Failed && eff.reason.duringPairing)
                    SetupStep.Connect -> false
                }
                if (!done) {
                    current = step
                    break
                }
            }
        }

        val rawFailed = eff as? BuiltinShellStatus.Failed
        val showFailure = rawFailed != null && (!i.repair || !rawFailed.reason.duringPairing) &&
            (current == SetupStep.PairingCode || current == SetupStep.Connect)
        val failed = if (showFailure) rawFailed else null
        val phase = when {
            showFailure -> SetupPhase.Failed
            current == SetupStep.Connect -> SetupPhase.Working
            else -> SetupPhase.Guide
        }

        var seenCurrent = false
        for (step in steps) {
            marks[step] = when {
                step == SetupStep.Accessibility && i.accessibilitySkipped && !i.accessibility && step != current -> StepMark.Skipped
                step == current -> {
                    seenCurrent = true
                    if (phase == SetupPhase.Failed) StepMark.Failed else StepMark.Current
                }
                !seenCurrent -> StepMark.Done
                else -> StepMark.Todo
            }
        }

        val base = SetupView(
            phase = phase,
            marks = marks,
            current = if (phase == SetupPhase.Working) null else current,
            failure = failed,
            portFound = portFound,
            notifyIssue = notifyIssue,
            autoRead = current == SetupStep.PairingCode && notifyIssue == null,
            showAppInfo = i.restrictedSettings && current == SetupStep.Accessibility,
            revisiting = revisiting,
            usbFallback = i.usbAsked || failed?.reason == BuiltinShellFailure.UsbHelperStopped ||
                failed?.reason == BuiltinShellFailure.ConnectFailed,
            restart = i.restart,
            canConfirmAccessibility = current == SetupStep.Accessibility && i.accessibilityConfirmationPending,
            order = steps,
        )
        val suspectStep = if (i.stalledMs >= STALL_MS) stallPoint(base) else null
        return if (suspectStep != null) {
            base.copy(suspect = SetupSuspect(suspectStep, unreadable = detected(suspectStep, i) == null))
        } else {
            base
        }
    }

    fun stallPoint(v: SetupView): SetupStep? = v.current?.takeIf { it in REVISITABLE }
}
