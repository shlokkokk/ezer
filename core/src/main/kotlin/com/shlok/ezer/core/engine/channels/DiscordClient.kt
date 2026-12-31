package com.shlok.ezer.core.engine.channels

import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.run.ChannelMarkup
import com.shlok.ezer.core.engine.run.ChannelText
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * Talks to the Discord REST API v10. People in a text are notified, `@everyone`, `@here` and roles are not.
 * A server error after a send is no refusal: the message may have arrived.
 */
class DiscordApi(
    private val http: OkHttpClient,
    baseUrl: String = DEFAULT_BASE_URL,
) {
    private val base = baseUrl.trimEnd('/')
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun verifyBot(rawToken: String): DiscordBotIdentity = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        require(isValidTokenFormat(token)) { "Invalid Discord bot token format" }
        val user = getCurrentUser(token)
        val app = getCurrentApplication(token)
        DiscordBotIdentity(user, app)
    }

    suspend fun getCurrentUser(rawToken: String): DiscordUser = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val req = requestBuilder("$base/users/@me", token).get().build()
        val body = ChannelHttp.executeRead(http, req) { resp -> readChecked(resp, token, retryOn5xxUncertain = false) }
        json.decodeFromString(DiscordUser.serializer(), body)
    }

    suspend fun getCurrentApplication(rawToken: String): DiscordApplication = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val req = requestBuilder("$base/oauth2/applications/@me", token).get().build()
        val body = ChannelHttp.executeRead(http, req) { resp -> readChecked(resp, token, retryOn5xxUncertain = false) }
        json.decodeFromString(DiscordApplication.serializer(), body)
    }

    suspend fun getGatewayUrl(rawToken: String): String = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val req = requestBuilder("$base/gateway/bot", token).get().build()
        val body = ChannelHttp.executeRead(http, req) { resp -> readChecked(resp, token, retryOn5xxUncertain = false) }
        val obj = json.parseToJsonElement(body).jsonObject
        obj["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw IOException("Discord gateway URL missing")
    }

    suspend fun messagesAfter(
        rawToken: String,
        channelId: String,
        afterId: String,
        limit: Int = 100,
    ): List<DiscordMessage> = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val pageSize = limit.coerceIn(1, 100)
        var cursor = afterId
        val collected = LinkedHashMap<String, DiscordMessage>()
        while (true) {
            val url = "$base/channels/$channelId/messages?after=$cursor&limit=$pageSize"
            val req = requestBuilder(url, token).get().build()
            val body = executeWith429Retry(readOnly = true, req = req, token = token, retryOn5xxUncertain = false)
            val arr = json.parseToJsonElement(body) as? JsonArray ?: break
            for (el in arr) {
                val m = runCatching { json.decodeFromJsonElement(DiscordMessage.serializer(), el) }.getOrNull() ?: continue
                // One that was already seen would run its task again.
                if (ID_ORDER.compare(m.id, afterId) > 0) collected.putIfAbsent(m.id, m)
            }
            // Counted and moved on by what came, not by what could be read, or one odd message would end the search.
            val newest = arr.mapNotNull { ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull }.maxWithOrNull(ID_ORDER)
            if (arr.size < pageSize || newest == null || ID_ORDER.compare(newest, cursor) <= 0) break
            cursor = newest
        }
        collected.values.sortedWith(SNOWFLAKE_ORDER)
    }

    suspend fun sendTyping(rawToken: String, channelId: String): Unit = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val req = requestBuilder("$base/channels/$channelId/typing", token)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        try {
            ChannelHttp.executeSendOnce(http, req) { resp ->
                resp.body?.close()
            }
        } catch (e: IOException) {
            throw IOException(ChannelHttp.safeNetworkMessage(e, req.url.toString(), token), e)
        }
    }

    suspend fun sendMessage(
        rawToken: String,
        channelId: String,
        text: String,
        replyToMessageId: String? = null,
    ): String? = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val parts = ChannelText.prepare(text, ChannelMarkup.Markdown, MAX_MESSAGE_CHARS).ifEmpty { listOf(" ") }
        var firstId: String? = null
        for ((index, part) in parts.withIndex()) {
            val payload = buildJsonObject {
                put("content", part)
                put("allowed_mentions", ALLOWED_MENTIONS_SAFE)
                if (!replyToMessageId.isNullOrBlank()) {
                    put(
                        "message_reference",
                        buildJsonObject {
                            put("message_id", replyToMessageId)
                            put("fail_if_not_exists", false)
                        },
                    )
                }
            }.toString()
            val req = requestBuilder("$base/channels/$channelId/messages", token)
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            val body = ChannelHttp.sendPart(index, parts.size) {
                executeWith429Retry(readOnly = false, req = req, token = token, retryOn5xxUncertain = true)
            }
            if (index == 0) {
                firstId = runCatching {
                    json.parseToJsonElement(body).jsonObject["id"]?.jsonPrimitive?.contentOrNull
                }.getOrNull()
            }
        }
        firstId
    }

    suspend fun deleteMessage(
        rawToken: String,
        channelId: String,
        messageId: String,
    ): Unit = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val req = requestBuilder("$base/channels/$channelId/messages/$messageId", token)
            .delete()
            .build()
        executeWith429Retry(readOnly = false, req = req, token = token, retryOn5xxUncertain = false)
    }

    suspend fun sendPhoto(
        rawToken: String,
        channelId: String,
        bytes: ByteArray,
        fileName: String,
        caption: String = "",
        replyToMessageId: String? = null,
    ): String = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val safeName = fileName.trim().ifEmpty { "image.jpg" }
        val contentType = ChannelHttp.imageContentType(safeName)
        val payload = buildJsonObject {
            if (caption.isNotBlank()) {
                put("content", caption.takeWhole(MAX_MESSAGE_CHARS))
            }
            put("allowed_mentions", ALLOWED_MENTIONS_SAFE)
            if (!replyToMessageId.isNullOrBlank()) {
                put(
                    "message_reference",
                    buildJsonObject {
                        put("message_id", replyToMessageId)
                        put("fail_if_not_exists", false)
                    },
                )
            }
        }.toString()
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("payload_json", payload)
            .addFormDataPart("files[0]", safeName, bytes.toRequestBody(contentType.toMediaType()))
            .build()
        val req = requestBuilder("$base/channels/$channelId/messages", token)
            .post(multipart)
            .build()
        executeWith429Retry(readOnly = false, req = req, token = token, retryOn5xxUncertain = true)
    }

    suspend fun downloadAttachment(
        url: String,
        maxBytes: Long = MAX_DOWNLOAD_BYTES,
    ): ByteArray = withContext(Dispatchers.IO) {
        // Never send Authorization header to attachment hosts.
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        ChannelHttp.executeRead(http, req) { resp ->
            if (!resp.isSuccessful) throw IOException("Discord attachment HTTP ${resp.code}")
            ChannelHttp.readBytesLimited(resp, maxBytes, "Discord attachment")
        }
    }

    private suspend fun executeWith429Retry(
        readOnly: Boolean,
        req: Request,
        token: String,
        retryOn5xxUncertain: Boolean,
    ): String {
        var attempt = 0
        while (true) {
            val result = try {
                val exec: suspend (OkHttpClient, Request, Int?, (Response) -> Pair<Int, String>) -> Pair<Int, String> =
                    if (readOnly) ChannelHttp::executeRead else ChannelHttp::executeSendOnce
                exec(http, req, null) { resp ->
                    resp.code to (resp.body?.string().orEmpty())
                }
            } catch (e: IOException) {
                throw IOException(ChannelHttp.safeNetworkMessage(e, req.url.toString(), token), e)
            }
            val code = result.first
            val body = result.second
            if (code == 429 && attempt == 0) {
                attempt++
                val waitMs = parseRetryAfterMs(body)
                delay(waitMs)
                continue
            }
            return handleStatus(code, body, token, retryOn5xxUncertain)
        }
    }

    private fun readChecked(resp: Response, token: String, retryOn5xxUncertain: Boolean): String {
        val body = resp.body?.string().orEmpty()
        return handleStatus(resp.code, body, token, retryOn5xxUncertain)
    }

    private fun handleStatus(
        code: Int,
        body: String,
        token: String,
        retryOn5xxUncertain: Boolean,
    ): String {
        if (code in 200..299) return body
        val safeSnippet = ChannelHttp.scrubToken(body, token).takeWhole(200)
        if (code == 401) {
            throw DiscordAuthException("Discord authentication failed (HTTP 401)")
        }
        if (retryOn5xxUncertain && code in 500..599) {
            throw IOException("Discord server error HTTP $code: $safeSnippet")
        }
        val apiCode = runCatching {
            json.parseToJsonElement(body).jsonObject["code"]?.jsonPrimitive?.intOrNull
        }.getOrNull()
        throw DiscordApiException(code, apiCode, "Discord HTTP $code${apiCode?.let { " (code $it)" }.orEmpty()}: $safeSnippet")
    }

    private fun parseRetryAfterMs(body: String): Long {
        val seconds = runCatching {
            json.parseToJsonElement(body).jsonObject["retry_after"]?.jsonPrimitive?.doubleOrNull
        }.getOrNull() ?: 1.5
        return (seconds * 1000.0).toLong().coerceIn(250L, 15_000L)
    }

    private fun requestBuilder(url: String, token: String): Request.Builder =
        Request.Builder()
            .url(url)
            .header("Authorization", "Bot $token")
            .header("User-Agent", USER_AGENT)

    companion object {
        const val DEFAULT_BASE_URL = "https://discord.com/api/v10"
        const val DEVELOPER_PORTAL_URL = "https://discord.com/developers/applications"
        const val MAX_MESSAGE_CHARS = 2000
        const val MAX_DOWNLOAD_BYTES = 20L * 1024L * 1024L

        private const val USER_AGENT = "DiscordBot (https://github.com/shlokkokk/ezer, 1.0)"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val TOKEN_PART = Regex("^[A-Za-z0-9_-]+$")
        private val ALLOWED_MENTIONS_SAFE: JsonObject = buildJsonObject {
            put("parse", buildJsonArray { add(JsonPrimitive("users")) })
            put("replied_user", true)
        }

        /** Ids are numbers written as text and may be too long for a Long. */
        private val ID_ORDER: Comparator<String> = compareBy({ it.length }, { it })
        val SNOWFLAKE_ORDER: Comparator<DiscordMessage> = compareBy(ID_ORDER) { it.id }

        fun sanitizeToken(raw: String): String {
            var s = raw.trim().trim('"', '\'').trim()
            if (s.startsWith("Bot ", ignoreCase = true)) {
                s = s.substring(4).trim()
            }
            return s
        }

        fun isValidTokenFormat(raw: String): Boolean {
            val cleaned = sanitizeToken(raw)
            val parts = cleaned.split('.')
            if (parts.size != 3) return false
            return parts[0].length >= 20 && parts[1].length >= 4 && parts[2].length >= 20 &&
                parts.all { TOKEN_PART.matches(it) }
        }

        fun botInviteUrl(applicationId: String): String =
            "https://discord.com/oauth2/authorize?client_id=${applicationId.trim()}&scope=bot"

        fun dmProfileUrl(botUserId: String): String =
            "https://discord.com/users/${botUserId.trim()}"
    }
}
