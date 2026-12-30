package com.shlok.ezer.core.engine.run

import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.run.InputReceipt
import com.shlok.ezer.core.run.RunInput
import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.tool.HandBack
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow

/** What the user says to a task while it runs. Messages it did not get to are handed to the next one. */
class RunInbox {
    data class UserSteer(val messageId: String, val text: String, val currentTaskOnly: Boolean = false)

    internal interface Handler {
        suspend fun answer(text: String, askId: String?): Boolean
        suspend fun confirm(choice: ConfirmChoice, askId: String?): Boolean
        suspend fun handBack(result: HandBack, askId: String?): Boolean
        fun cancel()
    }

    private val lock = Any()
    private val waiting = ArrayList<UserSteer>()
    private var leftOver = emptyList<UserSteer>()
    @Volatile private var handler: Handler? = null
    @Volatile private var closed = false
    @Volatile private var stopped = false

    private val written = MutableStateFlow(false)
    val signal = SteerSignal(written)

    /** Has something in it from the first unread message on, so that a model that is thinking can be interrupted. */
    internal val redirects = Channel<Unit>(Channel.CONFLATED)
    val wasCancelled: Boolean get() = stopped

    /** A stop may come before the task is ready to hear it. */
    internal fun bind(to: Handler) {
        handler = to
        if (stopped) to.cancel()
    }

    fun cancel(): InputReceipt {
        val target = synchronized(lock) {
            if (closed) return InputReceipt.Closed
            stopped = true
            handler
        }
        target?.cancel()
        return InputReceipt.Accepted
    }

    suspend fun send(input: RunInput): InputReceipt = when (input) {
        is RunInput.Steer -> steer(input.messageId, input.text)
        is RunInput.Redirect -> steer(input.messageId, input.text)
        is RunInput.Answer -> toQuestion { answer(PageValues.plain(input.text), input.askId) }
        is RunInput.Confirm -> toQuestion { confirm(input.choice, input.askId) }
        is RunInput.HandBack -> toQuestion { handBack(input.result, input.askId) }
        RunInput.Cancel -> cancel()
    }

    private inline fun toQuestion(give: Handler.() -> Boolean): InputReceipt = when {
        closed -> InputReceipt.Closed
        handler?.give() == true -> InputReceipt.Accepted
        else -> InputReceipt.NoPendingInteraction
    }

    fun steer(id: String, text: String): InputReceipt = synchronized(lock) {
        if (closed) InputReceipt.NextTask else add(UserSteer(id, text))
    }

    /** Makes sense for this task only, so it is never handed to the next one's owner as a message of its own. */
    fun steerCurrent(messageId: String, text: String): InputReceipt = synchronized(lock) {
        if (closed || stopped) InputReceipt.Closed else add(UserSteer(messageId, text, currentTaskOnly = true))
    }

    private fun add(message: UserSteer): InputReceipt {
        waiting.add(message)
        written.value = true
        redirects.trySend(Unit)
        return InputReceipt.Accepted
    }

    /** True when the message was still unread and is gone now. */
    fun withdrawSteer(id: String): Boolean = synchronized(lock) {
        val message = waiting.firstOrNull { it.messageId == id }
        if (closed || message == null || message.currentTaskOnly) return false
        waiting.remove(message)
        if (waiting.isEmpty()) calm()
        true
    }

    fun hasSteers(): Boolean = synchronized(lock) { waiting.isNotEmpty() }

    internal fun takeSteers(): List<UserSteer> = synchronized(lock) { takeAll().also { calm() } }

    private fun takeAll() = waiting.toList().also { waiting.clear() }

    private fun calm() {
        written.value = false
        while (redirects.tryReceive().isSuccess) Unit
    }

    internal fun close(): List<UserSteer> = synchronized(lock) {
        if (!closed) {
            closed = true
            handler = null
            redirects.close()
            written.value = false
            leftOver = takeAll()
        }
        leftOver
    }

    /** Ends the task only when nothing new came in at the last moment. */
    internal fun closeUnlessSteered(): Boolean = synchronized(lock) { waiting.isEmpty().also { if (it) close() } }

    fun nextTaskMessages(): List<UserSteer> = synchronized(lock) { leftOver }

    /** The same, but given out only once. */
    fun handoffUnconsumed(): List<UserSteer> = synchronized(lock) { close().also { leftOver = emptyList() } }
}
