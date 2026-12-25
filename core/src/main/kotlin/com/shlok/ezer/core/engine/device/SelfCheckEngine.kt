package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.selfcheck.Advice
import com.shlok.ezer.core.selfcheck.CheckOutcome
import com.shlok.ezer.core.selfcheck.CheckResult
import com.shlok.ezer.core.selfcheck.CheckStatus
import com.shlok.ezer.core.selfcheck.DeviceFacts
import com.shlok.ezer.core.selfcheck.SelfCheck
import com.shlok.ezer.core.selfcheck.SelfCheckPort
import com.shlok.ezer.core.selfcheck.SelfCheckState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Runs the twelve checks one after another inside one time budget. A second run waits for the first. */
class SelfCheckEngine(
    private val port: SelfCheckPort,
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
    private val budgetMs: Long = 90_000L,
) {
    private val oneRun = Mutex()
    private val _state = MutableStateFlow(SelfCheckState(results = pending()))
    val state: StateFlow<SelfCheckState> = _state.asStateFlow()

    suspend fun run(): SelfCheckState = oneRun.withLock {
        val startedAt = now()
        fun update(change: (SelfCheckState) -> SelfCheckState) {
            _state.value = change(_state.value).copy(elapsedMs = now() - startedAt)
        }
        fun put(result: CheckResult) = update { s -> s.copy(results = s.results.map { if (it.check == result.check) result else it }) }

        _state.value = SelfCheckState(SelfCheckState.Phase.Running, pending())
        try {
            try {
                val facts = readFacts()
                update { it.copy(facts = facts) }
                for (check in SelfCheck.entries) {
                    put(CheckResult(check, CheckStatus.Running))
                    put(one(check, budgetMs - (now() - startedAt)))
                }
            } finally {
                // Not cancellable, but not endless either: a release that hangs must not hold the next run.
                withContext(NonCancellable) { withTimeoutOrNull(RELEASE_MS) { quietly { port.release() } } }
            }
        } catch (e: CancellationException) {
            update { s -> s.copy(phase = SelfCheckState.Phase.Cancelled, results = s.results.map(::cancelled)) }
            throw e
        }
        update { it.copy(phase = SelfCheckState.Phase.Done) }
        _state.value
    }

    private suspend fun readFacts(): DeviceFacts? = withTimeoutOrNull(SelfCheck.DEVICE.timeoutMs) { quietly { port.facts() } }

    private suspend fun one(check: SelfCheck, leftMs: Long): CheckResult {
        val blocker = check.needs.map(_state.value::of).firstOrNull { !it.status.passed }
        if (blocker != null) {
            val why = "needs ${blocker.check.key} (${blocker.status.name.lowercase()})"
            return CheckResult(check, CheckStatus.Skipped, why, blockedBy = blocker.check)
        }
        if (leftMs <= 0) return CheckResult(check, CheckStatus.Skipped, "out of time", Advice.OutOfTime)
        val since = now()
        val outcome = outcome(check, minOf(check.timeoutMs, leftMs))
        return CheckResult(check, outcome.status, outcome.detail, outcome.advice, durationMs = now() - since)
    }

    private suspend fun outcome(check: SelfCheck, limitMs: Long): CheckOutcome = withTimeoutOrNull(limitMs) {
        try {
            port.check(check)
        } catch (e: TimeoutCancellationException) {
            passOnCancel(e)
            CheckOutcome.fail("timed out inside the check", Advice.TimedOut)
        } catch (e: Exception) {
            passOnCancel(e)
            // Only the kind of error: its message may hold private data and this text gets sent in.
            CheckOutcome.fail("error: ${e.javaClass.simpleName}", Advice.Error)
        }
    } ?: CheckOutcome.fail("timed out after ${(limitMs + 999) / 1000} s", Advice.TimedOut)

    private fun cancelled(result: CheckResult): CheckResult =
        if (result.status.final) result else CheckResult(result.check, CheckStatus.Skipped, "cancelled", Advice.Cancelled)

    private suspend fun <T> quietly(block: suspend () -> T): T? = try {
        block()
    } catch (e: Exception) {
        passOnCancel(e)
        null
    }

    companion object {
        private const val RELEASE_MS = 15_000L

        private fun pending() = SelfCheck.entries.map { CheckResult(it) }

        fun judgeDevice(f: DeviceFacts): CheckOutcome {
            val phone = "Android ${f.androidRelease} (SDK ${f.sdk}), ${SelfCheckReportRenderer.abi(f)}, " +
                "wireless debugging ${SelfCheckReportRenderer.presence(f.wirelessDebugging) ?: "unknown"}"
            return when {
                f.sdk < DeviceFacts.MIN_PHONE_SDK ->
                    CheckOutcome.fail("$phone; phone control needs Android 12+", Advice.PhoneTooOld)
                f.phoneControlUnavailable -> CheckOutcome.fail(
                    "$phone, developer options page missing; phone control unavailable in this environment",
                    Advice.PhoneControlUnavailable,
                )
                f.wirelessDebugging == false -> CheckOutcome.partial(phone, Advice.NoWirelessDebugging)
                else -> CheckOutcome.pass(phone)
            }
        }
    }
}
