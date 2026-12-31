package com.shlok.ezer.core.engine.agent.loop

import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.action.Refusals
import com.shlok.ezer.core.engine.agent.talk.UserWords
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.engine.screen.user.UserScreenMessage
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.general.RequestConfirmation
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.run.DeliveryState
import com.shlok.ezer.core.run.Interaction
import com.shlok.ezer.core.run.LocalInteraction
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.DeclareResult
import com.shlok.ezer.core.safety.gate.TargetAppRestoreFailed
import com.shlok.ezer.core.tool.HandBack
import com.shlok.ezer.core.tool.HandBackOutcome
import com.shlok.ezer.core.tool.Outcome
import com.shlok.ezer.core.tool.ToolExecution
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Everything a task needs a person for: an answer, a yes or no, or their own hands. One at a time, on the phone or in the chat the task came from. */
internal class UserExchange(
    private val tools: ToolDispatcher,
    private val confirmations: ConfirmationGate?,
    /** Null: a card on the phone waits as long as it takes. */
    private val confirmTimeoutMs: Long?,
    private val inputTimeoutMs: Long,
    private val utterances: () -> UserUtterances?,
    private val setState: (TaskState) -> Unit,
    private val emit: (RunEvent) -> Unit,
    private val now: () -> Long,
    /** Which of two copies of an app is meant. */
    private val copyName: (String) -> String? = { null },
) {
    /** One question that is open. [kind] says which kind of answer it takes. */
    private class Open<T : Any>(val ask: Delivery.Ask, val reply: CompletableDeferred<T> = CompletableDeferred())

    private var threadId = "local"
    private var run = RunProvenance()
    private var channel: Interaction = LocalInteraction
    @Volatile private var question: Open<String>? = null
    @Volatile private var card: Open<ConfirmChoice>? = null
    @Volatile private var handover: Open<HandBack>? = null

    @Volatile var activeAsk: Delivery.Ask? = null
        private set

    /** Turns an answer into what the model reads, such as a screen that came with it. */
    var answerText: suspend (String) -> String = { it }

    fun begin(thread: String, run: RunProvenance, channel: Interaction = LocalInteraction) {
        this.threadId = thread
        this.run = run
        this.channel = channel
        activeAsk = null
    }

    fun clear() {
        question = null
        card = null
        handover = null
        activeAsk = null
    }

    /** An answer names the question it belongs to. Without a name it is for whatever is open. False when nobody waits for it any more. */
    private fun <T : Any> Open<T>?.answer(value: T, askId: String?): Boolean = this != null && (askId == null || askId == ask.askId) && reply.complete(value)

    fun answerInput(text: String, askId: String? = null): Boolean = question.answer(text, askId)
    fun answerConfirmation(choice: ConfirmChoice, askId: String? = null): Boolean = card.answer(choice, askId)
    fun resumeAfterTakeover(result: HandBack, askId: String? = null): Boolean = handover.answer(result, askId)

    fun cancelInput(askId: String): Boolean = question?.takeIf { it.ask.askId == askId }?.let { it.reply.cancel(); true } ?: false

    /** Shows a question and waits. Null when nobody could be reached or nobody answered in time. */
    private suspend fun <T : Any> wait(
        kind: Delivery.Ask.Kind, text: String, timeoutMs: Long?, keep: (Open<T>?) -> Unit, state: TaskState, event: RunEvent,
    ): T? {
        val open = Open<T>(Delivery.Ask(UUID.randomUUID().toString(), threadId, UUID.randomUUID().toString(), kind, text))
        // Everything is in place before anyone can see it: an answer may come at once.
        keep(open)
        activeAsk = open.ask
        try {
            setState(state)
            emit(event)
            return when {
                channel.publish(open.ask) == DeliveryState.Failed -> null
                timeoutMs == null -> open.reply.await()
                else -> withTimeoutOrNull(timeoutMs) { open.reply.await() }
            }
        } finally {
            keep(null)
            if (activeAsk?.askId == open.ask.askId) activeAsk = null
            channel.resolved(open.ask.askId)
        }
    }

    /** Null without an answer. Nobody is there to answer a task that runs by itself. */
    suspend fun awaitAnswer(asked: String, options: List<String>?): String? {
        if (run.attendance == Attendance.Unattended) return null
        val prompt = tools.secrets.fill(asked)
        val answer = wait(
            Delivery.Ask.Kind.Input, prompt, inputTimeoutMs, { question = it }, TaskState.WaitingInput(prompt, options), RunEvent.State(now(), "waiting_input", detail(prompt)),
        )
        if (answer == null) { emit(RunEvent.State(now(), "no_answer", detail(prompt))); return null }
        utterances()?.add(UserWords.said(UserScreenMessage.parse(answer).words, tools))
        return answerText(answer)
    }

    suspend fun input(o: Outcome.Input, running: TaskState): ToolExecution {
        val answer = awaitAnswer(o.prompt, o.options)
        if (answer != null) tools.noteUserAnswer(o.prompt, answer)
        setState(running)
        return if (answer == null) refused("no_answer", INPUT_TIMEOUT_MESSAGE, recoverable = true) else result { put("ok", true); put("answer", answer) }
    }

    /** The user does a step themselves. Null when the task ends with it: they stopped it, or nobody is there. */
    suspend fun takeover(o: Outcome.Takeover, running: TaskState): ToolExecution? {
        if (run.attendance == Attendance.Unattended || run.origin == RunOrigin.Child) return null
        val since = now()
        val back = wait<HandBack>(
            Delivery.Ask.Kind.Takeover, o.message, null, { handover = it },
            TaskState.WaitingTakeover(o.reason, o.message, o.item, o.amount, o.address), RunEvent.State(now(), "waiting_takeover", detail(o.message)),
        ) ?: return null
        val tookMs = back.durationMs ?: (now() - since)
        back.note?.let { utterances()?.add(it) }
        tools.noteTakeover(o.reason, back)
        val done = back.outcome == HandBackOutcome.complete
        emit(RunEvent.Takeover(now(), o.reason, if (done && back.userFinished) "user_finished" else back.outcome.name, tookMs, back.inputCount))
        if (back.outcome == HandBackOutcome.aborted) return null
        setState(running)
        return result {
            put("outcome", back.outcome.name)
            if (done) tellHandBack(back, tookMs) else {
                put("ok", false)
                put("reason", if (back.outcome == HandBackOutcome.skipped) "takeover_skipped" else "takeover_timeout")
                put("counts_as_failure", false)
                put("note", NO_HANDBACK_NOTE)
            }
            // The app that was open before did not come back to the front.
            back.appReturnFailure?.let { refusal(TargetAppRestoreFailed.CODE, it, recoverable = true) }
        }
    }

    private fun JsonObjectBuilder.tellHandBack(back: HandBack, tookMs: Long) {
        put("ok", back.appReturnFailure == null)
        put("durationMs", tookMs)
        back.inputCount?.let { put("inputCount", it) }
        back.stoppedAt?.let { put("stoppedAt", it) }
        back.url?.let { put("url", it) }
        put("note", HANDBACK_NOTE)
        if (back.userFinished) { put("userFinished", true); put("instruction", USER_FINISHED_PROMPT) }
        back.note?.takeIf(String::isNotBlank)?.let { put("userNote", it) }
    }

    /** Asks before something that cannot be taken back. */
    suspend fun confirm(o: Outcome.Confirm, step: Int, running: TaskState): ToolExecution {
        val r = o.request
        val gate = confirmations ?: return result {
            put("ok", false); put("error", "unknown_tool"); put("tool", RequestConfirmation.name)
            put("message", Feedback["confirmation_unavailable"]); put("recoverable", true)
        }
        fun tell(decision: String?) = emit(event(r, decision))
        fun declined() = refused("confirmation_declined", CONFIRMATION_DECLINED, recoverable = false)

        when (gate.declare(r, o.foregroundApp, o.taskWide, o.byMode)) {
            DeclareResult.Pending -> Unit
            DeclareResult.Declined -> { tell("declined_before"); return declined() }
            DeclareResult.Unsupported -> return refused("payment_requires_takeover", Refusals.PAYMENT_TAKEOVER, recoverable = true)
            DeclareResult.Mismatch -> {
                tell("mismatch")
                return result {
                    put("ok", false); put("error", "confirmation_mismatch")
                    put("message", Feedback.format("confirm_app_mismatch", "app" to r.app, "foreground" to (o.foregroundApp ?: "unknown")))
                    put("recoverable", true)
                }
            }
        }
        val onPhone = run.origin == RunOrigin.Ui
        val someoneThere = run.attendance != Attendance.Unattended
        fun undecided() = gate.decide(ConfirmChoice.Deny, step, answered = false)
        // Money is only spent by someone who holds the phone.
        if (o.payment && !(onPhone && someoneThere)) { undecided(); tell("declined_remote"); return declined() }
        if (!run.ownerTask || !(if (onPhone) someoneThere else channel.remote)) { undecided(); tell("unreachable"); return ToolExecution(Refusals.unavailable()) }

        val far = run.attendance == Attendance.Reachable || channel.remote
        val answer = wait(
            Delivery.Ask.Kind.Confirm, listOfNotNull(r.target.takeIf { it.isNotBlank() && it !in r.content }, r.content, r.amount).joinToString(" "),
            confirmTimeoutMs ?: FAR_TIMEOUT_MS.takeIf { far }, { card = it }, TaskState.WaitingConfirmation(r, o.taskWide, copyName(r.app)), event(r, null),
        )
        gate.decide(answer ?: ConfirmChoice.Deny, step, answered = answer != null)
        setState(running)
        tell(when {
            answer == null -> "timed_out"
            !answer.approved -> "declined"
            answer == ConfirmChoice.Task && o.taskWide -> "approved_for_task"
            else -> "approved"
        })
        if (answer?.approved != true) return declined()
        return result { put("ok", true); put("approved", true); put("message", if (r.people.isEmpty()) CONFIRMATION_APPROVED else Feedback["list_approved"]) }
    }

    private fun event(r: ConfirmationRequest, decision: String?) =
        RunEvent.Confirmation(now(), r.action.name, detail(r.target), detail(r.content), r.amount?.let(::detail), decision)

    private fun result(fields: JsonObjectBuilder.() -> Unit) = ToolExecution(buildJsonObject(fields))
    private fun refused(error: String, message: String, recoverable: Boolean) = result { put("ok", false); refusal(error, message, recoverable) }

    /** Not the model's fault, so it is not counted against it. */
    private fun JsonObjectBuilder.refusal(error: String, message: String, recoverable: Boolean) {
        put("error", error); put("message", message); put("recoverable", recoverable); put("counts_as_failure", false)
    }

    private fun detail(s: String) = RunEvent.clip(Redactor.text(tools.secrets.hide(s)))

    companion object {
        private const val FAR_TIMEOUT_MS = 15 * 60_000L
        val INPUT_TIMEOUT_MESSAGE: String get() = Feedback["no_answer_message"]
        val HANDBACK_NOTE: String get() = Feedback["handback_note"]
        val NO_HANDBACK_NOTE: String get() = Feedback["no_handback_note"]
        val USER_FINISHED_PROMPT: String get() = Feedback["user_finished_prompt"]
        val CONFIRMATION_DECLINED: String get() = Feedback["confirmation_declined"]
        val CONFIRMATION_APPROVED: String get() = Feedback["confirmation_approved"]
    }
}
