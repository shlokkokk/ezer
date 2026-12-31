package com.shlok.ezer.core.engine.channels

import com.shlok.ezer.core.run.ChannelRejection
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.IOException
import java.math.BigDecimal

@Serializable
data class SlackBotIdentity(
    val url: String = "",
    val team: String = "",
    val user: String = "",
    @SerialName("team_id") val teamId: String = "",
    @SerialName("user_id") val userId: String = "",
    @SerialName("bot_id") val botId: String? = null,
)

@Serializable
data class SlackFile(
    val id: String = "",
    val name: String = "image.png",
    val mimetype: String = "",
    val size: Long = 0L,
    @SerialName("url_private_download") val urlPrivateDownload: String? = null,
    @SerialName("url_private") val urlPrivate: String? = null,
) {
    fun isImage(): Boolean = ChannelHttp.isImageMimeOrName(mimetype, name)
}

@Serializable
data class SlackMessage(
    val eventId: String,
    val channelId: String,
    val channelType: String,
    val userId: String,
    val teamId: String = "",
    val text: String = "",
    val ts: String = "",
    val threadTs: String? = null,
    val files: List<SlackFile> = emptyList(),
)

const val SLACK_MENTION = "app_mention"

fun slackTsAfter(ts: String, other: String): Boolean {
    val a = ts.trim().toBigDecimalOrNull()
    val b = other.trim().toBigDecimalOrNull()
    return if (a != null && b != null) a.compareTo(b) > 0 else ts > other
}

class SlackApiException(
    val errorCode: String,
    override val message: String,
) : IOException(message), ChannelRejection

class SlackAuthException(
    val errorCode: String,
    message: String,
) : IOException(message), ChannelRejection

class SlackSocketDisabledException(message: String) : IOException(message)
