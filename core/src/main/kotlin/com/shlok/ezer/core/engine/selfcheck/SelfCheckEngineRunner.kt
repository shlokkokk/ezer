package com.shlok.ezer.core.engine.selfcheck

import com.shlok.ezer.core.selfcheck.Advice
import com.shlok.ezer.core.selfcheck.CheckOutcome
import com.shlok.ezer.core.selfcheck.CheckResult
import com.shlok.ezer.core.selfcheck.CheckStatus
import com.shlok.ezer.core.selfcheck.DeviceFacts
import com.shlok.ezer.core.selfcheck.SelfCheck
import com.shlok.ezer.core.selfcheck.SelfCheckPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class SelfCheckEngineState(
    val phase: Phase = Phase.Idle,
    val results: List<CheckResult> = SelfCheck.entries.map { CheckResult(it) },
    val facts: DeviceFacts? = null,
    val elapsedMs: Long = 0L,
) {
    enum class Phase { Idle, Running, Done, Cancelled }

    fun of(check: SelfCheck): CheckResult = results[check.ordinal]

    val ended: Boolean get() = phase == Phase.Done || phase == Phase.Cancelled
}

class SelfCheckEngineRunner(
    private val port: SelfCheckPort,
    private val now: () -> Long = System::currentTimeMillis,
    private val budgetMs: Long = TOTAL_BUDGET_MS,
) {
    private val _state = MutableStateFlow(SelfCheckEngineState())
    val state: StateFlow<SelfCheckEngineState> = _state.asStateFlow()

    suspend fun run(): SelfCheckEngineState {
        val start = now()
        _state.value = SelfCheckEngineState(phase = SelfCheckEngineState.Phase.Running)
        try {
            for (check in SelfCheck.entries) {
                runStep(check, start)
            }
            finish(SelfCheckEngineState.Phase.Done, start)
        } catch (e: CancellationException) {
            finish(SelfCheckEngineState.Phase.Cancelled, start)
            throw e
        } finally {
            withContext(NonCancellable) {
                try {
                    port.release()
                } catch (_: Exception) {
                }
            }
        }
        return _state.value
    }

    private suspend fun runStep(check: SelfCheck, start: Long) {
        val snapshot = _state.value.results
        val blocker = check.needs.firstOrNull { !snapshot[it.ordinal].status.passed }
        if (blocker != null) {
            val statusWord = snapshot[blocker.ordinal].status.name.lowercase()
            updateResult(
                CheckResult(
                    check = check,
                    status = CheckStatus.Skipped,
                    detail = "needs ${blocker.key} ($statusWord)",
                    blockedBy = blocker,
                ),
            )
            return
        }
        val remaining = budgetMs - (now() - start)
        if (remaining <= 0L) {
            updateResult(CheckResult(check, CheckStatus.Skipped, "out of time", Advice.OutOfTime))
            return
        }
        updateResult(CheckResult(check, CheckStatus.Running))
        val stepStart = now()
        val limit = minOf(check.timeoutMs, remaining)
        val outcome = try {
            withTimeoutOrNull(limit) {
                if (check == SelfCheck.DEVICE) checkDevice() else port.check(check)
            } ?: CheckOutcome.fail("timed out after ${ceilSeconds(limit)} s", Advice.TimedOut)
        } catch (_: TimeoutCancellationException) {
            CheckOutcome.fail("timed out inside the check", Advice.TimedOut)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CheckOutcome.fail("error: ${e.javaClass.simpleName}", Advice.Error)
        }
        updateResult(CheckResult(check, outcome.status, outcome.detail, outcome.advice, durationMs = (now() - stepStart).coerceAtLeast(0L)))
        _state.update { it.copy(elapsedMs = (now() - start).coerceAtLeast(0L)) }
    }

    private suspend fun checkDevice(): CheckOutcome {
        val facts = port.facts()
        _state.update { it.copy(facts = facts) }
        return judgeDevice(facts)
    }

    private fun updateResult(result: CheckResult) {
        _state.update { current ->
            current.copy(results = current.results.map { if (it.check == result.check) result else it })
        }
    }

    private fun finish(phase: SelfCheckEngineState.Phase, start: Long) {
        _state.update { current ->
            current.copy(
                phase = phase,
                elapsedMs = (now() - start).coerceAtLeast(0L),
                results = current.results.map { existing ->
                    if (existing.status.final) existing else CheckResult(existing.check, CheckStatus.Skipped, "cancelled", Advice.Cancelled)
                },
            )
        }
    }

    companion object {
        const val TOTAL_BUDGET_MS: Long = 90_000L

        private fun ceilSeconds(ms: Long): Long = (ms + 999L) / 1_000L

        fun judgeDevice(f: DeviceFacts): CheckOutcome {
            val wireless = when (f.wirelessDebugging) {
                true -> "present"
                false -> "missing"
                null -> "unknown"
            }
            val abi = f.abis.firstOrNull() ?: "unknown ABI"
            val detail = "Android ${f.androidRelease} (SDK ${f.sdk}), $abi, wireless debugging $wireless"
            return when {
                f.sdk < DeviceFacts.MIN_PHONE_SDK ->
                    CheckOutcome.fail("$detail; phone control needs Android 12+", Advice.PhoneTooOld)
                f.phoneControlUnavailable ->
                    CheckOutcome.fail("$detail, developer options page missing; phone control unavailable in this environment", Advice.PhoneControlUnavailable)
                f.wirelessDebugging == false ->
                    CheckOutcome.partial(detail, Advice.NoWirelessDebugging)
                else ->
                    CheckOutcome.pass(detail)
            }
        }
    }
}
