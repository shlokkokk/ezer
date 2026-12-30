package com.shlok.ezer.core.run

import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.tool.HandBack
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow

class RunInbox {
    data class UserSteer(val messageId: String, val text: String, val currentTaskOnly: Boolean = false)

    internal interface Handler {
        suspend fun answer(text: String, askId: String?): Boolean
        suspend fun confirm(choice: ConfirmChoice, askId: String?): Boolean
        suspend fun handBack(result: HandBack, askId: String?): Boolean
        fun cancel()
    }

    private val lock = Any()
    private val steers = ArrayDeque<UserSteer>()
    @Volatile private var handler: Handler? = null
    @Volatile private var closed = false
    @Volatile private var stopRequested = false
    private var remaining: List<UserSteer> = emptyList()
    
    internal val redirects = Channel<Unit>(Channel.CONFLATED)
    private val pending = MutableStateFlow(false)
    
    val signal = SteerSignal(pending)

    internal fun bind(to: Handler) {
        handler = to
        if (stopRequested) to.cancel()
    }

    val wasCancelled: Boolean get() = stopRequested

    fun cancel(): InputReceipt {
        val to = synchronized(lock) {
            if (closed) return InputReceipt.Closed
            stopRequested = true
            handler
        }
        to?.cancel()
        return InputReceipt.Accepted
    }

    
    fun steerCurrent(messageId: String, text: String): InputReceipt = synchronized(lock) {
        if (closed || stopRequested) InputReceipt.Closed
        else enqueue(UserSteer(messageId, text, currentTaskOnly = true))
    }

    suspend fun send(input: RunInput): InputReceipt = when (input) {
        is RunInput.Steer -> steer(input.messageId, input.text)
        is RunInput.Redirect -> steer(input.messageId, input.text)
        RunInput.Cancel -> cancel()
        is RunInput.Answer -> if (closed) InputReceipt.Closed else
            if (handler?.answer(PageValues.plain(input.text), input.askId) == true) InputReceipt.Accepted else InputReceipt.NoPendingInteraction
        is RunInput.Confirm -> if (closed) InputReceipt.Closed else
            if (handler?.confirm(input.choice, input.askId) == true) InputReceipt.Accepted else InputReceipt.NoPendingInteraction
        is RunInput.HandBack -> if (closed) InputReceipt.Closed else
            if (handler?.handBack(input.result, input.askId) == true) InputReceipt.Accepted else InputReceipt.NoPendingInteraction
    }

    fun steer(id: String, text: String): InputReceipt = synchronized(lock) {
        if (closed) InputReceipt.NextTask else enqueue(UserSteer(id, text))
    }

    private fun enqueue(steer: UserSteer): InputReceipt {
        steers += steer
        pending.value = true
        redirects.trySend(Unit)
        return InputReceipt.Accepted
    }

    
    fun withdrawSteer(id: String): Boolean = synchronized(lock) {
        val i = steers.indexOfFirst { it.messageId == id }
        if (closed || i < 0 || steers[i].currentTaskOnly) return@synchronized false
        steers.removeAt(i)
        pending.value = steers.isNotEmpty()
        if (steers.isEmpty()) while (redirects.tryReceive().isSuccess) Unit
        true
    }

    
    fun hasSteers(): Boolean = synchronized(lock) { steers.isNotEmpty() }

    
    internal fun takeSteers(): List<UserSteer> = synchronized(lock) {
        val out = steers.toList()
        steers.clear()
        pending.value = false
        while (redirects.tryReceive().isSuccess) Unit
        out
    }

    
    internal fun close(): List<UserSteer> = synchronized(lock) {
        if (closed) return@synchronized remaining
        closed = true
        handler = null
        redirects.close()
        pending.value = false
        remaining = steers.toList().also { steers.clear() }
        remaining
    }

    
    internal fun closeUnlessSteered(): Boolean = synchronized(lock) {
        if (steers.isNotEmpty()) return@synchronized false
        close()
        true
    }

    fun nextTaskMessages(): List<UserSteer> = synchronized(lock) { remaining.toList() }

    
    fun handoffUnconsumed(): List<UserSteer> = synchronized(lock) {
        close()
        remaining.also { remaining = emptyList() }
    }
}
