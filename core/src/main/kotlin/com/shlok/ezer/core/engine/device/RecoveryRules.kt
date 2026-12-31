package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.shell.BuiltinShellFix
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.RecoveryCapability
import com.shlok.ezer.core.device.shell.RecoveryConsent
import com.shlok.ezer.core.device.shell.RecoveryDecision
import com.shlok.ezer.core.device.shell.RecoveryInputs
import com.shlok.ezer.core.device.shell.RecoveryOutcome
import com.shlok.ezer.core.device.shell.RestoreWish
import com.shlok.ezer.core.device.shell.StopReason
import kotlinx.coroutines.delay
import kotlin.math.abs

/** Brings the helper back after a reboot or before a task. */
object RecoveryPolicyEngine {
    const val MAX_ATTEMPTS = 5
    const val BASE_DELAY_MS = 2_000L
    const val MAX_DELAY_MS = 30_000L

    /** 0 for the first try, then doubling from [BASE_DELAY_MS]. */
    fun backoffMs(attempt: Int): Long {
        var wait = if (attempt <= 0) 0L else BASE_DELAY_MS
        for (i in 2..attempt) if (wait < MAX_DELAY_MS) wait *= 2
        return minOf(wait, MAX_DELAY_MS)
    }

    fun decide(inputs: RecoveryInputs, attempts: Int): RecoveryDecision {
        val status = inputs.status
        val stop = when {
            status == BuiltinShellStatus.Running -> return RecoveryDecision.Healthy
            !inputs.paired || status == BuiltinShellStatus.NotPaired -> StopReason.NotPaired
            inputs.wirelessDebugging == false -> StopReason.WirelessDebuggingOff
            status is BuiltinShellStatus.Failed && status.reason.defaultFix != BuiltinShellFix.Retry -> StopReason.NeedsUser
            attempts >= MAX_ATTEMPTS -> StopReason.OutOfAttempts
            else -> null
        }
        return when {
            stop != null -> RecoveryDecision.Stop(stop)
            status == BuiltinShellStatus.Connecting -> RecoveryDecision.Wait(maxOf(BASE_DELAY_MS, backoffMs(attempts)))
            else -> RecoveryDecision.Try(backoffMs(attempts))
        }
    }

    suspend fun recover(
        inputs: suspend () -> RecoveryInputs,
        attempt: suspend () -> Unit,
        sleep: suspend (Long) -> Unit = { delay(it) },
    ): RecoveryOutcome {
        var used = 0
        while (true) {
            when (val next = decide(inputs(), used)) {
                RecoveryDecision.Healthy -> return RecoveryOutcome(true, used, null)
                is RecoveryDecision.Stop -> return RecoveryOutcome(false, used, next.reason)
                is RecoveryDecision.Wait -> sleep(next.delayMs)
                is RecoveryDecision.Try -> {
                    sleep(next.delayMs)
                    attempt()
                }
            }
            used++
        }
    }
}

object BootRestoreGate {
    const val MIN_SDK = 31

    enum class Gate { Act, Skip, PermissionMissing }

    fun gate(sdkInt: Int, consent: RecoveryConsent, holdsPermission: Boolean): Gate {
        val right = RecoveryCapability.RestoreAfterReboot
        return when {
            sdkInt < MIN_SDK || !consent.isApplied(right) -> Gate.Skip
            holdsPermission -> Gate.Act
            else -> Gate.PermissionMissing
        }
    }
}

/** What the helper shall do when the app dies. The flags travel to helpers of older versions and must not change. */
object RestoreWishEngine {
    const val REVIVE = 1
    const val ACCESSIBILITY = 2

    fun flags(wish: RestoreWish): Int = (if (wish.revive) REVIVE else 0) or (if (wish.accessibility) ACCESSIBILITY else 0)

    fun fromFlags(flags: Int): RestoreWish = RestoreWish(flags and REVIVE != 0, flags and ACCESSIBILITY != 0)

    fun of(capsuleAlways: Boolean, taskRunning: Boolean, accessibilityWanted: Boolean, accessibilityOn: Boolean): RestoreWish {
        val revive = capsuleAlways || taskRunning || accessibilityOn
        return RestoreWish(revive, accessibility = revive && accessibilityWanted && accessibilityOn)
    }
}

/** Sends the wish to a new helper and when it changed. A failed send is tried again with the next update. */
class RestoreWishSenderEngine<T : Any>(private val send: (T, RestoreWish) -> Boolean) {
    private var known: Pair<T, RestoreWish>? = null

    @Synchronized
    fun update(current: T?, wish: RestoreWish) {
        val last = known
        if (current == null) known = null
        else if (last == null || last.first !== current || last.second != wish) {
            known = null
            if (runCatching { send(current, wish) }.getOrDefault(false)) known = current to wish
        }
    }
}

/** Runs in the helper [GRACE_MS] after the app died and keeps it from bringing the app back endlessly. */
class HelperRestorePolicyEngine(private val maxAttempts: Int = MAX_ATTEMPTS, private val windowMs: Long = WINDOW_MS) {
    enum class Decision { Restore, NotWanted, ForceStopped, AppBack, BackedOff }

    data class Report(val lastRestoredAtMs: Long, val recent: Int, val gaveUpAtMs: Long) {
        val empty: Boolean get() = lastRestoredAtMs == 0L && gaveUpAtMs == 0L
    }

    private val restores = ArrayDeque<Long>()
    private var lastRestoredAt = 0L
    private var gaveUpAt = 0L

    @Synchronized
    fun decide(wish: RestoreWish, appBack: Boolean, now: Long, forceStopped: Boolean = false): Decision = when {
        appBack -> Decision.AppBack
        forceStopped -> Decision.ForceStopped
        !wish.revive -> Decision.NotWanted
        recent(now) >= maxAttempts -> {
            gaveUpAt = now
            Decision.BackedOff
        }
        else -> {
            restores.addLast(now)
            lastRestoredAt = now
            Decision.Restore
        }
    }

    @Synchronized
    fun report(now: Long): Report = Report(lastRestoredAt, restores.count { inWindow(it, now) }, gaveUpAt)

    private fun recent(now: Long): Int {
        restores.removeAll { !inWindow(it, now) }
        return restores.size
    }

    /** A clock that was set back makes neither more restores possible nor blocks them for long. */
    private fun inWindow(at: Long, now: Long) = abs(now - at) < windowMs

    companion object {
        const val GRACE_MS = 8_000L
        const val MAX_ATTEMPTS = 3
        const val WINDOW_MS = 600_000L
    }
}
