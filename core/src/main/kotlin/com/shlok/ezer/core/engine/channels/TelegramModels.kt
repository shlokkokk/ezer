package com.shlok.ezer.core.engine.channels

import com.shlok.ezer.core.run.ChannelRejection
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import java.io.IOException

@Serializable
data class TelegramAccount(
    val botToken: String,
    val botId: Long,
    val botUsername: String,
    val botName: String = "",
    val ownerUserId: Long,
    val ownerChatId: Long,
    val ownerUsername: String? = null,
    val ownerDisplayName: String? = null,
)

@Serializable
data class TelegramBotInfo(
    val id: Long,
    val username: String = "",
    @SerialName("first_name") val firstName: String = "",
)

@Serializable
data class TelegramUser(
    val id: Long,
    @SerialName("is_bot") val isBot: Boolean = false,
    @SerialName("first_name") val firstName: String = "",
    @SerialName("last_name") val lastName: String? = null,
    val username: String? = null,
) {
    fun displayName(): String {
        val full = listOfNotNull(
            firstName.trim().takeIf { it.isNotEmpty() },
            lastName?.trim()?.takeIf { it.isNotEmpty() },
        ).joinToString(" ")
        if (full.isNotEmpty()) return full
        val u = username?.trim()?.takeIf { it.isNotEmpty() }
        if (u != null) return if (u.startsWith("@")) u else "@$u"
        return id.toString()
    }
}

@Serializable
data class TelegramChat(
    val id: Long,
    val type: String = "",
)

@Serializable
data class TelegramPhotoSize(
    @SerialName("file_id") val fileId: String,
    @SerialName("file_unique_id") val fileUniqueId: String = "",
    val width: Int = 0,
    val height: Int = 0,
    @SerialName("file_size") val fileSize: Long? = null,
)

@Serializable
data class TelegramDocument(
    @SerialName("file_id") val fileId: String,
    @SerialName("file_name") val fileName: String? = null,
    @SerialName("mime_type") val mimeType: String? = null,
    @SerialName("file_size") val fileSize: Long? = null,
)

@Serializable
data class TelegramMessage(
    @SerialName("message_id") val messageId: Long,
    val from: TelegramUser? = null,
    val chat: TelegramChat,
    val date: Long = 0,
    val text: String? = null,
    val caption: String? = null,
    val photo: List<TelegramPhotoSize>? = null,
    val document: TelegramDocument? = null,
    @SerialName("media_group_id") val mediaGroupId: String? = null,
    @SerialName("reply_to_message") val replyToMessage: TelegramMessage? = null,
    val voice: JsonElement? = null,
    val audio: JsonElement? = null,
    val video: JsonElement? = null,
    @SerialName("video_note") val videoNote: JsonElement? = null,
    val animation: JsonElement? = null,
    val sticker: JsonElement? = null,
) {
    fun userText(): String = (text ?: caption).orEmpty().trim()

    fun hasNonImageAttachment(): Boolean {
        if (voice != null || audio != null || video != null || videoNote != null || animation != null || sticker != null) {
            return true
        }
        val doc = document ?: return false
        val mime = doc.mimeType?.trim()?.lowercase().orEmpty()
        return !mime.startsWith("image/")
    }
}

@Serializable
data class TelegramUpdate(
    @SerialName("update_id") val updateId: Long,
    val message: TelegramMessage? = null,
)

@Serializable
data class TelegramFileInfo(
    @SerialName("file_id") val fileId: String,
    @SerialName("file_size") val fileSize: Long? = null,
    @SerialName("file_path") val filePath: String? = null,
)

class TelegramApiException(
    val code: Int,
    message: String,
    val retryAfterSec: Int? = null,
) : IOException(message), ChannelRejection

class TelegramHttpException(val httpCode: Int) : IOException("Telegram HTTP $httpCode")

/** The status alone is enough: a refusal does not always come with a readable answer. */
fun Throwable.isRevokedToken(): Boolean = when (this) {
    is TelegramApiException -> code in TOKEN_GONE
    is TelegramHttpException -> httpCode in TOKEN_GONE
    else -> false
}

private val TOKEN_GONE = setOf(401, 404)
