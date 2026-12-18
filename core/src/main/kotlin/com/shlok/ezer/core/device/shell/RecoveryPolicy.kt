package com.shlok.ezer.core.device.shell

import kotlinx.coroutines.delay

data class RecoveryInputs(
    
    val paired: Boolean,
    
    val wirelessDebugging: Boolean?,
    val status: BuiltinShellStatus,
)

enum class StopReason {
    NotPaired,
    
    WirelessDebuggingOff,
    
    NeedsUser,
    OutOfAttempts,
}

sealed interface RecoveryDecision {
    data object Healthy : RecoveryDecision
    
    data class Try(val delayMs: Long) : RecoveryDecision
    
    data class Wait(val delayMs: Long) : RecoveryDecision
    data class Stop(val reason: StopReason) : RecoveryDecision
}

data class RecoveryOutcome(val recovered: Boolean, val attempts: Int, val stoppedBecause: StopReason?)

object RecoveryPolicy {
    const val MAX_ATTEMPTS = 5
    const val BASE_DELAY_MS = 2_000L
    const val MAX_DELAY_MS = 30_000L

    
    fun backoffMs(attempt: Int): Long =
        if (attempt <= 0) 0L else (BASE_DELAY_MS shl (attempt - 1).coerceAtMost(20)).coerceAtMost(MAX_DELAY_MS)

    fun decide(inputs: RecoveryInputs, attempts: Int): RecoveryDecision {
        val s = inputs.status
        return when {
            s == BuiltinShellStatus.Running -> RecoveryDecision.Healthy
            !inputs.paired || s == BuiltinShellStatus.NotPaired -> RecoveryDecision.Stop(StopReason.NotPaired)
            inputs.wirelessDebugging == false -> RecoveryDecision.Stop(StopReason.WirelessDebuggingOff)
            s is BuiltinShellStatus.Failed && needsUser(s.reason) -> RecoveryDecision.Stop(StopReason.NeedsUser)
            attempts >= MAX_ATTEMPTS -> RecoveryDecision.Stop(StopReason.OutOfAttempts)
            s == BuiltinShellStatus.Connecting -> RecoveryDecision.Wait(backoffMs(attempts).coerceAtLeast(BASE_DELAY_MS))
            else -> RecoveryDecision.Try(backoffMs(attempts))
        }
    }

    private fun needsUser(f: BuiltinShellFailure) = f.defaultFix != BuiltinShellFix.Retry

    
    suspend fun recover(
        inputs: suspend () -> RecoveryInputs,
        attempt: suspend () -> Unit,
        sleep: suspend (Long) -> Unit = { delay(it) },
    ): RecoveryOutcome {
        var attempts = 0
        while (true) {
            when (val d = decide(inputs(), attempts)) {
                RecoveryDecision.Healthy -> return RecoveryOutcome(recovered = true, attempts = attempts, stoppedBecause = null)
                is RecoveryDecision.Stop -> return RecoveryOutcome(recovered = false, attempts = attempts, stoppedBecause = d.reason)
                is RecoveryDecision.Wait -> { sleep(d.delayMs); attempts++ }
                is RecoveryDecision.Try -> { sleep(d.delayMs); attempt(); attempts++ }
            }
        }
    }
}

object BootRestore {
    const val MIN_SDK = 31

    enum class Gate { Act, Skip, PermissionMissing }

    fun gate(sdkInt: Int, consent: RecoveryConsent, holdsPermission: Boolean): Gate = when {
        sdkInt < MIN_SDK || !consent.isApplied(RecoveryCapability.RestoreAfterReboot) -> Gate.Skip
        !holdsPermission -> Gate.PermissionMissing
        else -> Gate.Act
    }
}

enum class RestoreOutcome {
    Restored,
    
    PermissionMissing,
    
    SettingUnavailable,
    
    NotRecovered,
}
