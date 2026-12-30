package com.shlok.ezer.core.engine.channels

import com.shlok.ezer.core.run.ChannelRejection
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.IOException

@Serializable
data class DiscordUser(
    val id: String,
    val username: String,
    @SerialName("global_name") val globalName: String? = null,
    val bot: Boolean = false,
) {
    fun displayLabel(): String = globalName?.takeIf { it.isNotBlank() } ?: "@$username"
}

@Serializable
data class DiscordApplication(
    val id: String,
    val name: String = "",
    val flags: Long = 0L,
)

@Serializable
data class DiscordAttachment(
    val id: String,
    val filename: String,
    val size: Long = 0L,
    val url: String,
    @SerialName("proxy_url") val proxyUrl: String? = null,
    @SerialName("content_type") val contentType: String? = null,
    val width: Int? = null,
    val height: Int? = null,
) {
    fun isImage(): Boolean = ChannelHttp.isImageMimeOrName(contentType, filename)
}

@Serializable
data class DiscordReferencedMessage(
    val id: String,
    val content: String = "",
    val author: DiscordUser? = null,
    val attachments: List<DiscordAttachment> = emptyList(),
)

@Serializable
data class DiscordMessage(
    val id: String,
    @SerialName("channel_id") val channelId: String,
    @SerialName("guild_id") val guildId: String? = null,
    val author: DiscordUser,
    val content: String = "",
    val attachments: List<DiscordAttachment> = emptyList(),
    @SerialName("referenced_message") val referencedMessage: DiscordReferencedMessage? = null,
)

class DiscordApiException(
    val httpCode: Int,
    val apiCode: Int? = null,
    override val message: String,
) : IOException(message), ChannelRejection

class DiscordAuthException(message: String) : IOException(message), ChannelRejection

data class DiscordBotIdentity(
    val user: DiscordUser,
    val application: DiscordApplication,
)
