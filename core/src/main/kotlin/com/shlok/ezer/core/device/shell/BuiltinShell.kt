package com.shlok.ezer.core.device.shell

import kotlinx.coroutines.flow.StateFlow

sealed interface BuiltinShellStatus {
    
    data object NotPaired : BuiltinShellStatus

    
    data object WirelessDebuggingOff : BuiltinShellStatus

    
    data object Connecting : BuiltinShellStatus

    data object Running : BuiltinShellStatus

    
    data class Failed(val reason: BuiltinShellFailure, val fix: BuiltinShellFix = reason.defaultFix) : BuiltinShellStatus
}

enum class BuiltinShellFailure(val defaultFix: BuiltinShellFix, val duringPairing: Boolean) {
    
    WrongCode(BuiltinShellFix.RePair, duringPairing = true),
    
    PairingWindowClosed(BuiltinShellFix.RePair, duringPairing = true),
    
    NoWifi(BuiltinShellFix.OpenWifi, duringPairing = false),
    
    WifiNotAllowed(BuiltinShellFix.OpenWirelessDebugging, duringPairing = false),
    
    ConnectFailed(BuiltinShellFix.Retry, duringPairing = false),
    
    NotLocal(BuiltinShellFix.Retry, duringPairing = false),
    
    AuthorizationRevoked(BuiltinShellFix.RePair, duringPairing = false),
    
    KeyUnreadable(BuiltinShellFix.RePair, duringPairing = false),
    
    HelperStartFailed(BuiltinShellFix.Retry, duringPairing = false),
    
    UsbHelperStopped(BuiltinShellFix.RunUsbCommand, duringPairing = false),
    
    RootDenied(BuiltinShellFix.Retry, duringPairing = false),
    
    RootNoAnswer(BuiltinShellFix.Retry, duringPairing = false),
    
    RootUnavailable(BuiltinShellFix.RePair, duringPairing = false),
    
    RootNoShellUid(BuiltinShellFix.RePair, duringPairing = false),
    
    ShizukuNotInstalled(BuiltinShellFix.Retry, duringPairing = false),
    
    ShizukuNotRunning(BuiltinShellFix.Retry, duringPairing = false),
    
    ShizukuPermissionNeeded(BuiltinShellFix.Retry, duringPairing = false),
    
    ShizukuBindFailed(BuiltinShellFix.Retry, duringPairing = false),
    Unknown(BuiltinShellFix.Retry, duringPairing = false);

    /** Only Shizuku is not ready. It is looked at only while nothing else can start the helper, so the phone is not paired. */
    val shizukuOnly: Boolean get() = this == ShizukuNotInstalled || this == ShizukuNotRunning || this == ShizukuPermissionNeeded
}

enum class BuiltinShellFix {
    
    Retry,
    
    RePair,
    
    OpenWifi,
    
    OpenWirelessDebugging,
    
    RunUsbCommand,
}

enum class HelperRestart {
    
    None,
    
    Wireless,
    
    UsbCommand,
    
    LocalPort,
    
    Shizuku,
}

sealed interface PairingDiscovery {
    data object Idle : PairingDiscovery
    data object Searching : PairingDiscovery
    data class Found(val port: Int, internal val otherPorts: List<Int> = emptyList()) : PairingDiscovery
}

interface BuiltinShellControl {
    val status: StateFlow<BuiltinShellStatus>
    val pairingDiscovery: StateFlow<PairingDiscovery>

    
    val paired: Boolean get() = status.value != BuiltinShellStatus.NotPaired

    
    val restart: HelperRestart get() = when {
        status.value == BuiltinShellStatus.Failed(BuiltinShellFailure.UsbHelperStopped) -> HelperRestart.UsbCommand
        paired -> HelperRestart.Wireless
        else -> HelperRestart.None
    }

    
    val rootStart: Boolean get() = false

    
    val shizukuStart: Boolean get() = false

    
    fun startDiscovery()
    fun stopDiscovery()

    
    suspend fun startPairing(code: String, port: Int? = null)

    
    suspend fun retry()

    
    suspend fun unpair()
}

object PairingCode {
    const val LENGTH = 6

    
    private const val DASHES = "-\uFF0D\u2010\u2011\u2013\u2014"

    fun normalize(input: String): String? {
        val digits = input.filterNot { it.isWhitespace() || it in DASHES }
            .map { it.digitToIntOrNull()?.digitToChar() ?: it }.joinToString("")
        return digits.takeIf { it.length == LENGTH && it.all { c -> c in '0'..'9' } }
    }

    
    fun port(input: String): Int? = input.trim().toIntOrNull()?.takeIf { it in 1..65535 }
}
