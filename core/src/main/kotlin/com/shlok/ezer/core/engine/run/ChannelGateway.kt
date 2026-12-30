package com.shlok.ezer.core.engine.run

import com.shlok.ezer.core.run.Channel
import com.shlok.ezer.core.run.ChannelInput
import com.shlok.ezer.core.run.ChannelInputSink
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.run.OwnerIdentity
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.action.ConfirmChoice

/** Decides what a message from a chat account is: a stop, an answer to the open question, or a new task. Only the owner is listened to. */
class ChannelGateway(private val owners: OwnerIdentity, private val activeAsk: (threadId: String) -> Delivery.Ask?, private val route: Route) {
    interface Route {
        suspend fun newTask(peer: ChannelPeer, messageId: String, text: String)
        suspend fun answer(threadId: String, askId: String, text: String): Boolean
        suspend fun confirm(threadId: String, askId: String, choice: ConfirmChoice): Boolean
        suspend fun stop(runId: RunId)
        suspend fun cancelAsk(threadId: String)

        /** The owner may be answering what an earlier task left open. True when that was it, then no task starts. */
        suspend fun answersLate(peer: ChannelPeer, messageId: String, text: String): Boolean = false

        /** The owner answered a question that is no longer open. */
        suspend fun askClosed(peer: ChannelPeer, messageId: String) = Unit
        suspend fun stopThread(peer: ChannelPeer, messageId: String, text: String) = newTask(peer, messageId, text)
    }

    fun start(channel: Channel): AutoCloseable = channel.start(ChannelInputSink { said ->
        if (said.peer.channelId != channel.id || !owners.isOwner(said.peer)) return@ChannelInputSink
        when (said) {
            is ChannelInput.Stop -> route.stop(said.runId)
            is ChannelInput.Confirm -> pressed(channel, said)
            // Taken as the start of a task, the message is marked as seen by the task itself.
            is ChannelInput.Text -> if (settled(said)) channel.acknowledge(said.messageId)
        }
    })

    private suspend fun pressed(channel: Channel, said: ChannelInput.Confirm) {
        val open = activeAsk(said.peer.threadId)?.takeIf { it.kind == Delivery.Ask.Kind.Confirm && it.askId == said.askId } ?: return
        if (channel.confirms) route.confirm(said.peer.threadId, open.askId, said.choice)
    }

    /** False when it became a task, or when nobody took the answer. */
    private suspend fun settled(said: ChannelInput.Text): Boolean {
        val thread = said.peer.threadId
        val aimedAt = said.replyToAskId
        if (aimedAt == null && ChannelCommands.isStop(said.text)) {
            route.stopThread(said.peer, said.messageId, said.text)
            return true
        }
        val open = activeAsk(thread)
        val meant = open != null && aimedAt == open.askId
        return when {
            // Whatever is not a yes is a no. A yes is never taken for a task, even when it comes too late.
            open?.kind == Delivery.Ask.Kind.Confirm && (meant || aimedAt == null) -> {
                val yes = ChannelCommands.isApproval(said.text)
                (route.confirm(thread, open.askId, if (yes) ConfirmChoice.Once else ConfirmChoice.Deny) || yes) || said.becomesTask()
            }
            meant && open?.kind == Delivery.Ask.Kind.Input -> route.answer(thread, open.askId, said.text)
            aimedAt != null && said.requireMatchingAsk -> true.also { route.askClosed(said.peer, said.messageId) }
            open == null -> route.answersLate(said.peer, said.messageId, said.text) || said.becomesTask()
            else -> { route.cancelAsk(thread); said.becomesTask() }
        }
    }

    private suspend fun ChannelInput.Text.becomesTask(): Boolean { route.newTask(peer, messageId, text); return false }
}
