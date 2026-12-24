package com.shlok.ezer.i18n

import com.shlok.ezer.core.agent.GoalChecklist
import com.shlok.ezer.core.agent.RunProgress
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.platform

object TaskStatusCopy {
    val STOP_SUMMARIZING: String get() = S.platform.stopSummarizing

    fun callingMcp(connector: String): String = S.platform.progressCallingMcp(connector = connector)

    fun calledMcp(connector: String): String = S.platform.progressCalledMcp(connector = connector)

    fun progress(p: RunProgress): String = when (p) {
        is RunProgress.Replay -> S.platform.progressReplay(step = p.step, total = p.total)
        is RunProgress.Batch -> S.platform.progressBatch(steps = p.steps)
        is RunProgress.Task -> p.goals?.let(::goals) ?: p.display
        is RunProgress.WaitingForApp -> S.platform.progressWaitingApp(app = p.app)
    }

    fun goals(goals: GoalChecklist) = (if (goals.stale) S.platform.chatLastConfirmedGoals(confirmed = goals.confirmed.size, total = goals.items.size) else S.platform.chatConfirmedGoals(confirmed = goals.confirmed.size, total = goals.items.size))

    fun paymentLines(item: String?, amount: String?, address: String?): String? =
        listOfNotNull(
            item?.takeIf { it.isNotBlank() }?.let { S.platform.paymentItem(item = it) },
            amount?.takeIf { it.isNotBlank() }?.let { S.platform.paymentAmount(amount = it) },
            address?.takeIf { it.isNotBlank() }?.let { S.platform.paymentAddress(address = it) },
        ).joinToString("\n").ifEmpty { null }

    fun accessibilityUnavailable(enabled: Boolean): String =
        (if (enabled) S.platform.taskA11yNotRunning else S.platform.taskNoA11y)

    val SANDBOX_ONLINE: String get() = S.platform.sandboxOnline

    val RUNTIME_PREPARING: String get() = S.platform.runtimePreparing

    fun sandboxCommand(command: String, network: Boolean, clean: (String) -> String = { it }): String =
        sandboxLine(S.platform.sandboxCommandPrefix, command, 40, network, clean)

    fun sandboxScript(network: Boolean): String =
        S.platform.sandboxScript + if (network) " · $SANDBOX_ONLINE" else ""

    fun sandboxProgress(text: String, network: Boolean, clean: (String) -> String = { it }): String =
        sandboxLine("", text, 60, network, clean)

    private fun sandboxLine(prefix: String, text: String, max: Int, network: Boolean, clean: (String) -> String): String {
        val one = clean(text.replace(Regex("\\s+"), " "))
        val cut = if (one.codePointCount(0, one.length) > max) one.substring(0, one.offsetByCodePoints(0, max)) + "…" else one
        return prefix + cut + if (network) " · $SANDBOX_ONLINE" else ""
    }
}
