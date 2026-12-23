package com.shlok.ezer.i18n

import com.shlok.ezer.platform.R
import com.shlok.ezer.core.agent.GoalChecklist
import com.shlok.ezer.core.agent.RunProgress

object TaskStatusCopy {
    val STOP_SUMMARIZING: String get() = tr(R.string.stop_summarizing)

    fun callingMcp(connector: String): String = tr(R.string.progress_calling_mcp, connector)

    fun calledMcp(connector: String): String = tr(R.string.progress_called_mcp, connector)

    fun progress(p: RunProgress): String = when (p) {
        is RunProgress.Replay -> tr(R.string.progress_replay, p.step, p.total)
        is RunProgress.Batch -> trPlural(R.plurals.progress_batch, p.steps)
        is RunProgress.Task -> p.goals?.let(::goals) ?: p.display
        is RunProgress.WaitingForApp -> tr(R.string.progress_waiting_app, p.app)
    }

    fun goals(goals: GoalChecklist) = tr(
        if (goals.stale) R.string.chat_last_confirmed_goals else R.string.chat_confirmed_goals,
        goals.confirmed.size,
        goals.items.size,
    )

    fun paymentLines(item: String?, amount: String?, address: String?): String? =
        listOfNotNull(
            item?.takeIf { it.isNotBlank() }?.let { tr(R.string.payment_item, it) },
            amount?.takeIf { it.isNotBlank() }?.let { tr(R.string.payment_amount, it) },
            address?.takeIf { it.isNotBlank() }?.let { tr(R.string.payment_address, it) },
        ).joinToString("\n").ifEmpty { null }

    fun accessibilityUnavailable(enabled: Boolean): String =
        tr(if (enabled) R.string.task_a11y_not_running else R.string.task_no_a11y)

    val SANDBOX_ONLINE: String get() = tr(R.string.sandbox_online)

    val RUNTIME_PREPARING: String get() = tr(R.string.runtime_preparing)

    fun sandboxCommand(command: String, network: Boolean, clean: (String) -> String = { it }): String =
        sandboxLine(tr(R.string.sandbox_command_prefix), command, 40, network, clean)

    fun sandboxScript(network: Boolean): String =
        tr(R.string.sandbox_script) + if (network) " · $SANDBOX_ONLINE" else ""

    fun sandboxProgress(text: String, network: Boolean, clean: (String) -> String = { it }): String =
        sandboxLine("", text, 60, network, clean)

    private fun sandboxLine(prefix: String, text: String, max: Int, network: Boolean, clean: (String) -> String): String {
        val one = clean(text.replace(Regex("\\s+"), " "))
        val cut = if (one.codePointCount(0, one.length) > max) one.substring(0, one.offsetByCodePoints(0, max)) + "…" else one
        return prefix + cut + if (network) " · $SANDBOX_ONLINE" else ""
    }
}
