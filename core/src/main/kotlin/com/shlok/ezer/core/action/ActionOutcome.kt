package com.shlok.ezer.core.action

import com.shlok.ezer.core.person.Outside
import com.shlok.ezer.core.person.PersonVerdict
import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.safety.guard.GuardVerdict
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.tool.ToolExecution
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

sealed interface ActionOutcome {
    
    val before: List<GuardVerdict>

    
    data class Refused(
        val code: String, val content: JsonObject, override val before: List<GuardVerdict>, val hit: Irreversible? = null,
    ) : ActionOutcome

    
    data class Ran(
        val exec: ToolExecution, override val before: List<GuardVerdict>, val after: List<GuardVerdict>, val content: JsonObject,
        val durationMs: Long, val shotId: Int? = null, val picture: ByteArray? = null, val seen: ScreenSnapshot? = null,
    ) : ActionOutcome {
        val verdicts: List<GuardVerdict> get() = before + after
    }

    
    data class Cancelled(override val before: List<GuardVerdict>) : ActionOutcome
}

fun ActionOutcome.execution(): ToolExecution = when (this) {
    is ActionOutcome.Ran -> exec
    is ActionOutcome.Refused -> ToolExecution(content)
    is ActionOutcome.Cancelled -> ToolExecution(buildJsonObject { put("ok", false); put("error", "cancelled"); put("executed", false) })
}

internal object Refusals {
    const val PERSON = "person_unclear"
    const val OUTSIDE = "outside_target"
    const val PREVIEW = "preview_only"
    /** Marks a step held back only because the owner wants to be asked first. It has nothing to do with money. */
    const val ASK_FIRST = "ask_first"

    const val SINGLE_USE = "One approval lets through only the next matching action, and that action uses it up whether it succeeds or not."
    const val OWN_APP = "own_app"
    const val PAYMENT_TAKEOVER = "The user completes payment with their own hands; do not use request_confirmation: after opening the payment page, call hand_to_user(reason=payment), " +
        "with item as the product (variant, quantity), amount as the amount due shown on screen, and address as the delivery address."

    fun content(code: String, style: RefusalStyle, before: List<GuardVerdict>, hit: Irreversible?, reason: String?): JsonObject = when (style) {
        RefusalStyle.Model -> if (code == "approval_unavailable") notRun(code,
            "This step spends money (or cannot be done for a task started from here), and this run cannot collect the user's approval: " +
                "payments are approved only on the phone. The action was not run. Do not retry it in this run; " +
                "tell the user this step is waiting for them to do it on the phone.") {
            hit?.let { put("action", it.action.name); put("matched", it.matched) }
            put("counts_as_failure", false)
        } else if (hit == null) notRun(code, if (code == OWN_APP) Feedback["own_app"] else code) else {
            val blocked = if (reason != null) mismatch(hit, reason) else required(hit)
            if (before.isEmpty()) blocked else JsonObject(blocked + ("guard" to JsonArray(before.map { it.toJson() })))
        }
        RefusalStyle.Script -> {
            val message = when (code) {
                "guard_stopped" -> "Ezer's operation guard stopped the task."
                "confirmation_required" -> "this step spends money (${hit?.matched})"
                "confirmation_mismatch" -> "this payment step (${hit?.matched}) does not match what the user approved ($reason)"
                "approval_unavailable" -> "this step spends money (or cannot be done for a task started from here) and this run cannot get the user's approval; the action was not run"
                "target_unresolved" -> "that ref is not on the latest snapshot; call ezer.snapshot() again"
                OWN_APP -> Feedback["own_app"]
                else -> error("unknown refusal $code")
            }
            notRun(code, message) { hit?.let { put("action", it.action.name); put("matched", it.matched) } }
        }
        RefusalStyle.Code -> notRun(code, code)
    }

    fun preview(): JsonObject = buildJsonObject {
        put("ok", false); put("error", PREVIEW); put("message", Feedback["preview"])
        put("executed", false); put("recoverable", true); put("counts_as_failure", false)
    }

    
    fun unavailable(): JsonObject = buildJsonObject {
        put("ok", false); put("error", "approval_unavailable"); put("message", Feedback["approval.unavailable"])
        put("executed", false); put("recoverable", false); put("counts_as_failure", false)
    }

    /** The message was not sent, because it is not certain that this is who the user means. */
    fun person(v: PersonVerdict): JsonObject = buildJsonObject {
        put("ok", false); put("error", PERSON); put("executed", false); put("recoverable", true); put("counts_as_failure", false)
        when (v) {
            is PersonVerdict.Elsewhere -> put("message", Feedback.format("person.elsewhere", "said" to v.said,
                "meant" to listOf(v.meant.name).plus(v.meant.numbers.take(1)).joinToString(", ")))
            is PersonVerdict.Unknown -> {
                put("fits", JsonArray(v.people.map { JsonPrimitive(it.name) }))
                v.answer?.let { put("answer", it) }
                put("message", Feedback.format(when { v.asksLater -> "person.later"; v.answer != null -> "person.answered"; else -> "person.unclear" }, "said" to v.said))
            }
            is PersonVerdict.Go -> error("nothing was refused")
        }
    }

    /** It would go somewhere the user never named, and they did not say yes to it. */
    fun outside(o: Outside): JsonObject = buildJsonObject {
        put("ok", false); put("error", OUTSIDE); put("to", o.to); put("executed", false); put("recoverable", true); put("counts_as_failure", false)
        put("message", Feedback[if (o.answered) "outside.declined" else "outside.not_asked"])
    }

    /** The owner wants to be asked first. A single step shows the card by itself, so the model only has to do it alone, or again. */
    fun askFirst(code: String, hit: Irreversible): JsonObject = buildJsonObject {
        put("ok", false); put("error", code); put(ASK_FIRST, true); put("action", hit.action.name); put("matched", hit.matched)
        put("message", Feedback[if (code == "confirmation_mismatch") "ask_first.changed" else "ask_first.alone"])
        put("executed", false); put("recoverable", true); put("counts_as_failure", false)
    }

    private fun required(hit: Irreversible) = buildJsonObject {
        put("ok", false); put("error", "confirmation_required")
        put("action", hit.action.name); put("matched", hit.matched)
        put("message", if (hit.action == IrrevAction.pay) "This step is a payment, so it was not run. $PAYMENT_TAKEOVER"
            else "This step spends money (${hit.action.name}), so it was not run. First call request_confirmation saying where, what is bought and how much it costs, and do it after the user approves. $SINGLE_USE")
        put("recoverable", true); put("counts_as_failure", false)
    }

    private fun mismatch(hit: Irreversible, reason: String) = buildJsonObject {
        put("ok", false); put("error", "confirmation_mismatch")
        put("action", hit.action.name); put("matched", hit.matched); put("reason", reason)
        put("message", "This step does not match the action the user approved ($reason). That approval is void, and this step was not run. " +
            "If it still needs doing, call request_confirmation again describing this step truthfully, and do it right after the user approves.")
        put("recoverable", true); put("counts_as_failure", false)
    }

    private fun notRun(error: String, message: String, extra: JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
        put("ok", false); put("error", error); put("message", message); put("executed", false)
        extra()
    }
}
