package com.shlok.ezer.core.run

import com.shlok.ezer.core.action.ConfirmChoice

class ChannelGateway(
    private val owners: OwnerIdentity,
    private val activeAsk: (String) -> Delivery.Ask?,
    private val route: Route,
) {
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

    fun start(channel: Channel): AutoCloseable = channel.start(ChannelInputSink { input ->
        if (input.peer.channelId != channel.id || !owners.isOwner(input.peer)) return@ChannelInputSink
        when (input) {
            is ChannelInput.Stop -> route.stop(input.runId)
            is ChannelInput.Text -> {
                if (input.replyToAskId == null && ChannelCommands.isStop(input.text)) {
                    route.stopThread(input.peer, input.messageId, input.text)
                    channel.acknowledge(input.messageId)
                    return@ChannelInputSink
                }
                val ask = activeAsk(input.peer.threadId)
                if (ask?.kind == Delivery.Ask.Kind.Confirm && (input.replyToAskId == null || input.replyToAskId == ask.askId)) {
                    val approve = ChannelCommands.isApproval(input.text)
                    if (route.confirm(input.peer.threadId, ask.askId, if (approve) ConfirmChoice.Once else ConfirmChoice.Deny) || approve) {
                        channel.acknowledge(input.messageId)
                    } else route.newTask(input.peer, input.messageId, input.text)
                    return@ChannelInputSink
                }
                if (input.replyToAskId != null && ask?.askId == input.replyToAskId && ask.kind == Delivery.Ask.Kind.Input) {
                    if (route.answer(input.peer.threadId, ask.askId, input.text)) channel.acknowledge(input.messageId)
                } else if (input.replyToAskId != null && input.requireMatchingAsk) {
                    route.askClosed(input.peer, input.messageId)
                    channel.acknowledge(input.messageId)
                } else if (ask == null && route.answersLate(input.peer, input.messageId, input.text)) {
                    channel.acknowledge(input.messageId)
                } else {
                    if (ask != null) route.cancelAsk(input.peer.threadId)
                    route.newTask(input.peer, input.messageId, input.text)
                }
            }
            is ChannelInput.Confirm -> {
                val ask = activeAsk(input.peer.threadId)
                if (ask?.askId == input.askId && ask.kind == Delivery.Ask.Kind.Confirm && channel.confirms) {
                    route.confirm(input.peer.threadId, ask.askId, input.choice)
                }
            }
        }
    })
}
