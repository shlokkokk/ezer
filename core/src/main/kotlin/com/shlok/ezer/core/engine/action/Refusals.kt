package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.engine.general.answer
import com.shlok.ezer.core.engine.run.ManualControl
import com.shlok.ezer.core.engine.tool.error
import com.shlok.ezer.core.person.Outside
import com.shlok.ezer.core.person.PersonVerdict
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.safety.gate.TargetAppRestoreFailed
import com.shlok.ezer.core.safety.guard.GuardVerdict
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** What a step that was not made is answered with. The codes are read by other parts and by saved records, so they never change. */
internal object Refusals {
    const val PERSON = "person_unclear"
    const val OUTSIDE = "outside_target"
    const val PREVIEW = "preview_only"
    const val OWN_APP = "own_app"
    const val GUARD = "guard_stopped"
    const val NAMELESS = "target_unresolved"
    const val REQUIRED = "confirmation_required"
    const val MISMATCH = "confirmation_mismatch"
    const val DECLINED = "confirmation_declined"
    const val UNAVAILABLE = "approval_unavailable"
    const val TIMEOUT = "action_timeout"

    /** Marks a step held back only because the owner wants to be asked first. It has nothing to do with money. */
    const val ASK_FIRST = "ask_first"

    /** Whether the step ran. With [MAYBE] nobody knows. */
    const val EXECUTED = "executed"
    const val MAYBE = "may_have_happened"

    private const val NO_MISTAKE = "counts_as_failure"
    private const val UNCLEAR = "It was started and may have happened. Do not repeat it. Look first whether it went through, and if that cannot be seen, " +
        "tell the user or ask them."
    private const val ONE_YES = "One approval lets through only the next matching action, and that action uses it up whether it succeeds or not."
    const val PAYMENT_TAKEOVER = "The user completes payment with their own hands; do not use request_confirmation: after opening the payment page, call hand_to_user(reason=payment), " +
        "with item as the product (variant, quantity), amount as the amount due shown on screen, and address as the delivery address."

    private fun refusal(code: String, message: String, more: JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
        put("ok", false)
        put("error", code)
        put("message", message)
        put(EXECUTED, false)
        more()
    }

    /** One the model can do something about, and that is no mistake of its own. */
    private fun open(code: String, message: String, more: JsonObjectBuilder.() -> Unit = {}) = refusal(code, message) {
        put("recoverable", true)
        put(NO_MISTAKE, false)
        more()
    }

    private fun JsonObjectBuilder.tell(hit: Irreversible) {
        put("action", hit.action.name)
        put("matched", hit.matched)
    }

    /** [guards]: what else was wrong with it. [reason]: how the step differs from what was approved. */
    fun content(code: String, tongue: Tongue, guards: List<GuardVerdict> = emptyList(), hit: Irreversible? = null, reason: String? = null): JsonObject =
        when (tongue) {
            Tongue.Code -> refusal(code, code)
            Tongue.Script -> refusal(code, forScript(code, hit, reason)) { hit?.let { tell(it) } }
            Tongue.Model -> when {
                code == UNAVAILABLE -> refusal(code, NO_PAYING_HERE) { hit?.let { tell(it) }; put(NO_MISTAKE, false) }
                hit == null -> refusal(code, if (code == OWN_APP) Feedback["own_app"] else code)
                else -> money(hit, reason).let { if (guards.isEmpty()) it else JsonObject(it + ("guard" to JsonArray(guards.map(GuardVerdict::toJson)))) }
            }
        }

    private const val NO_PAYING_HERE = "This step spends money (or cannot be done for a task started from here), and this run cannot collect the user's approval: " +
        "payments are approved only on the phone. The action was not run. Do not retry it in this run; tell the user this step is waiting for them to do it on the phone."

    /** What the model has to do first. The message says that the step was not run. */
    private fun money(hit: Irreversible, reason: String?): JsonObject = buildJsonObject {
        put("ok", false)
        put("error", if (reason == null) REQUIRED else MISMATCH)
        tell(hit)
        reason?.let { put("reason", it) }
        put("message", when {
            reason != null -> "This step does not match the action the user approved ($reason). That approval is void, and this step was not run. " +
                "If it still needs doing, call request_confirmation again describing this step truthfully, and do it right after the user approves."
            hit.action == IrrevAction.pay -> "This step is a payment, so it was not run. $PAYMENT_TAKEOVER"
            else -> "This step spends money (${hit.action.name}), so it was not run. First call request_confirmation saying where, what is bought and how much it costs, " +
                "and do it after the user approves. $ONE_YES"
        })
        put("recoverable", true)
        put(NO_MISTAKE, false)
    }

