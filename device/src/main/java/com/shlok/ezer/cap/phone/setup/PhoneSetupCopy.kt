package com.shlok.ezer.cap.phone.setup

import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.RootGrant
import com.shlok.ezer.core.device.shell.BuiltinShellFix
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.HelperRestart
import com.shlok.ezer.core.device.shell.SetupStep
import com.shlok.ezer.core.device.shell.SetupSuspect
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.device

object PhoneSetupCopy {
    val TITLE: String get() = S.device.phoneTitle
    val INTRO: String get() = S.device.phoneIntro
    val DIAGNOSTICS: String get() = S.design.diagnosticsCopy
    val LATER: String get() = S.device.phoneLater
    
    val BAR_TITLE: String get() = S.device.phoneBarTitle
    val SKIP_NOTE: String get() = S.device.phoneSkipNote
    
    val UNAVAILABLE: String get() = S.device.phoneUnavailable
    val UNAVAILABLE_REASON: String get() = S.device.phoneUnavailableReason

    
    data class StepCopy(val title: String, val body: String, val action: String?, val done: String, val brief: String)

    fun step(s: SetupStep): StepCopy = when (s) {
        SetupStep.DeveloperOptions -> StepCopy(
            S.device.phoneStepDev,
            S.device.phoneStepDevBody,
            S.device.phoneStepDevAction, S.device.phoneDoneOn, S.device.phoneStepDevBrief,
        )
        SetupStep.UsbDebugging -> StepCopy(
            S.device.phoneStepUsb,
            S.device.phoneStepUsbBody,
            S.device.phoneOpenDevOptions, S.device.phoneDoneOn, S.device.phoneStepUsbBrief,
        )
        SetupStep.Accessibility -> StepCopy(
            S.device.phoneStepA11y,
            S.device.phoneStepA11yBody,
            S.device.phoneStepA11yAction, S.device.phoneDoneOn, S.device.phoneStepA11yBrief,
        )
        SetupStep.WirelessDebugging -> StepCopy(
            S.device.phoneStepWireless,
            S.device.phoneStepWirelessBody,
            S.device.phoneOpenDevOptions, S.device.phoneDoneOn, S.device.phoneStepWirelessBrief,
        )
        SetupStep.PairingCode -> StepCopy(
            S.device.phoneStepPair,
            S.device.phoneStepPairBody,
            S.device.phoneStepPairAction, S.device.phonePaired, S.device.phoneStepPairBrief,
        )
        SetupStep.Connect -> StepCopy(
            S.device.phoneStepConnect,
            S.device.phoneStepConnectBody,
            null, S.device.phoneConnected, S.device.phoneStepConnectBrief,
        )
    }

    val ACCESSIBILITY_SKIP: String get() = S.device.phoneA11ySkip
    val ACCESSIBILITY_SKIPPED: String get() = S.device.phoneA11ySkipped
    
    val ACCESSIBILITY_SKIP_MANUAL: String get() = S.device.phoneA11ySkipManual
    
    val DEV_MANUAL: String get() = S.device.phoneDevManual
    val TROUBLE: String get() = S.device.phoneTrouble

    
    fun trouble(s: SetupStep, assistedDeveloper: Boolean, autoRead: Boolean): List<String> = when (s) {
        SetupStep.DeveloperOptions ->
            if (assistedDeveloper) listOf(S.device.phoneTroubleLock)
            else listOf(S.device.phoneTroubleDev, S.device.phoneTroubleLock)
        SetupStep.UsbDebugging -> listOf(S.device.phoneTroubleUsbOk, S.device.phoneTroubleUsbCable)
        SetupStep.Accessibility -> listOf(S.device.phoneTroubleA11yOverlay)
        SetupStep.WirelessDebugging -> listOf(S.device.phoneTroubleWirelessAllow, S.device.phoneTroubleWirelessWifi)
        SetupStep.PairingCode -> if (autoRead) listOf(AUTO_READ_FALLBACK) else emptyList()
        SetupStep.Connect -> emptyList()
    }
    
    val APP_INFO: String get() = S.device.phoneAppInfo

    
    val AUTO_READ_HINT: String get() = S.device.phoneAutoRead
    
    val AUTO_READ_FALLBACK: String get() = S.device.phoneAutoReadFallback(button = NOTIFY_ENTER_TITLE)
    
    val NOTIFY_GUIDE: List<String> get() = listOf(
        S.device.phoneGuide1, S.device.phoneGuide2, S.device.phoneGuide3(button = NOTIFY_ACTION),
    )

    
    val TURNED_ON_NEXT: String get() = S.device.phoneTurnedOnNext
    
