package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.shell.A11yLoss
import com.shlok.ezer.core.device.shell.A11yObservation
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.PermissionResult
import com.shlok.ezer.core.device.shell.RecoveryCapability
import com.shlok.ezer.core.device.shell.RecoveryConsent
import com.shlok.ezer.core.device.shell.RepairOutcome
import com.shlok.ezer.core.device.shell.RepairPhase
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Restarts our accessibility service when Android lost it: at most twice until it connects again. A service that the
 * user switched off in the system settings is left alone, and [switchedByUser] lets the caller keep that choice.
 */
class AccessibilityRepairEngine(
    private val restart: suspend (gapMs: Long) -> PermissionResult,
    private val consent: () -> RecoveryConsent,
    private val direct: () -> Boolean = { false },
    private val now: () -> Long = System::currentTimeMillis,
    private val switchedByUser: suspend (on: Boolean) -> Unit = {},
) {
    private val _last = MutableStateFlow<RepairOutcome?>(null)
    val last: StateFlow<RepairOutcome?> = _last.asStateFlow()
    private val _phase = MutableStateFlow(RepairPhase.Idle)
    val phase: StateFlow<RepairPhase> = _phase.asStateFlow()

    /** True from the moment the user took the service out of the list until it is back in it. */
    private val offByUser = MutableStateFlow(false)

    @Volatile private var restarting = false

    suspend fun watch(
        service: StateFlow<A11yObservation>,
        helper: StateFlow<BuiltinShellStatus>,
        unlocked: StateFlow<Boolean> = MutableStateFlow(true),
    ): Unit = coroutineScope {
        launch { followTheUser(service) }
        fun broken() = !service.value.connected && unlocked.value && !offByUser.value &&
            consent().wants(RecoveryCapability.Accessibility) && (direct() || helper.value == BuiltinShellStatus.Running)
        while (true) {
            combine(service, helper, unlocked, offByUser) { _, _, _, _ -> broken() }.first { it }
            val gaveUp = try {
                repair(service, ::broken)
            } finally {
                restarting = false
                _phase.value = RepairPhase.Idle
            }
            if (gaveUp) service.first { it.connected }
        }
    }

    /** True when both attempts failed. Otherwise the next loss, or the return of a missing helper, starts it anew. */
    private suspend fun repair(service: StateFlow<A11yObservation>, broken: () -> Boolean): Boolean {
        var error: String? = null
        for (attempt in 1..MAX_ATTEMPTS) {
            if (attempt == 1) _phase.value = RepairPhase.Pending
            delay(if (attempt == 1) GRACE_MS else BACKOFF_MS)
            if (service.value.connected) {
                if (attempt > 1) _last.value = RepairOutcome(true, now(), attempt - 1, null)
                return false
            }
            if (!broken()) return false
            _phase.value = RepairPhase.Repairing
            restarting = true
            error = restartOnce(attempt)
            if (error == null && withTimeoutOrNull(CONNECT_TIMEOUT_MS) { service.first { it.connected } } != null) {
                _last.value = RepairOutcome(true, now(), attempt, null)
                return false
            }
            restarting = false
        }
        _last.value = RepairOutcome(false, now(), MAX_ATTEMPTS, error)
        return true
    }

    /** Returns the error, or null when the restart worked. */
    private suspend fun restartOnce(attempt: Int): String? = try {
        when (val result = restart(GAP_MS * attempt)) {
            PermissionResult.Done -> null
            PermissionResult.NoRunner -> "no shell"
            is PermissionResult.Failed -> result.detail
        }
    } catch (e: Exception) {
        passOnCancel(e)
        e.message ?: e.javaClass.simpleName
    }

    /** Our own restart also takes the service out for a moment. Everything else that does is the user. */
    private suspend fun followTheUser(service: StateFlow<A11yObservation>) {
        var before = service.value.enabled
        service.collect { seen ->
            val enabled = seen.enabled
            if (enabled) {
                if (offByUser.value) {
                    offByUser.value = false
                    switchedByUser(true)
                }
            } else if (before && !restarting) {
                offByUser.value = true
                switchedByUser(false)
            }
            before = enabled
        }
    }

    companion object {
        const val GRACE_MS = 3_000L
        const val MAX_ATTEMPTS = 2
        /** Pause between out and in, doubled for the second try. */
        const val GAP_MS = 1_000L
        const val BACKOFF_MS = 5_000L
        const val CONNECT_TIMEOUT_MS = 8_000L
        /** All waits together are 27 s. The rest is for the commands. */
        const val WORST_CASE_MS = 29_000L

        /** Waits [baseMs], and only while a repair runs up to [capMs]. */
        suspend fun <T : Any> awaitService(
            service: StateFlow<T?>,
            phase: StateFlow<RepairPhase>,
            baseMs: Long,
            capMs: Long = WORST_CASE_MS,
        ): T? {
            withTimeoutOrNull(baseMs) { service.first { it != null } }?.let { return it }
            if (phase.value == RepairPhase.Idle || capMs <= baseMs) return service.value
            return withTimeoutOrNull(capMs - baseMs) {
                combine(service, phase) { s, p -> s to p }.first { (s, p) -> s != null || p == RepairPhase.Idle }.first
            } ?: service.value
        }
    }
}

/** Tells at app start whether the service got lost since the last run. */
object A11yStartCheckEngine {
    const val CONNECT_WAIT_MS = 5_000L

    fun loss(initial: A11yObservation, connectedSoon: Boolean, expected: Boolean): A11yLoss? = when {
        !expected || initial.connected -> null
        !initial.enabled -> A11yLoss.Removed
        else -> A11yLoss.Unbound.takeIf { !connectedSoon }
    }
}
