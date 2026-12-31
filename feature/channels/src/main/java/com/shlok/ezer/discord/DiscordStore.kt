package com.shlok.ezer.discord

import com.shlok.ezer.diag.EzerLog
import android.content.Context
import com.shlok.ezer.channel.ChannelGroups
import com.shlok.ezer.channel.PendingChannelMessage
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import com.shlok.ezer.settings.KeyCipher
import com.shlok.ezer.settings.KeystoreKeyCipher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.io.File

@Serializable
data class DiscordAccount(
    val botToken: String,
    val botUserId: String,
    val botUsername: String,
    val botDisplayName: String = "",
    val applicationId: String,
    val ownerUserId: String,
    val ownerUsername: String = "",
    val dmChannelId: String,
    val enabled: Boolean = true,
)

@Serializable
private data class DiscordState(
    
    val recentSources: Map<String, String> = emptyMap(),
    val pending: List<PendingChannelMessage> = emptyList(),
    val acknowledgedMessages: List<String> = emptyList(),
    val dmHistoryCursor: String? = null,
)

class DiscordStore internal constructor(
    private val dir: File,
    private val cipher: KeyCipher,
) {
    constructor(context: Context) : this(File(context.filesDir, "discord"), KeystoreKeyCipher("ezer-discord-account"))

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val accountFile get() = File(dir, "account.enc")
    private val stateFile get() = File(dir, "state.json")

    private val _account = MutableStateFlow(readAccount())
    val account: StateFlow<DiscordAccount?> = _account.asStateFlow()

    private var state = readState()

    init {
        runCatching { File(dir, "unlock.json").delete() }
    }

    
    val groups = ChannelGroups(File(dir, "group_policy.json")) { _account.value?.ownerUserId }

    @Synchronized fun current(): DiscordAccount? = _account.value

    
    @Synchronized fun saveAccount(account: DiscordAccount) {
        val previous = _account.value
        if (previous == null || previous.ownerUserId != account.ownerUserId || previous.botUserId != account.botUserId) {
            writeState(DiscordState())
        }
        dir.mkdirs()
        val raw = json.encodeToString(DiscordAccount.serializer(), account).encodeToByteArray()
        AtomicFiles.write(accountFile, cipher.encrypt(raw), durable = true)
        _account.value = account
    }

    @Synchronized fun setEnabled(enabled: Boolean) {
        val current = _account.value ?: return
        if (current.enabled != enabled) saveAccount(current.copy(enabled = enabled))
    }

    @Synchronized fun isOwner(userId: String, channelId: String): Boolean {
        val acc = _account.value ?: return false
        return acc.ownerUserId == userId && acc.dmChannelId == channelId
    }

    
    @Synchronized fun accepts(peer: ChannelPeer): Boolean {
        val acc = _account.value ?: return false
        if (!acc.enabled || peer.channelId != DiscordChannel.ID) return false
        return if (peer.group != null) {
            groups.accepts(peer)
        } else {
            isOwner(peer.peerId, peer.threadId)
        }
    }

    
    @Synchronized fun canUnlock(peer: ChannelPeer?): Boolean {
        if (peer == null || peer.group != null || !accepts(peer)) return false
        return isOwner(peer.peerId, peer.threadId)
    }

    @Synchronized fun hasMessage(messageId: String): Boolean =
        messageId in state.acknowledgedMessages || state.pending.any { it.messageId == messageId }

    @Synchronized fun rememberSource(peer: ChannelPeer, messageId: String) {
        writeState(state.copy(recentSources = state.recentSources + (peerKey(peer) to messageId)))
    }

    @Synchronized fun lastSource(peer: ChannelPeer): String? = state.recentSources[peerKey(peer)]

    @Synchronized fun journal(
        messageId: String,
        peer: ChannelPeer,
        text: String,
        replyToAskId: String? = null,
        noticeOnly: Boolean = false,
        requireMatchingAsk: Boolean? = null,
        alsoNotice: String? = null,
    ): PendingChannelMessage? {
        if (!accepts(peer) || hasMessage(messageId)) return null
        val entry = PendingChannelMessage(messageId, peer, text, replyToAskId, noticeOnly, requireMatchingAsk, alsoNotice)
        val dmCursor = if (peer.group == null) latestMessageId(state.dmHistoryCursor, messageId) else state.dmHistoryCursor
        writeState(state.copy(pending = state.pending + entry, dmHistoryCursor = dmCursor))
        return entry
    }

    @Synchronized fun pending(): List<PendingChannelMessage> = state.pending

    
    @Synchronized fun catchUpCursor(): String? = state.dmHistoryCursor

    @Synchronized fun acknowledge(messageId: String, privateMessage: Boolean = false) {
        val dmCursor = if (privateMessage) latestMessageId(state.dmHistoryCursor, messageId) else state.dmHistoryCursor
        if (dmCursor == state.dmHistoryCursor && messageId in state.acknowledgedMessages &&
            state.pending.none { it.messageId == messageId }) return
        writeState(
            state.copy(
                pending = state.pending.filterNot { it.messageId == messageId },
                dmHistoryCursor = dmCursor,
                acknowledgedMessages = (state.acknowledgedMessages.filterNot { it == messageId } + messageId)
                    .takeLast(MAX_ACKNOWLEDGED_MESSAGES),
            ),
        )
    }

    @Synchronized fun clear() {
        accountFile.delete()
        stateFile.delete()
        state = DiscordState()
        _account.value = null
    }

    private fun readAccount(): DiscordAccount? = runCatching {
        if (!accountFile.isFile) return@runCatching null
        json.decodeFromString(DiscordAccount.serializer(), cipher.decrypt(accountFile.readBytes()).decodeToString())
    }.onFailure { EzerLog.w(TAG, "Failed to read discord account", it) }.getOrNull()

    private fun readState(): DiscordState = runCatching {
        if (!stateFile.isFile) return@runCatching DiscordState()
        val raw = json.parseToJsonElement(stateFile.readText()).jsonObject
        val saved = json.decodeFromJsonElement(DiscordState.serializer(), raw)
        if ("dmHistoryCursor" in raw) return@runCatching saved
        val lastDm = _account.value?.let { saved.recentSources["${it.ownerUserId}:${it.dmChannelId}"] }
            ?.takeIf { it in saved.acknowledgedMessages }
        val privateIds = saved.pending.filter { it.peer.group == null }.map { it.messageId } + listOfNotNull(lastDm)
        saved.copy(dmHistoryCursor = privateIds.maxWithOrNull(MESSAGE_ORDER)
            ?: (saved.acknowledgedMessages + saved.pending.map { it.messageId }).maxWithOrNull(MESSAGE_ORDER))
    }.getOrElse { DiscordState() }

    private fun writeState(next: DiscordState) {
        dir.mkdirs()
        AtomicFiles.write(stateFile, json.encodeToString(DiscordState.serializer(), next), durable = true)
        state = next
    }

    private fun latestMessageId(previous: String?, next: String): String =
        if (previous == null || MESSAGE_ORDER.compare(next, previous) > 0) next else previous

    private fun peerKey(peer: ChannelPeer) = "${peer.peerId}:${peer.threadId}"

    companion object {
        private const val TAG = "DiscordStore"
        private val MESSAGE_ORDER = compareBy<String>({ it.length }, { it })
        internal const val MAX_ACKNOWLEDGED_MESSAGES = 512
    }
}
