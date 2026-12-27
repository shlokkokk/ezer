package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.engine.run.Delivery
import com.shlok.ezer.core.engine.run.Interaction
import com.shlok.ezer.core.engine.run.RunProvenance
import com.shlok.ezer.core.engine.run.record.RunEvent
import com.shlok.ezer.core.engine.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.tool.HandBack
import com.shlok.ezer.core.tool.HandBackOutcome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Manages asynchronous user interactions (input, confirmation, takeover)
 * backed by [CompletableDeferred].
 */
class UserExchange(
    private val setState: (TaskState) -> Unit,
    private val emit: (RunEvent) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val inputTimeoutMs: Long = DEFAULT_INPUT_TIMEOUT_MS,
    private val confirmTimeoutMs: Long? = null,
) {
    @Volatile
    var activeAsk: Delivery.Ask? = null
        private set

    private var threadId: String = ""
    private var provenance: RunProvenance = RunProvenance()
    private var interaction: Interaction? = null

    @Volatile
    private var pendingInput: CompletableDeferred<String?>? = null
    @Volatile
    private var pendingConfirm: CompletableDeferred<ConfirmChoice>? = null
    @Volatile
    private var pendingTakeover: CompletableDeferred<HandBack>? = null

    fun begin(threadId: String, provenance: RunProvenance, interaction: Interaction?) {
        this.threadId = threadId
        this.provenance = provenance
        this.interaction = interaction
    }

    fun clear() {
        activeAsk = null
        pendingInput?.cancel()
        pendingInput = null
        pendingConfirm?.cancel()
        pendingConfirm = null
        pendingTakeover?.cancel()
        pendingTakeover = null
    }

    suspend fun ask(prompt: String, options: List<String>? = null): String? {
        val askId = newAskId("input")
        val deferred = CompletableDeferred<String?>()
        pendingInput = deferred
        val ask = Delivery.Ask(
            id = askId,
            threadId = threadId,
            askId = askId,
            kind = Delivery.Ask.Kind.Input,
            text = if (options.isNullOrEmpty()) prompt else "$prompt\nOptions: ${options.joinToString(", ")}",
        )
        activeAsk = ask
        setState(TaskState.WaitingInput(prompt, options))
        interaction?.publish(ask)
        return try {
            withTimeoutOrNull(inputTimeoutMs) { deferred.await() }
        } finally {
            if (pendingInput === deferred) {
                pendingInput = null
                activeAsk = null
            }
        }
    }

    suspend fun confirm(
        request: ConfirmationRequest,
        allowTask: Boolean = false,
        choices: List<ConfirmChoice> = if (allowTask) {
            listOf(ConfirmChoice.Once, ConfirmChoice.Task, ConfirmChoice.Deny)
        } else {
            listOf(ConfirmChoice.Once, ConfirmChoice.Deny)
        },
    ): ConfirmChoice {
        val askId = newAskId("confirm")
        val deferred = CompletableDeferred<ConfirmChoice>()
        pendingConfirm = deferred
        val summary = buildString {
            append(request.action.name)
            if (request.target.isNotBlank()) append(": ").append(request.target)
            if (request.content.isNotBlank()) append(" (").append(request.content).append(')')
        }
        val ask = Delivery.Ask(
            id = askId,
            threadId = threadId,
            askId = askId,
            kind = Delivery.Ask.Kind.Confirm,
            text = summary,
        )
        activeAsk = ask
        emit(
            RunEvent.Confirmation(
                atMs = clock(),
                action = request.action.name,
                target = request.target.ifEmpty { null },
                content = request.content.ifEmpty { null },
                amount = request.amount,
                decision = null,
            ),
        )
        setState(TaskState.WaitingConfirmation(request, allowTask, choices))
        interaction?.publish(ask)

        val timeout = confirmTimeoutMs ?: DEFAULT_INPUT_TIMEOUT_MS
        return try {
            withTimeoutOrNull(timeout) { deferred.await() } ?: ConfirmChoice.Deny
        } finally {
            if (pendingConfirm === deferred) {
                pendingConfirm = null
                activeAsk = null
            }
        }
    }

    suspend fun takeover(
        reason: String,
        message: String,
        item: String? = null,
        amount: String? = null,
        address: String? = null,
    ): HandBack {
        val askId = newAskId("takeover")
        val deferred = CompletableDeferred<HandBack>()
        pendingTakeover = deferred
        val ask = Delivery.Ask(
            id = askId,
            threadId = threadId,
            askId = askId,
            kind = Delivery.Ask.Kind.Takeover,
            text = message,
        )
        activeAsk = ask
        emit(RunEvent.Takeover(clock(), reason, outcome = null, durationMs = null, inputCount = null))
        setState(TaskState.WaitingTakeover(reason, message, item, amount, address))
        interaction?.publish(ask)
        val started = clock()
        return try {
            val result = deferred.await()
            val duration = result.durationMs ?: (clock() - started).coerceAtLeast(0L)
            emit(RunEvent.Takeover(clock(), reason, result.outcome.name, duration, result.inputCount))
            result
        } finally {
            if (pendingTakeover === deferred) {
                pendingTakeover = null
                activeAsk = null
            }
        }
    }

    fun answerInput(text: String, askId: String? = null): Boolean {
        val current = activeAsk ?: return false
        if (askId != null && current.askId != askId) return false
        val deferred = pendingInput ?: return false
        return deferred.complete(text)
    }

    fun cancelInput(askId: String): Boolean {
        val current = activeAsk ?: return false
        if (current.askId != askId) return false
        val deferred = pendingInput ?: return false
        return deferred.complete(null)
    }

    fun answerConfirmation(approved: Boolean): Boolean =
        answerConfirmation(if (approved) ConfirmChoice.Once else ConfirmChoice.Deny)

    fun answerConfirmation(choice: ConfirmChoice, askId: String? = null): Boolean {
        val current = activeAsk ?: return false
        if (askId != null && current.askId != askId) return false
        val deferred = pendingConfirm ?: return false
        return deferred.complete(choice)
    }

    fun resumeAfterTakeover(note: String): Boolean =
        resumeAfterTakeover(HandBack(HandBackOutcome.complete, note = note))

    fun resumeAfterTakeover(result: HandBack, askId: String? = null): Boolean {
        val current = activeAsk ?: return false
        if (askId != null && current.askId != askId) return false
        val deferred = pendingTakeover ?: return false
        return deferred.complete(result)
    }

    private fun newAskId(prefix: String): String =
        "$prefix-${UUID.randomUUID().toString().take(8)}"

    companion object {
        const val DEFAULT_INPUT_TIMEOUT_MS = 15 * 60_000L
        const val HANDBACK_NOTE =
            "Getting the phone back only means control was returned; it does not mean the step succeeded. Read the current screen first to check the result, then continue or report."
        const val USER_FINISHED_NOTE = "The user says they finished it themselves."
    }
}
