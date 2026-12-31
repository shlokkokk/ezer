package com.shlok.ezer.channel

import com.shlok.ezer.core.engine.run.ChannelCommands
import com.shlok.ezer.core.run.ChannelInput
import com.shlok.ezer.core.run.ChannelInputSink
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Delivery
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.channels

@Serializable
data class PendingChannelMessage(
    val messageId: String,
    val peer: ChannelPeer,
    val text: String,
    val replyToAskId: String? = null,
    
    @SerialName("imageFailure") val noticeOnly: Boolean = false,
    /** Null identifies journal records written before image replies were marked explicitly. */
    val requireMatchingAsk: Boolean? = null,
    
    val alsoNotice: String? = null,
)

class ChannelInbox(
    private val channelId: String,
    private val activeAsk: (String) -> Delivery.Ask?,
    private val reportNotice: suspend (ChannelPeer, Delivery.Notice) -> Unit,
) {
    
    fun inputAskId(threadId: String): String? =
        activeAsk(threadId)?.takeIf { it.kind == Delivery.Ask.Kind.Input }?.askId

    
    fun textReplyTo(askId: String?, text: String, quotesMessage: Boolean): String? =
        askId.takeUnless { !quotesMessage && ChannelCommands.isStop(text) }

    
    fun isUnsupported(text: String, hasImages: Boolean, otherAttachments: Boolean): Boolean =
        otherAttachments || (text.isBlank() && !hasImages)

    
    fun unsupportedText(): String = S.channels.channelUnsupportedMessage

    
    fun verdict(text: String, ownImages: Boolean, otherAttachments: Boolean, quotedImages: Boolean = false): Pair<Boolean, String?> =
        if (ownImages) false to if (otherAttachments) unsupportedText() else null
        else isUnsupported(text, hasImages = quotedImages, otherAttachments) to null

    suspend fun dispatch(
        pending: PendingChannelMessage,
        sink: ChannelInputSink,
        acknowledge: () -> Unit,
        requireMatchingAsk: Boolean = pending.requireMatchingAsk ?: false,
    ) {
        if (pending.noticeOnly) {
            val notice = Delivery.Notice(
                "$channelId:notice:${pending.peer.threadId}:${pending.messageId}",
                pending.peer.threadId,
                pending.text,
            )
            reportNotice(pending.peer, notice)
            acknowledge()
        } else {
            pending.alsoNotice?.let {
                reportNotice(pending.peer, Delivery.Notice(
                    "$channelId:notice:${pending.peer.threadId}:${pending.messageId}:attachments", pending.peer.threadId, it,
                ))
            }
            sink.receive(ChannelInput.Text(pending.peer, pending.messageId, pending.text, pending.replyToAskId, requireMatchingAsk))
        }
    }
}
