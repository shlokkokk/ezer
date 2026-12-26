package com.shlok.ezer.core.engine.run

interface Interaction {
    suspend fun publish(ask: Delivery.Ask): DeliveryState
    fun resolved(askId: String)
    val remote: Boolean get() = false
}

object LocalInteraction : Interaction {
    override suspend fun publish(ask: Delivery.Ask): DeliveryState = DeliveryState.Delivered
    override fun resolved(askId: String) {}
    override val remote: Boolean = false
}

class ChannelInteraction(
    private val outbox: Outbox,
    private val channel: Channel,
    private val peer: ChannelPeer,
    private val runKey: String,
    override val remote: Boolean = true,
    private val formatText: (String) -> String = { it },
) : Interaction {
    override suspend fun publish(ask: Delivery.Ask): DeliveryState {
        val delivery = ask.copy(
            id = RunDeliveryIds.ask(runKey, ask.askId),
            text = formatText(ask.text),
        )
        outbox.prepare(peer, listOf(delivery))
        return outbox.deliver(channel, peer, delivery).state
    }

    override fun resolved(askId: String) {}
}
