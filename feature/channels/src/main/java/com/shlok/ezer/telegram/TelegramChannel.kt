package com.shlok.ezer.telegram

import android.util.Log
import com.shlok.ezer.channel.ChannelGroupMentions
import com.shlok.ezer.channel.ChannelInbox
import com.shlok.ezer.channel.ChannelPlaceholders
import com.shlok.ezer.channel.PendingChannelMessage
import com.shlok.ezer.core.engine.agent.talk.AttachmentLines
import com.shlok.ezer.core.engine.channels.TelegramAccount
import com.shlok.ezer.core.engine.channels.TelegramApi
import com.shlok.ezer.core.engine.channels.TelegramMessage
import com.shlok.ezer.core.engine.channels.TelegramUpdate
import com.shlok.ezer.core.engine.run.ChannelPairing
import com.shlok.ezer.core.run.Channel
import com.shlok.ezer.core.run.ChannelInputSink
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.run.SendOutcome
import com.shlok.ezer.core.run.sendOutcomeOf
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Telegram Bot API channel adapter implementing [Channel]. Private chats accept only the paired owner;
 * groups accept messages that @mention (or reply to) the bot when the group switches allow it
 * ([TelegramStore.groups]). Supports image send/receive + quoted replies, and delegates routing
 * and task execution to the shared [com.shlok.ezer.core.engine.run.ChannelGateway].
 */
