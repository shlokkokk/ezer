package com.shlok.ezer.core.engine.run

import com.shlok.ezer.core.action.ConfirmChoice
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import java.io.IOException

@Serializable
data class ChannelPeer(
    val channelId: String,
    val peerId: String,
    val threadId: String? = null,
    val group: String? = null,
    val replyReference: String? = null,
) {
    fun withoutReplyReference(): ChannelPeer = copy(replyReference = null)
}

sealed interface Delivery {
    val id: String
    val threadId: String

    data class Notice(
        override val id: String,
        override val threadId: String,
        val text: String,
    ) : Delivery

    data class Progress(
        override val id: String,
        override val threadId: String,
        val text: String,
    ) : Delivery

    data class Result(
        override val id: String,
        override val threadId: String,
        val text: String,
        val restored: Boolean = false,
        val title: String? = null,
    ) : Delivery

    data class Image(
        override val id: String,
        override val threadId: String,
        val uri: String,
        val name: String,
        val size: Long = 0,
        val sha256: String? = null,
    ) : Delivery

    data class Ask(
        override val id: String,
        override val threadId: String,
        val askId: String,
        val kind: Kind,
        val text: String,
    ) : Delivery {
        enum class Kind {
            Input,
            Confirm,
            Takeover,
        }
    }
}

object RunDeliveryIds {
    private const val ACCEPTED_PREFIX = "accepted:"
    private const val RESULT_PREFIX = "result:"
    private const val CONDITION_PREFIX = "condition:"
    private const val ASK_PREFIX = "ask:"

    fun accepted(runKey: String): String = "$ACCEPTED_PREFIX$runKey"
    fun result(runKey: String): String = "$RESULT_PREFIX$runKey"
    fun condition(runKey: String): String = "$CONDITION_PREFIX$runKey"
    fun ask(runKey: String, id: String): String = "$ASK_PREFIX$runKey:$id"

    fun runKey(delivery: Delivery): String? = when (delivery) {
        is Delivery.Notice -> delivery.id.removePrefix(ACCEPTED_PREFIX).takeIf { delivery.id.startsWith(ACCEPTED_PREFIX) && it.isNotEmpty() }
        is Delivery.Result -> when {
            delivery.id.startsWith(RESULT_PREFIX) -> delivery.id.removePrefix(RESULT_PREFIX).takeIf { it.isNotEmpty() }
            delivery.id.startsWith(CONDITION_PREFIX) -> delivery.id.removePrefix(CONDITION_PREFIX).takeIf { it.isNotEmpty() }
            else -> null
        }
        is Delivery.Ask -> if (delivery.id.startsWith(ASK_PREFIX)) {
            delivery.id.removePrefix(ASK_PREFIX).substringBefore(':').takeIf { it.isNotEmpty() }
        } else null
        is Delivery.Image, is Delivery.Progress -> null
    }

    fun isAccepted(delivery: Delivery): Boolean = delivery is Delivery.Notice && runKey(delivery) != null
}

sealed interface ChannelInput {
    val peer: ChannelPeer

    data class Text(
        override val peer: ChannelPeer,
        val messageId: String,
        val text: String,
        val replyToAskId: String? = null,
        val requireMatchingAsk: Boolean = false,
    ) : ChannelInput

    data class Confirm(
        override val peer: ChannelPeer,
        val askId: String,
        val choice: ConfirmChoice,
    ) : ChannelInput

    data class Stop(
        override val peer: ChannelPeer,
        val runId: RunId,
    ) : ChannelInput
}

fun interface ChannelInputSink {
    suspend fun receive(input: ChannelInput)
}

interface ChannelRejection

enum class SendOutcome {
    Delivered,
    Failed,
    Uncertain,
}

fun sendOutcomeOf(e: Throwable): SendOutcome {
    if (e is CancellationException) throw e
    return when (e) {
        is ChannelRejection -> SendOutcome.Failed
        is IOException -> SendOutcome.Uncertain
        else -> SendOutcome.Uncertain
    }
}

interface Channel {
    val id: String
    val supportsImages: Boolean get() = false
    val confirms: Boolean
    fun isAlive(peer: ChannelPeer): Boolean = true
    fun start(sink: ChannelInputSink): AutoCloseable
    fun acknowledge(messageId: String) {}
    suspend fun send(peer: ChannelPeer, delivery: Delivery): SendOutcome
}

interface OwnerIdentity {
    fun isOwner(peer: ChannelPeer): Boolean
}

class MemoryOwnerIdentity : OwnerIdentity {
    private val owners = HashSet<String>()

    @Synchronized
    fun bind(peer: ChannelPeer) {
        owners.add(key(peer))
    }

    @Synchronized
    fun unbind(peer: ChannelPeer) {
        owners.remove(key(peer))
    }

    @Synchronized
    override fun isOwner(peer: ChannelPeer): Boolean = key(peer) in owners

    private fun key(peer: ChannelPeer): String = "${peer.channelId}\u0000${peer.peerId}"
}