    val REVISIT_BACK: String get() = S.device.phoneRevisitBack
    val REVISIT_NOTE: String get() = S.device.phoneRevisitNote

    
    fun suspect(s: SetupSuspect): String = when {
        s.step == SetupStep.DeveloperOptions -> S.device.phoneSuspectDev
        s.unreadable -> S.device.phoneSuspectWirelessUnreadable
        else -> S.device.phoneSuspectWirelessOff
    }

    fun goBackTo(s: SetupStep): String = S.device.phoneSuspectGoBack(step = step(s).title)
    val PORT_FOUND: String get() = S.device.phonePortFound
    val NEED_NOTIFICATIONS: String get() = S.device.phoneNeedNotif
    val ALLOW_NOTIFICATIONS: String get() = S.device.explainNotif
    
    val PAIRING_CHANNEL_OFF: String get() = S.device.phonePairingChannelOff(channel = CHANNEL_NAME)
    val OPEN_PAIRING_CHANNEL: String get() = S.device.phoneOpenPairingChannel(channel = CHANNEL_NAME)
    
    val PAIRING_LOWERED: String get() = S.device.phonePairingLowered(channel = CHANNEL_NAME)
    
    val HEADS_UP_LOWERED: String get() = S.device.phoneHeadsUpLowered
    val OPEN_HEADS_UP: String get() = S.device.headsUpAction
    val MANUAL_TOGGLE: String get() = S.device.phoneManualToggle
    val MANUAL_HINT: String get() = S.device.phoneManualHint
    val CODE_LABEL: String get() = S.device.phoneCodeLabel
    val PORT_LABEL: String get() = S.device.phonePortLabel
    val PORT_HINT: String get() = S.device.phonePortHint
    val SUBMIT: String get() = S.device.phoneSubmit
    val CODE_INVALID: String get() = S.device.phoneCodeInvalid
    val PORT_INVALID: String get() = S.device.phonePortInvalid

    val WORKING: String get() = S.device.phoneWorking
    
    val SCANNING_PORTS: String get() = S.device.phoneScanningPorts
    
    val CONNECT_PORT_LABEL: String get() = S.device.phoneConnectPortLabel
    val CONNECT_PORT_HINT: String get() = S.device.phoneConnectPortHint
    val CONNECT_PORT_SUBMIT: String get() = S.device.phoneConnectPortSubmit
    val SUCCESS_LINE: String get() = S.device.phoneSuccess
    val SUCCESS_SUB: String get() = S.device.phoneSuccessSub
    
    fun successNote(restart: HelperRestart): String = when (restart) {
        HelperRestart.UsbCommand -> S.device.phoneSuccessNoteUsb
        HelperRestart.LocalPort -> S.device.phoneSuccessNoteLocal
        HelperRestart.Shizuku -> S.device.phoneSuccessNoteShizuku
        HelperRestart.Wireless, HelperRestart.None -> S.device.phoneSuccessNote
    }
    
    val START_USING: String get() = S.device.phoneStartUsing
    val SUCCESS_DONE: String get() = S.device.done

    
    val USB_ASK: String get() = S.device.phoneUsbAsk
    val USB_TITLE: String get() = S.device.phoneUsbTitle
    val USB_BODY: String get() = S.device.phoneUsbBody
    val USB_COPY: String get() = S.device.phoneUsbCopy
    val USB_COPIED: String get() = S.device.phoneUsbCopied

    
    fun usbCard(restart: HelperRestart): Pair<String, String> =
        if (restart == HelperRestart.UsbCommand || restart == HelperRestart.LocalPort) S.device.phoneUsbAgainTitle to S.device.phoneUsbAgainBody
        else USB_TITLE to USB_BODY

    data class FailureCopy(val title: String, val body: String)

