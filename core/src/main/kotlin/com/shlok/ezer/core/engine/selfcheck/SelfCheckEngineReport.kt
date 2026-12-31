package com.shlok.ezer.core.engine.selfcheck

import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.selfcheck.CheckResult
import com.shlok.ezer.core.selfcheck.CheckStatus
import com.shlok.ezer.core.selfcheck.DeviceFacts
import java.net.URLEncoder
import java.util.Locale

object SelfCheckEngineReport {
    const val HEADER = "Ezer self-check"
    const val ISSUE_TEMPLATE = "device-report.yml"
    private const val MAX_DETAIL = 200
    private val SPACES = Regex("\\s+")

    fun render(state: SelfCheckEngineState, sanitize: (String) -> String = Redactor::text): String {
        val raw = buildString {
            val f = state.facts
            appendLine("$HEADER ${f?.appVersion ?: "?"} (build ${f?.appBuild ?: "?"})")
            if (f != null) {
                val abi = f.abis.firstOrNull() ?: "unknown ABI"
                appendLine("Device: ${f.modelName}, Android ${f.androidRelease} (SDK ${f.sdk}), $abi, RAM ${formatGb(f.ramBytes)}, ${f.screenWidth}x${f.screenHeight}")
                f.rom?.let { appendLine("ROM: $it") }
                val wireless = when (f.wirelessDebugging) {
                    true -> "present"
                    false -> "missing"
                    null -> "unknown"
                }
                appendLine("Wireless debugging: $wireless")
                f.developerOptionsPage?.let { appendLine("Developer options page: ${if (it) "present" else "missing"}") }
                if (f.phoneControlUnavailable) appendLine("Phone control: unavailable in this environment")
            } else {
                appendLine("Device: unknown")
            }
            appendLine(summary(state))
            appendLine()
            for (r in state.results) appendLine(line(r))
        }.trimEnd() + "\n"
        return sanitize(raw)
    }

    fun line(result: CheckResult): String {
        val detail = oneLine(result.detail)
        val base = "${result.check.number} ${result.check.key}: ${label(result.status)}"
        return if (detail.isEmpty()) base else "$base - $detail"
    }

    fun label(status: CheckStatus): String = when (status) {
        CheckStatus.Pending -> "PENDING"
        CheckStatus.Running -> "RUNNING"
        CheckStatus.Pass -> "PASS"
        CheckStatus.Partial -> "PARTIAL"
        CheckStatus.Fail -> "FAIL"
        CheckStatus.Skipped -> "SKIPPED"
    }

    fun issueTitle(f: DeviceFacts?): String =
        if (f == null) "[Compatibility]" else "[Compatibility] Android ${f.androidRelease} ${f.model.trim()}".trim()

    fun issueUrl(newIssue: String, f: DeviceFacts?): String =
        "$newIssue?template=$ISSUE_TEMPLATE&title=${encode(issueTitle(f))}"

    private fun summary(state: SelfCheckEngineState): String {
        val counts = state.results.groupingBy { it.status }.eachCount()
        fun n(s: CheckStatus) = counts[s] ?: 0
        val line = "${n(CheckStatus.Pass)} pass, ${n(CheckStatus.Partial)} partial, ${n(CheckStatus.Fail)} fail, ${n(CheckStatus.Skipped)} skipped"
        val secs = (state.elapsedMs + 500L) / 1_000L
        return if (state.phase == SelfCheckEngineState.Phase.Cancelled) {
            "Result: cancelled after $secs s; $line"
        } else {
            "Result: $line in $secs s"
        }
    }

    private fun oneLine(text: String): String {
        val flat = SPACES.replace(text, " ").trim()
        if (flat.length <= MAX_DETAIL) return flat
        val cut = MAX_DETAIL - 3
        val end = if (Character.isHighSurrogate(flat[cut - 1])) cut - 1 else cut
        return flat.substring(0, end) + "..."
    }

    private fun formatGb(bytes: Long): String =
        if (bytes <= 0L) "unknown" else String.format(Locale.ROOT, "%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))

    private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
