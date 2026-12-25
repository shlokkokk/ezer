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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.ceil

/**
 * Runs the 12 ordered phone self-checks within a 90s total budget and emits live state updates.
 * Serializes concurrent runs so two runs cannot overwrite each other's state.
 */
class SelfCheckEngine(
    private val port: SelfCheckPort,
    private val now: () -> Long = System::currentTimeMillis,
    private val budgetMs: Long = 90_000L,
) {
    private val runLock = Mutex()
    private val _state = MutableStateFlow(SelfCheckState(results = initialResults()))
    val state: StateFlow<SelfCheckState> = _state.asStateFlow()

    suspend fun run(): SelfCheckState = runLock.withLock {
        val startedAt = now()
        val deadline = startedAt + budgetMs
        val results = initialResults().toMutableList()
        var facts: DeviceFacts? = null
        _state.value = SelfCheckState(SelfCheckState.Phase.Running, results.toList(), null, 0L)

        try {
            facts = runCatchingExceptCancel { port.facts() }
            _state.value = SelfCheckState(SelfCheckState.Phase.Running, results.toList(), facts, now() - startedAt)

            for (i in SelfCheck.entries.indices) {
                val check = SelfCheck.entries[i]
                val blocker = check.needs.firstOrNull { dep -> !results[dep.ordinal].status.passed }
                if (blocker != null) {
                    val bStatus = results[blocker.ordinal].status.name.lowercase()
                    results[i] = CheckResult(
                        check = check,
                        status = CheckStatus.Skipped,
                        detail = "needs ${blocker.key} ($bStatus)",
                        blockedBy = blocker,
                    )
                    _state.value = SelfCheckState(SelfCheckState.Phase.Running, results.toList(), facts, now() - startedAt)
                    continue
                }

                val remaining = deadline - now()
                if (remaining <= 0L) {
                    results[i] = CheckResult(check, CheckStatus.Skipped, "out of time", Advice.OutOfTime)
                    _state.value = SelfCheckState(SelfCheckState.Phase.Running, results.toList(), facts, now() - startedAt)
                    continue
                }

                results[i] = CheckResult(check, CheckStatus.Running)
                _state.value = SelfCheckState(SelfCheckState.Phase.Running, results.toList(), facts, now() - startedAt)

                val limit = minOf(check.timeoutMs, remaining)
                val stepStart = now()
                val outcome = executeCheck(check, limit)
                val dur = (now() - stepStart).coerceAtLeast(0L)
                results[i] = CheckResult(
                    check = check,
                    status = outcome.status,
                    detail = outcome.detail,
                    advice = outcome.advice,
                    durationMs = dur,
                )
                _state.value = SelfCheckState(SelfCheckState.Phase.Running, results.toList(), facts, now() - startedAt)
            }

            val finalState = SelfCheckState(SelfCheckState.Phase.Done, results.toList(), facts, now() - startedAt)
            _state.value = finalState
            finalState
        } catch (c: CancellationException) {
            for (i in results.indices) {
                if (!results[i].status.final) {
                    results[i] = CheckResult(results[i].check, CheckStatus.Skipped, "cancelled", Advice.Cancelled)
                }
            }
            _state.value = SelfCheckState(SelfCheckState.Phase.Cancelled, results.toList(), facts, now() - startedAt)
            throw c
        } finally {
            withContext(NonCancellable) {
                runCatching { port.release() }
            }
        }
    }

    private suspend fun executeCheck(check: SelfCheck, limitMs: Long): CheckOutcome {
        return try {
            withTimeout(limitMs) {
                port.check(check)
            }
        } catch (c: CancellationException) {
            // Distinguish our withTimeout from an outer coroutine cancellation.
            if (c.javaClass.name == "kotlinx.coroutines.TimeoutCancellationException") {
                val secs = ceil(limitMs / 1000.0).toLong().coerceAtLeast(1L)
                CheckOutcome.fail("timed out after $secs s", Advice.TimedOut)
            } else {
                throw c
            }
        } catch (t: Throwable) {
            CheckOutcome.fail("error: ${t.javaClass.simpleName}", Advice.Error)
        }
    }

    private inline fun <T> runCatchingExceptCancel(block: () -> T): T? = try {
        block()
    } catch (c: CancellationException) {
        throw c
    } catch (_: Throwable) {
        null
    }

    companion object {
        private fun initialResults(): List<CheckResult> =
            SelfCheck.entries.map { CheckResult(check = it, status = CheckStatus.Pending) }

        fun judgeDevice(f: DeviceFacts): CheckOutcome {
            if (f.sdk < DeviceFacts.MIN_PHONE_SDK) {
                return CheckOutcome.fail("Android ${f.androidRelease} (SDK ${f.sdk}) is too old", Advice.PhoneTooOld)
            }
            if (f.phoneControlUnavailable) {
                return CheckOutcome.fail("phone control unavailable on this ROM", Advice.PhoneControlUnavailable)
            }
            if (f.wirelessDebugging == false) {
                return CheckOutcome.partial("wireless debugging is off or missing", Advice.NoWirelessDebugging)
            }
            return CheckOutcome.pass("${f.modelName}, Android ${f.androidRelease}")
        }
    }
}

