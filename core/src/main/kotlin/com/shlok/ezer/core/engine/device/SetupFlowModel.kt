package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellFix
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

/** What the setup screen shows. A pure function of what is known about the phone. */
object SetupFlowModel {
    const val STALL_MS = 45_000L
    val REVISITABLE: Set<SetupStep> = SetupStep.entries.toSet() - SetupStep.Connect
    /** "I have done this" is believed for these. The accessibility service reports by itself. */
    val CONFIRMABLE: Set<SetupStep> = setOf(SetupStep.DeveloperOptions, SetupStep.UsbDebugging, SetupStep.WirelessDebugging)

    fun order(i: SetupInputs): List<SetupStep> =
        if (i.accessibilityFirst) SetupStep.entries.sortedBy { it != SetupStep.Accessibility } else SetupStep.entries

    fun unavailable(i: SetupInputs): Boolean =
        unavailable(i.developerSettingsMissing, i.wirelessMissing, i.status, i.restart)

    /** No way in at all: neither settings page exists and nothing else could start the helper. */
    fun unavailable(
        developerSettingsMissing: Boolean,
        wirelessMissing: Boolean,
        status: BuiltinShellStatus,
        restart: HelperRestart,
    ): Boolean = developerSettingsMissing && wirelessMissing && restart == HelperRestart.None &&
        status != BuiltinShellStatus.Running && status != BuiltinShellStatus.Connecting

    /** While the user pairs again, the old state is of no interest until the new connection starts. */
    fun effectiveStatus(status: BuiltinShellStatus, repair: Boolean): BuiltinShellStatus =
        if ((repair && status != BuiltinShellStatus.Connecting) || (status is BuiltinShellStatus.Failed && status.reason.shizukuOnly))
            BuiltinShellStatus.NotPaired else status

    /** Null means that the phone does not say. */
    fun detected(step: SetupStep, i: SetupInputs): Boolean? = when (step) {
        SetupStep.DeveloperOptions -> i.developerOptions
        SetupStep.UsbDebugging -> i.usbDebugging
        SetupStep.Accessibility -> i.accessibility
        SetupStep.WirelessDebugging -> i.wirelessDebugging
        SetupStep.PairingCode, SetupStep.Connect -> null
    }

    /** How far the setup has come, before the user looks back at an earlier step. Without a [step] it is over. */
    private class Reached(val phase: SetupPhase, val step: SetupStep?)

    private fun reached(i: SetupInputs, status: BuiltinShellStatus): Reached {
        if (status == BuiltinShellStatus.Running) return Reached(SetupPhase.Success, null)
        if (unavailable(i)) return Reached(SetupPhase.Unavailable, null)
        order(i).firstOrNull { blocks(it, i, status) }?.let { return Reached(SetupPhase.Guide, it) }
        return when (status) {
            BuiltinShellStatus.NotPaired -> Reached(SetupPhase.Guide, SetupStep.PairingCode)
            BuiltinShellStatus.WirelessDebuggingOff -> when {
                // The switch is on again and only the status is late.
                i.wirelessDebugging == true -> Reached(SetupPhase.Working, SetupStep.Connect)
                SetupStep.WirelessDebugging in i.confirmed -> Reached(SetupPhase.Failed, SetupStep.Connect)
                else -> Reached(SetupPhase.Guide, SetupStep.WirelessDebugging)
            }
            is BuiltinShellStatus.Failed ->
                Reached(SetupPhase.Failed, if (status.fix == BuiltinShellFix.RePair) SetupStep.PairingCode else SetupStep.Connect)
            else -> Reached(SetupPhase.Working, SetupStep.Connect)
        }
    }

    private fun blocks(step: SetupStep, i: SetupInputs, status: BuiltinShellStatus): Boolean = when (step) {
        SetupStep.Accessibility -> i.accessibilityFirst && i.accessibilityConfirmationPending ||
            !i.accessibility && !i.accessibilitySkipped && step !in i.confirmed
        // Nobody needs the switch while a start is under way or when the helper comes over USB.
        SetupStep.WirelessDebugging -> i.wirelessDebugging == false && step !in i.confirmed &&
            status != BuiltinShellStatus.Connecting && status.reason != BuiltinShellFailure.UsbHelperStopped
        else -> detected(step, i) == false && step !in i.confirmed
    }