class TelegramChannel(
    private val store: TelegramStore,
    private val api: TelegramApi,
    private val activeAsk: (String) -> Delivery.Ask? = { null },
    private val log: (String) -> Unit = { Log.i(TAG, it) },
    private val imageFiles: TelegramImageFiles? = null,
    private val imageFailureText: () -> String = { "The images could not be received. No task was started. Please resend fewer or smaller images." },
    private val reportImageFailure: (suspend (ChannelPeer, Delivery.Notice) -> Unit)? = null,
) : Channel {
    override val id = ID
    override val confirms = false
    override val supportsImages = true
    @Volatile private var sink: ChannelInputSink? = null
    private val pollLock = Mutex()
    private val placeholders = ChannelPlaceholders<Long>()
    private val inbox = ChannelInbox(ID, activeAsk) { peer, notice ->
        reportImageFailure?.invoke(peer, notice) ?: send(peer, notice)
    }

    override fun isAlive(peer: ChannelPeer): Boolean = store.accepts(peer)

    override fun start(sink: ChannelInputSink): AutoCloseable {
        this.sink = sink
        return AutoCloseable { if (this.sink === sink) this.sink = null }
    }

    override fun acknowledge(messageId: String) = store.acknowledge(messageId)

    override suspend fun send(peer: ChannelPeer, delivery: Delivery): SendOutcome {
        if (peer.channelId != id || !isAlive(peer)) return SendOutcome.Failed
        val account = store.account() ?: return SendOutcome.Failed
        if (delivery is Delivery.Image) return sendImage(account, peer, delivery)
        val text = when (delivery) {
            is Delivery.Ask -> delivery.text
            is Delivery.Result -> delivery.text
            is Delivery.Notice -> delivery.text
            is Delivery.Progress -> delivery.text
            is Delivery.Image -> error("handled above")
        }
        return withContext(Dispatchers.IO) {
            val started = System.nanoTime()
            val outcome = try {
                if (!store.accepts(peer, account)) return@withContext SendOutcome.Failed
                val chat = chatOf(peer, account)
                if (delivery is Delivery.Progress) {
                    runCatching { api.sendChatAction(account.botToken, chat, "typing") }
                }
                val sentId = api.sendMessage(account.botToken, chat, text)
                placeholders.sent(delivery, sentId)
                placeholders.retire(delivery) { api.deleteMessage(account.botToken, chat, it) }
                SendOutcome.Delivered
            } catch (e: Exception) {
                sendOutcomeOf(e)
            }
            log("${delivery::class.simpleName} send $outcome in ${(System.nanoTime() - started) / 1_000_000} ms")
            outcome
        }
    }

    private suspend fun sendImage(account: TelegramAccount, peer: ChannelPeer, delivery: Delivery.Image): SendOutcome =
        withContext(Dispatchers.IO) {
            val files = imageFiles ?: return@withContext SendOutcome.Failed
            val bytes = try {
                if (!store.accepts(peer, account)) return@withContext SendOutcome.Failed
                files.read(delivery)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@withContext SendOutcome.Failed
            }
            if (!store.accepts(peer, account)) return@withContext SendOutcome.Failed
            try {
                api.sendPhoto(account.botToken, chatOf(peer, account), bytes, "ezer-image.png")
                SendOutcome.Delivered
            } catch (e: Exception) {
                sendOutcomeOf(e)
            }
        }

    suspend fun pollOnce(
        timeoutSeconds: Int = TelegramApi.DEFAULT_POLL_TIMEOUT_SEC,
    ): List<TelegramUpdate>? = pollLock.withLock {
        val input = sink ?: return@withLock null
        val account = store.account()?.takeIf { store.enabled() } ?: return@withLock null
        store.pending().forEach { pending ->
            if (!current(account, input)) return@withLock null
            if (!store.accepts(pending.peer, account)) {
                store.acknowledge(pending.messageId, account)
                return@forEach
            }
            dispatchPending(pending, account, input)
        }
        val buffered = store.bufferedAlbumUpdates()
        val updates = receiveUpdates(account, input, buffered.isNotEmpty(), timeoutSeconds) ?: return@withLock null
        if (store.account() != account || sink !== input || !store.enabled()) return@withLock null

        val pageFull = updates.size >= TelegramApi.MAX_UPDATE_PAGE_SIZE
        val ready = if (pageFull) updates.filterNot { isAlbumUpdate(it) }
            else (buffered + updates).distinctBy { it.updateId }
        val deferred = if (pageFull) (buffered + updates.filter { isAlbumUpdate(it) }).distinctBy { it.updateId }
            else emptyList()
        val albums = mutableMapOf<Pair<Long, String>, MutableList<TelegramMessage>>()
        for (update in ready) {
            val message = update.message ?: continue
            val groupId = message.mediaGroupId ?: continue
            albums.getOrPut(message.chat.id to groupId) { mutableListOf() } += message
        }
        val processedAlbums = mutableSetOf<Pair<Long, String>>()
        for (update in ready) {
            val message = update.message ?: continue
            val groupId = message.mediaGroupId
            val parts = if (groupId == null) {
                listOf(message)
            } else {
                val key = message.chat.id to groupId
                if (!processedAlbums.add(key)) continue
                albums.getValue(key).sortedBy { it.messageId }
            }
            if (!processIncoming(parts, account, input)) return@withLock null
        }
        val nextOffset = updates.maxOfOrNull { it.updateId + 1 } ?: store.offset()
        if (current(account, input)) store.savePoll(nextOffset, deferred, account)
        updates
    }

    
    private suspend fun receiveUpdates(
        account: TelegramAccount,
        input: ChannelInputSink,
        hasBufferedAlbum: Boolean,
        timeoutSeconds: Int,
    ): List<TelegramUpdate>? {
        val offset = store.offset()
        val timeout = if (hasBufferedAlbum) minOf(timeoutSeconds, 1) else timeoutSeconds
        var updates = api.getUpdatesCancellable(account.botToken, offset, timeout)
        if (!current(account, input)) return null
        if (updates.size >= TelegramApi.MAX_UPDATE_PAGE_SIZE) return updates
        if (!hasBufferedAlbum && updates.none { isAlbumUpdate(it) }) return updates
        repeat(ALBUM_SETTLE_ROUNDS) {
            delay(ALBUM_SETTLE_MS)
            if (!current(account, input)) return null
            val more = api.getUpdatesCancellable(account.botToken, offset, timeout)
            if (!current(account, input)) return null
            val known = updates.mapTo(mutableSetOf()) { it.updateId }
            val fresh = more.filter { known.add(it.updateId) }
            if (fresh.isEmpty()) return updates
            updates = updates + fresh
            if (updates.size >= TelegramApi.MAX_UPDATE_PAGE_SIZE) return updates
        }
        return updates
    }

    
    private fun isAlbumUpdate(update: TelegramUpdate): Boolean = update.message?.mediaGroupId != null

    
    private suspend fun processIncoming(
        parts: List<TelegramMessage>,
        account: TelegramAccount,
        input: ChannelInputSink,
    ): Boolean {
        val first = parts.first()
        val sender = first.from ?: return true
        if (sender.isBot) return true
        val userText = parts.firstNotNullOfOrNull { part -> part.userText().takeIf { it.isNotBlank() } }.orEmpty()
        val quotedText = parts.firstNotNullOfOrNull { part ->
            part.replyToMessage?.userText()?.takeIf { it.isNotBlank() }
        }
        val quotesMessage = parts.any { it.replyToMessage != null }
        val peer: ChannelPeer
        val body: String
        when (first.chat.type) {
            "private" -> {
                if (sender.id != account.ownerUserId) return true
                peer = store.messagePeer(account) ?: return false
                body = userText
            }
            "group", "supergroup" -> {
                body = ChannelGroupMentions.extractTelegramGroupText(userText, account.botUsername,
                    isReplyToBot = parts.any { it.replyToMessage?.from?.id == account.botId }) ?: return true
                if (ChannelGroupMentions.isBareMention(body,
                        hasAttachments = parts.any { directImageOf(it) != null || it.hasNonImageAttachment() },
                        quotesMessage = quotesMessage)) return true
                peer = store.groups.peer(ID, sender.id.toString(), first.chat.id.toString()) ?: return true
            }
            else -> return true
        }

        val rawText = composePromptText(body, quotedText)
        val askId = inbox.inputAskId(peer.threadId)
        val directImages = parts.mapNotNull { directImageOf(it) }
        val unsupportedParts = if (directImages.isEmpty()) emptyList() else
            parts.filter { directImageOf(it) == null && it.hasNonImageAttachment() }
        val kept = if (unsupportedParts.isEmpty()) parts else
            parts.filter { directImageOf(it) != null || !it.hasNonImageAttachment() }
        val lead = kept.first()
        val messageId = "tg-${lead.chat.id}-${lead.messageId}"
        if (store.hasMessage(messageId)) return true
        if (!current(account, input)) return false
        val alsoHandled = kept.drop(1).map { "tg-${it.chat.id}-${it.messageId}" }
        for (part in unsupportedParts) {
            val partId = "tg-${part.chat.id}-${part.messageId}"
            if (store.hasMessage(partId)) continue
            store.journal(partId, peer, inbox.unsupportedText(), noticeOnly = true, expectedAccount = account)
            store.pending().firstOrNull { it.messageId == partId }?.let { dispatchPending(it, account, input) }
        }

        val unsupported = inbox.isUnsupported(rawText,
            hasImages = directImages.isNotEmpty(), otherAttachments = kept.any { it.hasNonImageAttachment() })
        val images = if (unsupported) emptyList() else resolveImages(kept, directImages, peer, account)

        if (unsupported) {
            store.journal(
                messageId, peer, inbox.unsupportedText(), noticeOnly = true,
                expectedAccount = account, alsoHandled = alsoHandled,
            )
        } else if (images.isEmpty()) {
            if (rawText.isBlank()) return true
            // Skip bare `/start` pairing echoes once already paired.
            if (ChannelPairing.isStartCommand(rawText)) return true
            val replyTo = inbox.textReplyTo(askId, rawText, quotesMessage = quotesMessage)
            store.journal(
                messageId, peer, rawText, replyTo,
                expectedAccount = account,
                requireMatchingAsk = false,
                sourceImages = emptyList(),
                alsoHandled = alsoHandled,
            )
        } else {
            try {
                val files = imageFiles ?: throw IOException("Image storage unavailable")
                files.receive(account.botToken, peer, images) { stored ->
                    if (!current(account, input)) return@receive false
                    if (askId != null && inbox.inputAskId(peer.threadId) != askId) {
                        store.acknowledge(messageId, account, alsoHandled)
                        return@receive false
                    }
                    val composed = AttachmentLines.composeBytes(rawText, stored.map { it.path to it.bytes })
                    store.journal(
                        messageId, peer, composed, askId,
                        expectedAccount = account,
                        requireMatchingAsk = askId != null,
                        sourceImages = if (directImages.isEmpty()) emptyList() else stored,
                        alsoHandled = alsoHandled,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (!current(account, input)) return false
                store.journal(
                    messageId, peer, imageFailureText(), noticeOnly = true,
                    expectedAccount = account, alsoHandled = alsoHandled,
                )
            }
        }
        if (!current(account, input)) return false
        store.pending().firstOrNull { it.messageId == messageId }?.let { dispatchPending(it, account, input) }
        return true
    }

    
    private fun composePromptText(body: String, quoted: String?): String =
        if (quoted.isNullOrBlank()) body else if (body.isBlank()) quoted else "$body\n\n[Quoted: $quoted]"

    private fun resolveImages(
        parts: List<TelegramMessage>,
        direct: List<TelegramImageSource>,
        peer: ChannelPeer,
        account: TelegramAccount,
    ): List<TelegramImageSource> {
        if (direct.isNotEmpty()) return direct
        val replied = parts.firstNotNullOfOrNull { it.replyToMessage } ?: return emptyList()
        directImageOf(replied)?.let { return listOf(it) }
        val repliedId = "tg-${replied.chat.id}-${replied.messageId}"
        return store.sourceImages(peer, account, repliedId).orEmpty()
    }

    private fun directImageOf(message: TelegramMessage): DownloadTelegramImage? {
        val largest = message.photo?.maxByOrNull { it.width * it.height }
        if (largest != null) return DownloadTelegramImage(largest.fileId, "jpg")
        val doc = message.document ?: return null
        val mime = doc.mimeType.orEmpty().lowercase()
        if (!mime.startsWith("image/")) return null
        val ext = mime.substringAfter("image/").substringBefore(';').ifBlank { "jpg" }
        return DownloadTelegramImage(doc.fileId, if (ext == "jpeg") "jpg" else ext)
    }

    
    private fun chatOf(peer: ChannelPeer, account: TelegramAccount): Long = peer.group?.toLong() ?: account.ownerChatId

    private fun current(account: TelegramAccount, input: ChannelInputSink) =
        store.account() == account && sink === input && store.enabled()

    private suspend fun dispatchPending(pending: PendingChannelMessage, account: TelegramAccount, input: ChannelInputSink) {
        if (!current(account, input) || !store.accepts(pending.peer, account)) return
        inbox.dispatch(pending, input, acknowledge = { if (current(account, input)) store.acknowledge(pending.messageId, account) })
    }

    companion object {
        const val ID = "telegram"
        private const val TAG = "EzerTelegram"
        
        private const val ALBUM_SETTLE_MS = 500L
        
        private const val ALBUM_SETTLE_ROUNDS = 3
    }
}
