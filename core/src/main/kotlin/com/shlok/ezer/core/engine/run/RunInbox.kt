package com.shlok.ezer.core.engine.run

import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.tool.HandBack
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow

class RunInbox {
    interface Handler {
        suspend fun answer(text: String, askId: String?): Boolean
        suspend fun confirm(choice: ConfirmChoice, askId: String?): Boolean
        suspend fun handBack(result: HandBack, askId: String?): Boolean
        fun cancel()
    }

    data class UserSteer(
        val messageId: String,
        val text: String,
        val currentTaskOnly: Boolean = false,
    )

    private val lock = Any()
    private val steers = ArrayDeque<UserSteer>()
    private val remaining = ArrayList<UserSteer>()
    private val pending = MutableStateFlow(false)
    private var closed = false
    @Volatile private var stopRequested = false
    @Volatile private var handler: Handler? = null

    internal val redirects: Channel<Unit> = Channel(Channel.CONFLATED)
    val signal: SteerSignal = SteerSignal(pending)

    val wasCancelled: Boolean
        get() = stopRequested

    internal fun bind(to: Handler) {
        val cancelNow = synchronized(lock) {
            handler = to
            stopRequested
        }
        if (cancelNow) {
            to.cancel()
        }
    }

    fun cancel(): InputReceipt {
        val toCancel = synchronized(lock) {
            if (closed) return InputReceipt.Closed
            stopRequested = true
            handler
        }
        toCancel?.cancel()
        return InputReceipt.Accepted
    }

    fun steerCurrent(messageId: String, text: String): InputReceipt {
        synchronized(lock) {
            if (closed) return InputReceipt.Closed
            steers.addLast(UserSteer(messageId, text, currentTaskOnly = true))
            pending.value = true
            redirects.trySend(Unit)
            return InputReceipt.Accepted
        }
    }

    fun steer(messageId: String, text: String): InputReceipt {
        synchronized(lock) {
            if (closed) return InputReceipt.NextTask
            steers.addLast(UserSteer(messageId, text, currentTaskOnly = false))
            pending.value = true
            redirects.trySend(Unit)
            return InputReceipt.Accepted
        }
    }

    suspend fun send(input: RunInput): InputReceipt = when (input) {
        is RunInput.Steer -> steer(input.messageId, input.text)
        is RunInput.Redirect -> steer(input.messageId, input.text)
        is RunInput.Cancel -> cancel()
        is RunInput.Answer -> {
            val h = synchronized(lock) {
                if (closed) return InputReceipt.Closed
                handler
            } ?: return InputReceipt.NoPendingInteraction
            if (h.answer(input.text, input.askId)) InputReceipt.Accepted else InputReceipt.NoPendingInteraction
        }
        is RunInput.Confirm -> {
            val h = synchronized(lock) {
                if (closed) return InputReceipt.Closed
                handler
            } ?: return InputReceipt.NoPendingInteraction
            if (h.confirm(input.choice, input.askId)) InputReceipt.Accepted else InputReceipt.NoPendingInteraction
        }
        is RunInput.HandBack -> {
            val h = synchronized(lock) {
                if (closed) return InputReceipt.Closed
                handler
            } ?: return InputReceipt.NoPendingInteraction
            if (h.handBack(input.result, input.askId)) InputReceipt.Accepted else InputReceipt.NoPendingInteraction
        }
    }

    fun withdrawSteer(id: String): Boolean {
        synchronized(lock) {
            if (closed) return false
            val iter = steers.iterator()
            while (iter.hasNext()) {
                val item = iter.next()
                if (item.messageId == id) {
                    if (item.currentTaskOnly) return false
                    iter.remove()
                    pending.value = steers.isNotEmpty()
                    if (steers.isEmpty()) {
                        while (redirects.tryReceive().isSuccess) {
                            // drain conflated redirect signal
                        }
                    }
                    return true
                }
            }
            return false
        }
    }

    fun hasSteers(): Boolean = synchronized(lock) { steers.isNotEmpty() }

    internal fun takeSteers(): List<UserSteer> = synchronized(lock) {
        if (steers.isEmpty()) return emptyList()
        val out = steers.toList()
        steers.clear()
        pending.value = false
        while (redirects.tryReceive().isSuccess) {
            // drain conflated redirect signal
        }
        out
    }

    internal fun close(): List<UserSteer> = synchronized(lock) {
        if (!closed) {
            closed = true
            remaining.addAll(steers)
            steers.clear()
            pending.value = false
            while (redirects.tryReceive().isSuccess) {
                // drain conflated redirect signal
            }
        }
        remaining.toList()
    }

    internal fun closeUnlessSteered(): Boolean = synchronized(lock) {
        if (steers.isNotEmpty()) return false
        closed = true
        pending.value = false
        true
    }

    fun nextTaskMessages(): List<UserSteer> = synchronized(lock) { remaining.toList() }

    fun handoffUnconsumed(): List<UserSteer> = synchronized(lock) {
        close()
        val out = remaining.toList()
        remaining.clear()
        out
    }
}
