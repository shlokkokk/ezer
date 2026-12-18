package com.shlok.ezer.task.ui

import com.shlok.ezer.settings.DeviceAccessConfig

internal enum class PlanBatteryPolicy { Restricted, Managed, Unrestricted, Unknown }

internal enum class PlanUnlockReadiness {
    
    Ready,
    
    NeedsCredential,
    
    Blocked,
    
    Unsupported,
    
    Off,
}

internal data class ScreenOffReadiness(
    val exactAlarm: Boolean,
    val battery: PlanBatteryPolicy,
    val unlock: PlanUnlockReadiness,
) {
    
    val pending: Int get() = listOf(
        !exactAlarm,
        battery == PlanBatteryPolicy.Restricted,
        unlock == PlanUnlockReadiness.NeedsCredential || unlock == PlanUnlockReadiness.Blocked,
    ).count { it }
}

internal fun unlockReadiness(config: DeviceAccessConfig, deviceSecure: Boolean, credentialUnlock: Boolean = true): PlanUnlockReadiness {
    if (deviceSecure && !credentialUnlock) return PlanUnlockReadiness.Unsupported
    if (!config.enabled) return PlanUnlockReadiness.Off
    return when {
        config.localBlocked -> PlanUnlockReadiness.Blocked
        deviceSecure && config.kind == null -> PlanUnlockReadiness.NeedsCredential
        else -> PlanUnlockReadiness.Ready
    }
}