    fun failure(f: BuiltinShellFailure): FailureCopy = when (f) {
        BuiltinShellFailure.WrongCode -> FailureCopy(
            S.device.failWrongCode,
            S.device.failWrongCodeBody,
        )
        BuiltinShellFailure.PairingWindowClosed -> FailureCopy(
            S.device.failWindowClosed,
            S.device.failWindowClosedBody,
        )
        BuiltinShellFailure.NoWifi -> FailureCopy(
            S.device.failNoWifi,
            S.device.failNoWifiBody,
        )
        BuiltinShellFailure.WifiNotAllowed -> FailureCopy(
            S.device.failWifiNotAllowed,
            S.device.failWifiNotAllowedBody,
        )
        BuiltinShellFailure.ConnectFailed -> FailureCopy(
            S.device.failConnect,
            S.device.failConnectBody,
        )
        BuiltinShellFailure.NotLocal -> FailureCopy(
            S.device.failNotLocal,
            S.device.failNotLocalBody,
        )
        BuiltinShellFailure.AuthorizationRevoked -> FailureCopy(
            S.device.failRevoked,
            S.device.failRevokedBody,
        )
        BuiltinShellFailure.KeyUnreadable -> FailureCopy(
            S.device.failKeyUnreadable,
            S.device.failKeyUnreadableBody,
        )
        BuiltinShellFailure.HelperStartFailed -> FailureCopy(
            S.device.failHelper,
            S.device.failHelperBody,
        )
        BuiltinShellFailure.UsbHelperStopped -> FailureCopy(
            S.device.failUsbStopped,
            S.device.failUsbStoppedBody,
        )
        BuiltinShellFailure.RootDenied -> FailureCopy(
            S.device.failRootDenied,
            S.device.failRootDeniedBody,
        )
        BuiltinShellFailure.RootNoAnswer -> FailureCopy(
            S.device.failRootNoAnswer,
            S.device.failRootNoAnswerBody,
        )
        BuiltinShellFailure.RootUnavailable -> FailureCopy(
            S.device.failRootGone,
            S.device.failRootGoneBody,
        )
        BuiltinShellFailure.RootNoShellUid -> FailureCopy(
            S.device.failRootNoShell,
            S.device.failRootNoShellBody,
        )
        BuiltinShellFailure.ShizukuNotInstalled -> FailureCopy(
            S.device.failShizukuNotInstalled,
            S.device.failShizukuNotInstalledBody,
        )
        BuiltinShellFailure.ShizukuNotRunning -> FailureCopy(
            S.device.failShizukuNotRunning,
            S.device.failShizukuNotRunningBody,
        )
        BuiltinShellFailure.ShizukuPermissionNeeded -> FailureCopy(
            S.device.failShizukuPermission,
            S.device.failShizukuPermissionBody,
        )
        BuiltinShellFailure.ShizukuBindFailed -> FailureCopy(
            S.device.failShizukuBindFailed,
            S.device.failShizukuBindFailedBody,
        )
        BuiltinShellFailure.Unknown -> FailureCopy(
            S.device.failUnknown,
            S.device.failUnknownBody,
        )
    }

    fun fixLabel(fix: BuiltinShellFix): String = when (fix) {
        BuiltinShellFix.Retry -> S.design.retry
        BuiltinShellFix.RePair -> S.device.phoneRepair
        BuiltinShellFix.OpenWifi -> S.device.phoneOpenWifi
        BuiltinShellFix.OpenWirelessDebugging -> S.device.phoneOpenWireless
        BuiltinShellFix.RunUsbCommand -> USB_COPY
    }

    val RECONNECT: String get() = S.device.phoneReconnect

    
    fun canReconnect(s: BuiltinShellStatus): Boolean =
        s is BuiltinShellStatus.Failed &&
            s.fix == BuiltinShellFix.Retry &&
            s.reason != BuiltinShellFailure.ShizukuNotInstalled &&
            s.reason != BuiltinShellFailure.ShizukuPermissionNeeded

    val ROW_TITLE: String get() = S.device.settingsPhoneOps
    val ROW_SUBTITLE: String get() = S.device.phoneRowSub

    
    fun statusLine(
        s: BuiltinShellStatus,
        usbDebugging: Boolean = true,
        rootStart: Boolean = false,
        shizukuStart: Boolean = false,
    ): String = when (s) {
        BuiltinShellStatus.Running -> when {
            shizukuStart -> SHIZUKU_RUNNING_LINE
            usbDebugging || rootStart -> S.device.phoneLineRunning
            else -> S.device.phoneLineRunningNoUsb
        }
        BuiltinShellStatus.NotPaired -> S.device.phoneLineNotPaired
        BuiltinShellStatus.WirelessDebuggingOff -> S.device.phoneLineWirelessOff
        BuiltinShellStatus.Connecting -> when {
            shizukuStart -> SHIZUKU_STARTING_LINE
            rootStart -> ROOT_STARTING_LINE
            else -> S.device.phoneConnecting
        }
        is BuiltinShellStatus.Failed -> when (s.reason) {
            BuiltinShellFailure.NoWifi -> NO_WIFI_LINE
            BuiltinShellFailure.WifiNotAllowed -> S.device.phoneLineJoined(title = failure(s.reason).title, reason = WIFI_NOT_ALLOWED_LINE)
            BuiltinShellFailure.UsbHelperStopped, in ROOT_FAILURES, in SHIZUKU_FAILURES -> failure(s.reason).body
            else -> failure(s.reason).title
        }
    }

    val NO_WIFI_LINE: String get() = S.device.phoneNoWifiLine
    val ROOT_STARTING_LINE: String get() = S.device.phoneRootLineStarting
    val SHIZUKU_STARTING_LINE: String get() = S.device.phoneShizukuLineStarting
    val SHIZUKU_RUNNING_LINE: String get() = S.device.phoneShizukuLineRunning

    
    val ROOT_FAILURES = setOf(
        BuiltinShellFailure.RootDenied, BuiltinShellFailure.RootNoAnswer, BuiltinShellFailure.RootUnavailable, BuiltinShellFailure.RootNoShellUid,
    )

