package com.shlok.ezer.core.engine.run

import com.shlok.ezer.core.action.ConfirmChoice

class ChannelGateway(
    private val owners: OwnerIdentity,
    private val activeAsk: (String) -> Delivery.Ask?,
    private val route: Route,
) {
    interface Route {
        suspend fun newTask(peer: ChannelPeer, messageId: String, text: String)
        suspend fun answer(askId: String, messageId: String, text: String): Boolean
        suspend fun confirm(askId: String, messageId: String, choice: ConfirmChoice): Boolean
        suspend fun stop(runId: RunId)
        suspend fun cancelAsk(askId: String)
        suspend fun answersLate(peer: ChannelPeer, askId: String, text: String): Boolean = false
        suspend fun askClosed(peer: ChannelPeer, askId: String) {}
        suspend fun stopThread(peer: ChannelPeer, messageId: String, text: String) {}
    }

    fun start(channel: Channel): AutoCloseable = channel.start(ChannelInputSink { input ->
        if (!owners.isOwner(input.peer)) return@ChannelInputSink
        when (input) {
            is ChannelInput.Stop -> {
                route.stop(input.runId)
            }
            is ChannelInput.Confirm -> {
                val ask = activeAsk(input.askId)
                if (ask != null) {
                    route.confirm(input.askId, input.askId, input.choice)
                } else {
                    route.askClosed(input.peer, input.askId)
                }
            }
            is ChannelInput.Text -> {
                val askId = input.replyToAskId
                if (ChannelCommands.isStop(input.text)) {
                    if (askId != null) {
                        route.cancelAsk(askId)
                    } else {
                        route.stopThread(input.peer, input.messageId, input.text)
                    }
                    return@ChannelInputSink
                }

                if (askId != null) {
                    val ask = activeAsk(askId)
                    if (ask != null) {
                        val handled = when (ask.kind) {
                            Delivery.Ask.Kind.Confirm -> if (ChannelCommands.isApproval(input.text)) {
                                route.confirm(askId, input.messageId, ConfirmChoice.Once)
                            } else {
                                route.answer(askId, input.messageId, input.text)
                            }
                            Delivery.Ask.Kind.Input, Delivery.Ask.Kind.Takeover ->
                                route.answer(askId, input.messageId, input.text)
                        }
                        if (handled) return@ChannelInputSink
                    } else if (route.answersLate(input.peer, askId, input.text)) {
                        return@ChannelInputSink
                    } else if (input.requireMatchingAsk) {
                        route.askClosed(input.peer, askId)
                        return@ChannelInputSink
                    }
                }

                route.newTask(input.peer, input.messageId, input.text)
            }
        }
    })
}