    private fun forScript(code: String, hit: Irreversible?, reason: String?): String = when (code) {
        GUARD -> "Ezer's operation guard stopped the task."
        REQUIRED -> "this step spends money (${hit?.matched})"
        MISMATCH -> "this payment step (${hit?.matched}) does not match what the user approved ($reason)"
        UNAVAILABLE -> "this step spends money (or cannot be done for a task started from here) and this run cannot get the user's approval; the action was not run"
        NAMELESS -> "that ref is not on the latest snapshot; call ezer.snapshot() again"
        OWN_APP -> Feedback["own_app"]
        else -> code
    }

    fun preview(): JsonObject = open(PREVIEW, Feedback["preview"])

    fun unavailable(): JsonObject = refusal(UNAVAILABLE, Feedback["approval.unavailable"]) { put("recoverable", false); put(NO_MISTAKE, false) }

    /** The owner wants to be asked first. A single step shows the card by itself, so the model only has to do it alone, or once more. */
    fun askFirst(code: String, hit: Irreversible): JsonObject =
        open(code, Feedback[if (code == MISMATCH) "ask_first.changed" else "ask_first.alone"]) { put(ASK_FIRST, true); tell(hit) }

    /** It is not certain that this is who the user means. */
    fun person(v: PersonVerdict): JsonObject = when (v) {
        is PersonVerdict.Elsewhere -> open(PERSON, Feedback.format("person.elsewhere", "said" to v.said, "meant" to (listOf(v.meant.name) + v.meant.numbers.take(1)).joinToString(", ")))
        is PersonVerdict.Unknown -> {
            val words = if (v.asksLater) "person.later" else if (v.answer != null) "person.answered" else "person.unclear"
            open(PERSON, Feedback.format(words, "said" to v.said)) {
                put("fits", JsonArray(v.people.map { JsonPrimitive(it.name) }))
                v.answer?.let { put("answer", it) }
            }
        }
        is PersonVerdict.Go -> error("nothing was refused")
    }

    /** It would go somewhere the user never named, and they did not say yes to it. */
    fun outside(o: Outside): JsonObject = open(OUTSIDE, Feedback[if (o.answered) "outside.declined" else "outside.not_asked"]) { put("to", o.to) }

    /** The user worked the screen by hand meanwhile. */
    fun byHand(e: ManualControl.Interrupted): JsonObject = refusal(ManualControl.CHANGED, e.message.orEmpty())

    fun lockedMeanwhile(): JsonObject = refusal("screen_changed_during_lock",
        "The phone locked and was unlocked while the task was running. This pending action was not executed. Read the current screen and verify whether the previous action already " +
            "completed before taking another action.")

    fun appNotBack(e: TargetAppRestoreFailed): JsonObject = open(TargetAppRestoreFailed.CODE, e.message.orEmpty()) { put("package", e.packageName) }

    /** Between two sends Ezer waits as a person would. What was going to be sent, or to whom, is not the same any more after that. */
    fun changedMeanwhile(): JsonObject = open("screen_changed_while_waiting",
        "The screen changed while this step waited for its turn, so it was not run. Read the screen and check where it would go now before doing it again.")

    fun blockedApp(e: AppAccessDenied, happened: Happened): JsonObject = buildJsonObject {
        put("ok", false)
        put("error", e.code)
        put("message", e.message)
        put("retryable", false)
        e.packageName?.let { put("package", it) }
        when (happened) {
            Happened.No -> Unit
            Happened.Yes -> put(EXECUTED, true)
            Happened.Maybe -> put(MAYBE, true)
        }
    }

    fun cancelled(): JsonObject = buildJsonObject { put("ok", false); put("error", "cancelled"); put(EXECUTED, false) }

    /** [counts]: it could have sent, bought or deleted something. */
    fun timedOut(limitMs: Long, counts: Boolean): JsonObject = buildJsonObject {
        put("ok", false)
        put("error", TIMEOUT)
        put("message", "the action did not finish within ${limitMs / 1000} s; read the screen before going on")
    }.let { if (counts) unclear(it) else it }

    /** Said about a step that counts and broke off in the middle. */
    fun unclear(content: JsonObject): JsonObject = JsonObject(content + mapOf(
        "message" to JsonPrimitive(listOfNotNull((content["message"] as? JsonPrimitive)?.contentOrNull?.trimEnd('.')?.plus("."), UNCLEAR).joinToString(" ")),
        MAYBE to JsonPrimitive(true),
    ))
}