object SelfCheckReportRenderer {
    const val HEADER = "Ezer self-check"
    const val ISSUE_TEMPLATE = "device-report.yml"
    private const val EM_DASH = "\u2014"
    private const val MAX_DETAIL = 200
    private const val MAX_TAIL = 200

    fun render(state: SelfCheckState, sanitize: (String) -> String = { it }): String {
        val f = state.facts
        val counts = state.results.groupingBy { it.status }.eachCount()
        val sb = StringBuilder()
        if (f != null) {
            sb.append("$HEADER ${f.appVersion} (${f.appBuild})\n")
            val ramGb = String.format(Locale.US, "%.1f GB", f.ramBytes / 1_073_741_824.0)
            sb.append("Device: ${f.modelName}, Android ${f.androidRelease} (SDK ${f.sdk}), ${f.abis.joinToString(",")}, $ramGb, ${f.screenWidth}x${f.screenHeight}\n")
            f.rom?.let { sb.append("ROM: $it\n") }
            sb.append("Wireless debugging: ${f.wirelessDebugging ?: "unknown"}\n")
            sb.append("Developer options: ${f.developerOptionsPage ?: "unknown"}\n")
        } else {
            sb.append("$HEADER\nDevice: unknown\n")
        }
        sb.append(
            "Results: ${counts[CheckStatus.Pass] ?: 0} pass, ${counts[CheckStatus.Partial] ?: 0} partial, " +
                "${counts[CheckStatus.Fail] ?: 0} fail, ${counts[CheckStatus.Skipped] ?: 0} skipped\n\n"
        )
        for (r in state.results) {
            sb.append(line(r)).append('\n')
        }
        return sanitize(sb.toString().trimEnd())
    }

    fun line(r: CheckResult): String {
        val oneLine = r.detail.replace(Regex("[\\r\\n]+"), " ").trim()
        val clipped = if (oneLine.length > MAX_DETAIL) clipEndSafe(oneLine, MAX_DETAIL) else oneLine
        return "${r.check.number} ${r.check.key}: ${label(r.status)} $EM_DASH $clipped"
    }

    fun label(s: CheckStatus): String = when (s) {
        CheckStatus.Pass -> "PASS"
        CheckStatus.Partial -> "PARTIAL"
        CheckStatus.Fail -> "FAIL"
        CheckStatus.Skipped -> "SKIP"
        CheckStatus.Running -> "RUN"
        CheckStatus.Pending -> "WAIT"
    }

    fun issueTitle(f: DeviceFacts?): String =
        if (f == null) "[Compatibility]" else "[Compatibility] Android ${f.androidRelease} ${f.model}"

    fun issueUrl(newIssue: String, f: DeviceFacts?): String {
        val encodedTitle = URLEncoder.encode(issueTitle(f), StandardCharsets.UTF_8.name()).replace("+", "%20")
        val sep = if ('?' in newIssue) '&' else '?'
        return "$newIssue${sep}template=$ISSUE_TEMPLATE&title=$encodedTitle"
    }

    fun tail(text: String?, max: Int = MAX_TAIL, sanitize: (String) -> String = { it }): String? {
        if (text.isNullOrBlank()) return null
        val cleaned = sanitize(text).replace(Regex("[\\r\\n]+"), " ").trim()
        if (cleaned.isEmpty()) return null
        if (cleaned.length <= max) return cleaned
        var start = cleaned.length - max
        if (start > 0 && Character.isLowSurrogate(cleaned[start])) {
            start++
        }
        return "\u2026" + cleaned.substring(start)
    }

    private fun clipEndSafe(text: String, max: Int): String {
        if (text.length <= max) return text
        var end = max
        if (end > 0 && Character.isHighSurrogate(text[end - 1])) {
            end--
        }
        return text.substring(0, end)
    }
}
