package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.engine.run.ManualControl
import com.shlok.ezer.core.engine.run.SKIPPED_FOR_NEW_MESSAGE
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.Irreversible
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What the model reads when a step was not made, or nobody knows. The codes are read by other parts and never change. */
internal object StepWords {
    const val EXECUTED = "executed"
    const val MAY_HAVE_HAPPENED = "may_have_happened"
    private const val NO_MISTAKE = "counts_as_failure"

    private const val UNCLEAR = "It was started and may have happened. Do not repeat it. Look first whether it went through, and if that cannot be seen, " +
        "tell the user or ask them."

    private fun notRun(code: String, message: String, recoverable: Boolean = true, more: JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
        put("ok", false); put("error", code); more(); put("message", message); put(EXECUTED, false); put("recoverable", recoverable); put(NO_MISTAKE, false)
    }

    private fun JsonObjectBuilder.of(hit: Irreversible?) { hit?.let { put("action", it.action.name); put("matched", it.matched) } }

    fun cancelled(happened: Happened = Happened.No): JsonObject = notRun("cancelled", "The task was stopped.", recoverable = false).let {
        if (happened == Happened.No) it else JsonObject(it + (EXECUTED to JsonPrimitive(true)))
    }

    fun newMessage(): JsonObject = notRun(SKIPPED_FOR_NEW_MESSAGE, "The user wrote something new, so this step was not run.")

    fun manual(e: ManualControl.Interrupted): JsonObject = notRun(ManualControl.CHANGED, e.message.orEmpty())

    fun guardStopped(): JsonObject = notRun("guard_stopped", "The task is being stopped because it goes round in circles.", recoverable = false)

    fun lockedMeanwhile(): JsonObject =
        notRun("screen_changed_during_lock", "The phone was locked in the meantime, so the step was not run. Read the screen again first.")

    fun appNotBack(message: String): JsonObject = notRun("target_app_restore_failed", message)

    /** [happened]: the step led there. [Happened.Maybe]: the app was only found to be blocked while it ran. */
    fun blockedApp(e: AppAccessDenied, happened: Happened): JsonObject = buildJsonObject {
        put("ok", false); put("error", e.code); put("message", e.message); put("retryable", false); put("package", e.packageName?.let(::JsonPrimitive) ?: JsonNull)
        when (happened) {
            Happened.No -> put(EXECUTED, false)
            Happened.Yes -> put(EXECUTED, true)
            Happened.Maybe -> put(MAY_HAVE_HAPPENED, true)
        }
    }

    fun ownApp(): JsonObject = notRun("own_app", Feedback["own_app"])

    fun preview(): JsonObject = notRun("preview_only", Feedback["preview"])

    fun nameless(): JsonObject = notRun("target_unresolved", "Nobody can say what is at that spot. Read the screen again and use a ref from it.")

    fun unavailable(hit: Irreversible?, money: Boolean): JsonObject = notRun("approval_unavailable", if (!money) Feedback["approval.unavailable"] else
        "This step spends money (or cannot be done for a task started from here), and this run cannot collect the user's approval: payments are approved only on the " +
            "phone. The action was not run. Do not retry it in this run; tell the user this step is waiting for them to do it on the phone.",
        recoverable = false) { of(hit) }

    /** For a caller that cannot ask. The model does this step again on its own, and is asked about it then. */
    fun askAlone(hit: Irreversible?, byMode: Boolean): JsonObject =
        if (byMode) notRun(REQUIRED, Feedback["ask_first.alone"]) { put("ask_first", true); of(hit) }
        else notRun(REQUIRED, (if (hit?.action == IrrevAction.order) "this step spends money" else "this step needs the user's yes") + " (${hit?.matched})") { of(hit) }

    fun spends(hit: Irreversible?): JsonObject = notRun(REQUIRED, when (hit?.action) {
        IrrevAction.pay -> Feedback["payment_takeover"]
        else -> "This step spends money (${hit?.action?.name}), so it was not run. First call request_confirmation saying where, what is bought and how much it " +
            "costs, and do it after the user approves. One approval lets through only the next matching action, and that action uses it up whether it succeeds or not."
    }) { of(hit) }

    fun changed(hit: Irreversible?): JsonObject = notRun(MISMATCH, Feedback["ask_first.changed"]) { put("ask_first", true); of(hit) }

    fun otherThanApproved(hit: Irreversible?, reason: String): JsonObject = notRun(MISMATCH,
        "This step does not match the action the user approved ($reason). That approval is void, and this step was not run. If it still needs doing, call " +
            "request_confirmation again describing this step truthfully, and do it right after the user approves.") { of(hit); put("reason", reason) }

    /** [counts]: it could have sent, bought or changed something. */
    fun timedOut(limitMs: Long, counts: Boolean): JsonObject = buildJsonObject {
        put("ok", false); put("error", "action_timeout"); put("recoverable", true)
        put("message", "the action did not finish within ${limitMs / 1000} s; read the screen before going on" + if (counts) ". $UNCLEAR" else "")
        if (counts) put(MAY_HAVE_HAPPENED, true)
    }

    /** A tool that broke down in the middle of something that counts. */
    fun unclear(content: JsonObject): JsonObject = JsonObject(content + mapOf(
        "message" to JsonPrimitive(listOfNotNull((content["message"] as? JsonPrimitive)?.content, UNCLEAR).joinToString(" ")),
        MAY_HAVE_HAPPENED to JsonPrimitive(true),
    ))

    const val REQUIRED = "confirmation_required"
    const val MISMATCH = "confirmation_mismatch"
    const val DECLINED = "confirmation_declined"
}
