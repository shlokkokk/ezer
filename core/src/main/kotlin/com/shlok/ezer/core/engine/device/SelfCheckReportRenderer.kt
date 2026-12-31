package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.selfcheck.CheckResult
import com.shlok.ezer.core.selfcheck.CheckStatus
import com.shlok.ezer.core.selfcheck.DeviceFacts
import com.shlok.ezer.core.selfcheck.SelfCheckState
import java.net.URLEncoder
import java.util.Locale

/** The text a user sends in. English on purpose, it is read by the maintainers. */
object SelfCheckReportRenderer {
    const val HEADER = "Ezer self-check"
    const val ISSUE_TEMPLATE = "device-report.yml"
    const val MAX_TAIL = 200
    private const val MAX_DETAIL = 200
    private const val GIB = 1024.0 * 1024 * 1024
    private const val NO_ABI = "unknown ABI"
    private val BLANKS = Regex("\\s+")

    /** [sanitize] sees the whole text last, so nothing gets past it. */
    fun render(state: SelfCheckState, sanitize: (String) -> String = { it }): String {
        val lines = head(state.facts) + result(state) + "" + state.results.map(::line)
        return sanitize(lines.joinToString("\n", postfix = "\n"))
    }

    private fun head(f: DeviceFacts?): List<String> {
        if (f == null) return listOf("$HEADER ? (build ?)", "Device: unknown")
        val ram = if (f.ramBytes > 0) "%.1f GB".format(Locale.ROOT, f.ramBytes / GIB) else "unknown"
        return listOfNotNull(
            "$HEADER ${f.appVersion} (build ${f.appBuild})",
            "Device: ${f.modelName}, Android ${f.androidRelease} (SDK ${f.sdk}), ${abi(f)}, RAM $ram, ${f.screenWidth}x${f.screenHeight}",
            f.rom?.let { "ROM: $it" },
            "Wireless debugging: ${presence(f.wirelessDebugging) ?: "unknown"}",
            presence(f.developerOptionsPage)?.let { "Developer options page: $it" },
            "Phone control: unavailable in this environment".takeIf { f.phoneControlUnavailable },
        )
    }

    private fun result(state: SelfCheckState): String {
        fun count(status: CheckStatus, word: String) = "${state.results.count { it.status == status }} $word"
        val seconds = "${(state.elapsedMs + 500) / 1000} s"
        val counts = listOf(
            count(CheckStatus.Pass, "pass"), count(CheckStatus.Partial, "partial"),
            count(CheckStatus.Fail, "fail"), count(CheckStatus.Skipped, "skipped"),
        ).joinToString()
        return if (state.phase == SelfCheckState.Phase.Cancelled) "Result: cancelled after $seconds; $counts" else "Result: $counts in $seconds"
    }

    fun line(r: CheckResult): String {
        val detail = oneLine(r.detail)
        val short = if (detail.length <= MAX_DETAIL) detail else detail.substring(0, whole(detail, MAX_DETAIL - 1)) + "\u2026"
        return "${r.check.number} ${r.check.key}: ${label(r.status)}" + if (short.isEmpty()) "" else " \u2014 $short"
    }

    fun label(s: CheckStatus): String = s.name.uppercase(Locale.ROOT)

    fun issueTitle(f: DeviceFacts?): String =
        "[Compatibility]" + if (f == null) "" else " Android ${f.androidRelease} ${f.model}"

    fun issueUrl(newIssue: String, f: DeviceFacts?): String =
        "$newIssue?template=$ISSUE_TEMPLATE&title=" + URLEncoder.encode(issueTitle(f), "UTF-8").replace("+", "%20")

    /** The end of a longer text for the diagnostics. Secrets go first: cutting before could leave half of one unrecognized. */
    fun tail(text: String?, max: Int = MAX_TAIL): String? {
        val line = oneLine(Redactor.text(text ?: return null))
        return when {
            line.isEmpty() -> null
            line.length <= max -> line
            else -> "\u2026" + line.substring(whole(line, line.length - max, forward = true))
        }
    }

    internal fun abi(f: DeviceFacts): String =
        f.abis.firstOrNull() ?: NO_ABI

    internal fun presence(there: Boolean?): String? = when (there) {
        true -> "present"
        false -> "missing"
        null -> null
    }

    private fun oneLine(text: String) = text.replace(BLANKS, " ").trim()

    /** Moves a cut that would fall into an emoji to its edge. */
    private fun whole(text: String, at: Int, forward: Boolean = false): Int = when {
        at !in 1 until text.length || !text[at].isLowSurrogate() || !text[at - 1].isHighSurrogate() -> at
        forward -> at + 1
        else -> at - 1
    }
}
