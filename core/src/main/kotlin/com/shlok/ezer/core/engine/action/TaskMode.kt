package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.core.action.ApprovalSettings
import com.shlok.ezer.core.run.RunProvenance

/** The mode saved under [name]. Nothing saved is the default, a name nobody knows never gives more freedom. */
fun savedMode(name: String?): ApprovalMode = when (name) {
    null -> ApprovalMode.Balanced
    else -> ApprovalMode.entries.firstOrNull { it.name == name } ?: ApprovalMode.Ask
}

/** The constants stand from strict to free. */
internal fun stricter(a: ApprovalMode, b: ApprovalMode): ApprovalMode = minOf(a, b)

/** The mode of one task: what the user makes stricter on the way counts at once, what they loosen counts from the next task on. */
class TaskMode(private val now: () -> ApprovalMode) : ApprovalSettings {
    private val atStart = read()

    override fun mode(): ApprovalMode = stricter(atStart, read())

    override val asksFirst: Boolean get() = mode() == ApprovalMode.Ask

    /** A task that became a preview on the way did real things before, so it is not called one. */
    override val previews: Boolean get() = atStart == ApprovalMode.Preview

    /** Settings that cannot be read must not mean less asking. */
    private fun read(): ApprovalMode = try { now() } catch (e: Exception) { ApprovalMode.Ask }
}

/** The mode of a helper task. It follows its parent also when that changes on the way, and is never freer. */
class HelperMode(private val parent: ApprovalSettings, private val run: RunProvenance) : ApprovalSettings {
    override fun mode(): ApprovalMode = ApprovalTable.modeFor(parent.mode(), run)
    override val asksFirst: Boolean get() = mode() == ApprovalMode.Ask
    override val previews: Boolean get() = parent.previews && mode() == ApprovalMode.Preview
}
