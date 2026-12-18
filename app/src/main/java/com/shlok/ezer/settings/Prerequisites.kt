package com.shlok.ezer.settings

import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.HelperRestart
import com.shlok.ezer.core.device.shell.PairingChannelHealth
import com.shlok.ezer.core.device.shell.ShizukuPlatformState

enum class AccessibilityState {
    Off,
    
    EnabledNotRunning,
    On,
}

data class SystemStatus(
    val sdkInt: Int,
    
    val builtinShell: BuiltinShellStatus,
    val accessibility: AccessibilityState,
    val notificationsAllowed: Boolean,
    
    val attentionLowered: Boolean = false,
    
    val resultLowered: Boolean = false,
    
    val pairingChannel: PairingChannelHealth = PairingChannelHealth.Ready,
    
    val developerOptions: Boolean = false,
    
    val wirelessDebugging: Boolean = false,
    
    val wirelessDebuggingMissing: Boolean = false,
    
    val developerSettingsMissing: Boolean = false,
    
    val usbDebugging: Boolean = true,
    
    val rootStart: Boolean = false,
    
    val restrictedSettings: Boolean = false,
    
    val helperRestart: HelperRestart = HelperRestart.None,
    
    val userLocked: Boolean = false,
    
    val shizuku: ShizukuPlatformState = ShizukuPlatformState.Unavailable,
    
    val wirelessPaired: Boolean? = null,
    
    val shizukuStart: Boolean = false,
)

sealed interface Problem {
    
    data object SystemTooOld : Problem
    
    data class PhoneHelper(val status: BuiltinShellStatus) : Problem
    
    data class Accessibility(val state: AccessibilityState, val userLocked: Boolean = false, val restrictedSettings: Boolean = false) : Problem
    data object NoModel : Problem
    
    data object NotificationsOff : Problem
    
    data class AttentionLowered(val attention: Boolean, val result: Boolean) : Problem
    
    data object FocusMayLeak : Problem
}

object Prerequisites {
    
    const val MIN_SDK = 31
    
    const val OWN_FOCUS_SDK = 34
    private fun isWarning(p: Problem) = p == Problem.NotificationsOff || p == Problem.FocusMayLeak || p is Problem.AttentionLowered

    data class Check(val problems: List<Problem>) {
        
        val blockers: List<Problem> get() = problems.filter { !isWarning(it) && !phoneOnly(it) }
        val canStartTask: Boolean get() = blockers.isEmpty()
        
        val phoneReady: Boolean get() = problems.none(::phoneOnly)
        
        val headline: Problem? get() = problems.firstOrNull { !isWarning(it) }
    }

    private fun phoneOnly(p: Problem) = p is Problem.SystemTooOld || p is Problem.PhoneHelper || p is Problem.Accessibility

    fun check(status: SystemStatus, hasMainModel: Boolean): Check = Check(
        buildList {
            if (status.sdkInt < MIN_SDK) add(Problem.SystemTooOld)
            if (status.sdkInt >= MIN_SDK && status.builtinShell != BuiltinShellStatus.Running) {
                add(Problem.PhoneHelper(status.builtinShell))
            }
            if (status.sdkInt >= MIN_SDK && status.accessibility != AccessibilityState.On) {
                add(Problem.Accessibility(status.accessibility, status.userLocked, status.restrictedSettings))
            }
            if (!hasMainModel) add(Problem.NoModel)
            if (!status.notificationsAllowed) add(Problem.NotificationsOff)
            else if (status.attentionLowered || status.resultLowered) add(Problem.AttentionLowered(status.attentionLowered, status.resultLowered))
            if (status.sdkInt in MIN_SDK until OWN_FOCUS_SDK) add(Problem.FocusMayLeak)
        },
    )
}