    val SHIZUKU_FAILURES = setOf(
        BuiltinShellFailure.ShizukuNotInstalled,
        BuiltinShellFailure.ShizukuNotRunning,
        BuiltinShellFailure.ShizukuPermissionNeeded,
        BuiltinShellFailure.ShizukuBindFailed,
    )

    // ---------- root ----------

    val ROOT_GROUP: String get() = S.device.phoneRootGroup
    val ROOT_STATUS_TITLE: String get() = S.device.phoneRootStatus
    val ROOT_AVAILABLE: String get() = S.device.phoneRootAvailable
    val ROOT_AUTO: String get() = S.device.phoneRootAuto
    val ROOT_START: String get() = S.device.phoneRootStart
    val ROOT_COMMANDS_GROUP: String get() = S.device.phoneRootCommandsGroup
    val ROOT_COMMANDS: String get() = S.device.phoneRootCommands
    val ROOT_COMMANDS_TITLE: String get() = S.device.phoneRootCommandsTitle
    val ROOT_COMMANDS_WARNING: String get() = S.device.phoneRootCommandsWarning
    val ROOT_COMMANDS_CONFIRM: String get() = S.device.phoneRootCommandsConfirm
    val ROOT_NOTE: String get() = S.device.phoneRootNote
    val ROOT_COMMANDS_NOTE: String get() = S.device.phoneRootCommandsNote
    val ROOT_PENDING: String get() = S.device.phoneRootPending

    
    fun rootEntryLine(commands: Boolean): String =
        (if (commands) S.device.phoneRootEntryOn else S.device.phoneRootEntryOff)

    
    fun rootStatusLine(grant: RootGrant): String =
        (if (grant == RootGrant.Granted) S.device.phoneRootAuthorized else S.device.phoneRootUnauthorized)

    
    fun rootStartLine(grant: RootGrant): String = when (grant) {
        RootGrant.Pending -> ROOT_PENDING
        RootGrant.Denied -> S.device.phoneRootDeniedSub
        RootGrant.NoAnswer -> S.device.phoneRootNoAnswerSub
        RootGrant.NoShellUid -> S.device.phoneRootNoShellSub
        RootGrant.Unknown -> S.device.phoneRootAuthorize
        RootGrant.Granted -> S.device.phoneRootStartSub
    }

    
    fun rootCommandsLine(on: Boolean, grant: RootGrant): String = when {
        grant == RootGrant.Pending -> ROOT_PENDING
        !on && (grant == RootGrant.Denied || grant == RootGrant.NoAnswer) -> S.device.phoneRootCommandsDenied
        on -> S.device.phoneRootCommandsOn
        else -> S.device.phoneRootCommandsSub
    }
    val WIFI_NOT_ALLOWED_LINE: String get() = S.device.phoneWifiNotAllowedLine

    val REPAIR: String get() = S.device.phoneRepair
    val REPAIR_SUBTITLE: String get() = S.device.phoneRepairSub

    val DEGRADED_LINE: String get() = S.device.phoneDegraded
    val DEGRADED_ACTION: String get() = S.device.chatGoSettings

    val CHANNEL_NAME: String get() = S.device.phoneChannel
    val NOTIFY_ENTER_TITLE: String get() = S.device.phoneNotifyEnterTitle
    val NOTIFY_ENTER_TEXT: String get() = S.device.phoneNotifyEnterText
    val NOTIFY_WINDOW_FOUND: String get() = S.device.phoneNotifyWindowFound
    
    val NOTIFY_CODE_INVALID: String get() = S.device.phoneNotifyCodeInvalid

    
    fun notifyRetry(f: BuiltinShellFailure): String = when (f) {
        BuiltinShellFailure.WrongCode -> S.device.phoneNotifyRetryCode
        BuiltinShellFailure.PairingWindowClosed -> S.device.phoneNotifyRetryWindow
        else -> failure(f).title
    }
    val NOTIFY_ACTION: String get() = S.device.phoneNotifyAction
    val NOTIFY_INPUT_LABEL: String get() = S.device.phoneNotifyInput
    val NOTIFY_WORKING: String get() = S.device.phoneNotifyWorking
    val NOTIFY_DONE_TITLE: String get() = S.device.phoneNotifyDoneTitle
    val NOTIFY_DONE_TEXT: String get() = S.device.phoneNotifyDoneText
    val NOTIFY_PROBLEM_TEXT: String get() = S.device.phoneNotifyProblem
}
