package com.shlok.ezer.channel

import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class ChannelGroupPolicy(
    val allowGroupMentions: Boolean = false,
    val allowAnyone: Boolean = false,
    val allowNonOwnerPhoneTasks: Boolean = false,
) {
    
    fun allowsGroupMessage(isOwner: Boolean): Boolean =
        allowGroupMentions && (isOwner || allowAnyone)

    
    fun allowsPhoneTasks(isOwner: Boolean): Boolean =
        isOwner || (allowGroupMentions && allowAnyone && allowNonOwnerPhoneTasks)

    
    fun normalized(): ChannelGroupPolicy = when {
        !allowGroupMentions -> ChannelGroupPolicy()
        !allowAnyone -> copy(allowNonOwnerPhoneTasks = false)
        else -> this
    }
}

class ChannelGroups(private val file: File, private val ownerId: () -> String?) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _policy = MutableStateFlow(read())
    val policy: StateFlow<ChannelGroupPolicy> = _policy.asStateFlow()

    @Synchronized fun set(next: ChannelGroupPolicy) {
        val value = next.normalized()
        file.parentFile?.mkdirs()
        AtomicFiles.write(file, json.encodeToString(ChannelGroupPolicy.serializer(), value), durable = true)
        _policy.value = value
    }

    @Synchronized fun clear() {
        file.delete()
        _policy.value = ChannelGroupPolicy()
    }

    
    fun isOwner(peer: ChannelPeer): Boolean = peer.group == null || peer.peerId == ownerId()

    
    fun accepts(peer: ChannelPeer): Boolean = peer.group != null && _policy.value.allowsGroupMessage(isOwner(peer))

    
    fun allowsPhoneTasks(peer: ChannelPeer): Boolean = peer.group == null || _policy.value.allowsPhoneTasks(isOwner(peer))

    
    fun peer(channelId: String, senderId: String, groupId: String): ChannelPeer? =
        groupPeer(channelId, senderId, groupId).takeIf(::accepts)

    private fun read(): ChannelGroupPolicy = runCatching {
        if (!file.isFile) ChannelGroupPolicy()
        else json.decodeFromString(ChannelGroupPolicy.serializer(), file.readText()).normalized()
    }.getOrDefault(ChannelGroupPolicy())
}

fun groupPeer(channelId: String, senderId: String, groupId: String): ChannelPeer =
    ChannelPeer(channelId, senderId, "$channelId-group_${groupId}_$senderId", group = groupId)

object ChannelGroupMentions {
    
    fun isBareMention(body: String, hasAttachments: Boolean, quotesMessage: Boolean): Boolean =
        body.isBlank() && !hasAttachments && !quotesMessage

    
    fun extractUserIdMention(text: String, botUserId: String?): String? {
        val id = botUserId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val plainTag = "<@$id>"
        val nickTag = "<@!$id>"
        if (!text.contains(plainTag) && !text.contains(nickTag)) return null
        return collapseWhitespace(text.replace(plainTag, " ").replace(nickTag, " "))
    }

    
    fun extractTelegramGroupText(text: String, botUsername: String?, isReplyToBot: Boolean): String? {
        val username = botUsername?.trim()?.removePrefix("@")?.takeIf { it.isNotEmpty() }
        if (username != null) {
            val target = "@$username"
            var pos = 0
            var matched = false
            val out = StringBuilder(text.length)
            while (pos < text.length) {
                val idx = text.indexOf(target, startIndex = pos, ignoreCase = true)
                if (idx < 0) {
                    out.append(text, pos, text.length)
                    break
                }
                val end = idx + target.length
                val beforeOk = idx == 0 || !isIdentChar(text[idx - 1])
                val afterOk = end == text.length || !isIdentChar(text[end])
                if (beforeOk && afterOk) {
                    matched = true
                    out.append(text, pos, idx)
                    out.append(' ')
                    pos = end
                } else {
                    out.append(text, pos, idx + 1)
                    pos = idx + 1
                }
            }
            if (matched) return collapseWhitespace(out.toString())
        }
        return if (isReplyToBot) text.trim() else null
    }

    private fun isIdentChar(c: Char): Boolean =
        c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '_'

    
    private val innerSpaces = Regex("(?<=\\S)[ \\t]{2,}")

    
    private fun collapseWhitespace(raw: String): String {
        val out = StringBuilder(raw.length)
        var inCode = false
        for (line in raw.split('\n')) {
            if (out.isNotEmpty()) out.append('\n')
            val fence = line.trimStart().startsWith("```")
            when {
                inCode -> {
                    out.append(line)
                    if (fence) inCode = false
                }
                fence -> {
                    inCode = true
                    out.append(line)
                }
                else -> out.append(innerSpaces.replace(line, " "))
            }
        }
        return out.toString().trim()
    }
}