    fun view(i: SetupInputs): SetupView {
        val status = effectiveStatus(i.status, i.repair)
        val order = order(i)
        val reached = reached(i, status)
        val back = i.revisit?.takeIf { it in REVISITABLE && mayGoBack(it, reached, order, status) }
        val phase = if (back != null) SetupPhase.Guide else reached.phase
        val current = back ?: reached.step.takeIf { phase != SetupPhase.Working }
        val failure = (status as? BuiltinShellStatus.Failed)?.takeIf { phase == SetupPhase.Failed }
        val suspect = if (phase == SetupPhase.Failed) suspect(i, failure?.reason) else null
        val pairing = current == SetupStep.PairingCode
        val portFound = pairing && i.discovery is PairingDiscovery.Found
        val usbHelps = i.wirelessMissing || i.usbAsked ||
            i.stalledMs >= STALL_MS && stallPoint(phase, current, portFound) != null ||
            phase == SetupPhase.Failed && (failure == null || failure.reason in USB_HELPS || suspect?.step == SetupStep.WirelessDebugging)
        return SetupView(
            phase = phase,
            marks = SetupStep.entries.associateWith { mark(it, back, reached, order, i) },
            current = current,
            failure = failure,
            portFound = portFound,
            notifyIssue = if (pairing) notifyIssue(i) else null,
            autoRead = pairing && i.accessibility,
            showAppInfo = current == SetupStep.Accessibility && i.restrictedSettings,
            suspect = suspect,
            revisiting = back != null,
            usbFallback = usbHelps && (phase == SetupPhase.Working || current in LATE),
            restart = i.restart,
            canConfirmAccessibility = current == SetupStep.Accessibility && i.accessibility &&
                i.accessibilityFirst && i.accessibilityConfirmationPending,
            order = order,
        )
    }

    /** Never past the step that blocks, and not while a start is under way. */
    private fun mayGoBack(step: SetupStep, reached: Reached, order: List<SetupStep>, status: BuiltinShellStatus): Boolean =
        reached.step != null && status != BuiltinShellStatus.Connecting &&
            (reached.phase != SetupPhase.Guide || order.indexOf(step) <= order.indexOf(reached.step))

    private fun mark(step: SetupStep, back: SetupStep?, reached: Reached, order: List<SetupStep>, i: SetupInputs): StepMark {
        val far = when {
            reached.step != null -> order.indexOf(reached.step)
            reached.phase == SetupPhase.Success -> order.size
            else -> -1
        }
        val here = order.indexOf(step)
        return when {
            step == back -> StepMark.Current
            here == far && reached.phase == SetupPhase.Failed -> StepMark.Failed
            here == far && back == null -> StepMark.Current
            here >= far -> StepMark.Todo
            step == SetupStep.Accessibility && !i.accessibility && step !in i.confirmed -> StepMark.Skipped
            step in WIRELESS_ONLY && i.restart in WITHOUT_WIRELESS -> StepMark.Skipped
            else -> StepMark.Done
        }
    }

    /** The setting that most likely broke a connection for which adb gives no reason. */
    private fun suspect(i: SetupInputs, reason: BuiltinShellFailure?): SetupSuspect? = when {
        reason != null && reason !in SAYS_LITTLE -> null
        reason != null && !i.developerOptions -> SetupSuspect(SetupStep.DeveloperOptions, unreadable = false)
        i.wirelessDebugging != true -> SetupSuspect(SetupStep.WirelessDebugging, unreadable = i.wirelessDebugging == null)
        else -> null
    }

    private fun notifyIssue(i: SetupInputs): PairingNotifyIssue? = when {
        !i.notificationsAllowed -> PairingNotifyIssue.NotificationsOff
        i.pairingChannel == PairingChannelHealth.Off -> PairingNotifyIssue.ChannelOff
        i.pairingChannel == PairingChannelHealth.Lowered -> PairingNotifyIssue.NotHeadsUp
        else -> null
    }

    /** Where waiting too long says that something is wrong. On the earlier steps the user is just busy. */
    fun stallPoint(v: SetupView): SetupStep? = stallPoint(v.phase, v.current, v.portFound)

    private fun stallPoint(phase: SetupPhase, current: SetupStep?, portFound: Boolean): SetupStep? = when {
        phase == SetupPhase.Working -> SetupStep.Connect
        phase != SetupPhase.Guide || current == SetupStep.PairingCode && portFound -> null
        else -> current.takeIf { it in LATE }
    }

    private val BuiltinShellStatus.reason get() = (this as? BuiltinShellStatus.Failed)?.reason
    private val WIRELESS_ONLY = setOf(SetupStep.WirelessDebugging, SetupStep.PairingCode)
    private val LATE = WIRELESS_ONLY + SetupStep.Connect
    private val WITHOUT_WIRELESS = setOf(HelperRestart.UsbCommand, HelperRestart.LocalPort)
    private val SAYS_LITTLE = setOf(BuiltinShellFailure.ConnectFailed, BuiltinShellFailure.PairingWindowClosed, BuiltinShellFailure.Unknown)
    private val USB_HELPS = setOf(BuiltinShellFailure.ConnectFailed, BuiltinShellFailure.PairingWindowClosed, BuiltinShellFailure.UsbHelperStopped)
}
