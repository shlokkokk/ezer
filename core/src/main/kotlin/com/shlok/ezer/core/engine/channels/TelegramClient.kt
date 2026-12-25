package com.shlok.ezer.core.engine.channels

import com.shlok.ezer.core.run.ChannelMarkup
import com.shlok.ezer.core.run.ChannelText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException

/**
 * Pure JVM Telegram Bot API client.
 * Fixes F1 (send-once mutations), F2 (awaitBody prevents hanging on dropped response bodies),
 * B6.9 (non-JSON 200 throws TelegramHttpException so outcome is Uncertain),
 * passes over single malformed updates, and scrubs the bot token from every error message.
 */
class TelegramApi(
    private val http: OkHttpClient,
    baseUrl: String = "https://api.telegram.org",
) {
    private val base = baseUrl.trimEnd('/')
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val sendOnceHttp = ChannelHttp.sendOnceClient(http)

    suspend fun getMe(botToken: String): TelegramBotInfo = withContext(Dispatchers.IO) {
        val token = sanitizeToken(botToken)
        val req = Request.Builder().url("$base/bot$token/getMe").get().build()
        val result = callApi(readOnly = true, req = req, token = token)
        json.decodeFromJsonElement(TelegramBotInfo.serializer(), result)
    }

    suspend fun deleteWebhook(botToken: String) = withContext(Dispatchers.IO) {
        val token = sanitizeToken(botToken)
        val payload = buildJsonObject { put("drop_pending_updates", false) }.toString()
        val req = Request.Builder()
            .url("$base/bot$token/deleteWebhook")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        callApi(readOnly = false, req = req, token = token)
    }

    suspend fun getUpdatesCancellable(
        botToken: String,
        offset: Long,
        timeoutSeconds: Int = DEFAULT_POLL_TIMEOUT_SEC,
    ): List<TelegramUpdate> = withContext(Dispatchers.IO) {
        val token = sanitizeToken(botToken)
        val payload = buildJsonObject {
            put("offset", offset)
            put("limit", MAX_UPDATE_PAGE_SIZE)
            put("timeout", timeoutSeconds)
            put("allowed_updates", buildJsonArray { add(JsonPrimitive("message")) })
        }.toString()
        val req = Request.Builder()
            .url("$base/bot$token/getUpdates")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val result = callApi(readOnly = true, req = req, token = token)
        val arr = result as? JsonArray ?: throw TelegramHttpException(200)
        // An unreadable one keeps its number, or the caller would ask for it again for ever.
        arr.mapNotNull { el ->
            runCatching { json.decodeFromJsonElement(TelegramUpdate.serializer(), el) }.getOrNull()
                ?: ((el as? JsonObject)?.get("update_id") as? JsonPrimitive)?.longOrNull?.let { TelegramUpdate(it) }
        }
    }

    suspend fun sendMessage(
        botToken: String,
        chatId: Long,
        text: String,
    ): Long? = withContext(Dispatchers.IO) {
        val token = sanitizeToken(botToken)
        val parts = ChannelText.prepare(text, ChannelMarkup.Plain, MAX_MESSAGE_CHARS)
        if (parts.isEmpty()) return@withContext null
        var firstId: Long? = null
        for ((index, part) in parts.withIndex()) {
            val payload = buildJsonObject {
                put("chat_id", chatId)
                put("text", part)
            }.toString()
            val req = Request.Builder()
                .url("$base/bot$token/sendMessage")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            val result = ChannelHttp.sendPart(index, parts.size) { callApi(readOnly = false, req = req, token = token) }
            if (index == 0) {
                firstId = runCatching { result.jsonObject["message_id"]?.jsonPrimitive?.longOrNull }.getOrNull()
            }
        }
        firstId
    }

    suspend fun deleteMessage(
        botToken: String,
        chatId: Long,
        messageId: Long,
    ) = withContext(Dispatchers.IO) {
        val token = sanitizeToken(botToken)
        val payload = buildJsonObject {
            put("chat_id", chatId)
            put("message_id", messageId)
        }.toString()
        val req = Request.Builder()
            .url("$base/bot$token/deleteMessage")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        callApi(readOnly = false, req = req, token = token)
    }

    suspend fun sendChatAction(
        botToken: String,
        chatId: Long,
        action: String = "typing",
    ) = withContext(Dispatchers.IO) {
        val token = sanitizeToken(botToken)
        val payload = buildJsonObject {
            put("chat_id", chatId)
            put("action", action)
        }.toString()
        val req = Request.Builder()
            .url("$base/bot$token/sendChatAction")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        callApi(readOnly = false, req = req, token = token)
    }

    suspend fun sendPhoto(
        botToken: String,
        chatId: Long,
        bytes: ByteArray,
        filename: String,
        caption: String? = null,
    ) = withContext(Dispatchers.IO) {
        val token = sanitizeToken(botToken)
        val safeName = filename.trim().ifEmpty { "image.jpg" }
        val bodyBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", chatId.toString())
            .addFormDataPart("photo", safeName, bytes.toRequestBody(ChannelHttp.imageContentType(safeName).toMediaType()))
        if (!caption.isNullOrBlank()) {
            val plain = ChannelText.format(caption, ChannelMarkup.Plain).take(MAX_CAPTION_CHARS)
            if (plain.isNotBlank()) bodyBuilder.addFormDataPart("caption", plain)
        }
        val req = Request.Builder()
            .url("$base/bot$token/sendPhoto")
            .post(bodyBuilder.build())
            .build()
        callApi(readOnly = false, req = req, token = token)
    }

    suspend fun downloadFile(
        botToken: String,
        fileId: String,
        maxBytes: Long = MAX_DOWNLOAD_BYTES,
    ): ByteArray = withContext(Dispatchers.IO) {
        val token = sanitizeToken(botToken)
        val infoPayload = buildJsonObject { put("file_id", fileId) }.toString()
        val infoReq = Request.Builder()
            .url("$base/bot$token/getFile")
            .post(infoPayload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val infoResult = callApi(readOnly = true, req = infoReq, token = token)
        val info = json.decodeFromJsonElement(TelegramFileInfo.serializer(), infoResult)
        if (info.fileSize != null && info.fileSize > maxBytes) {
            throw IOException("Telegram file exceeds max size (${info.fileSize} > $maxBytes bytes)")
        }
        val filePath = info.filePath?.trimStart('/')?.takeIf { it.isNotBlank() }
            ?: throw IOException("Telegram file_path missing")
        val fileReq = Request.Builder()
            .url("$base/file/bot$token/$filePath")
            .get()
            .build()
        try {
            ChannelHttp.executeRead(http, fileReq) { resp ->
                if (!resp.isSuccessful) throw TelegramHttpException(resp.code)
                ChannelHttp.readBytesLimited(resp, maxBytes, "Telegram file")
            }
        } catch (e: TelegramHttpException) {
            throw e
        } catch (e: IOException) {
            throw IOException(ChannelHttp.safeNetworkMessage(e, fileReq.url.toString(), token), e)
        }
    }

    private suspend fun callApi(
        readOnly: Boolean,
        req: Request,
        token: String,
    ): JsonElement {
        var attempt = 0
        while (true) {
            val pair = try {
                val client = if (readOnly) http else sendOnceHttp
                val exec: suspend (OkHttpClient, Request, Int?, (Response) -> Pair<Int, String>) -> Pair<Int, String> =
                    if (readOnly) ChannelHttp::executeRead else ChannelHttp::executeSendOnce
                exec(client, req, null) { resp ->
                    resp.code to (resp.body?.string().orEmpty())
                }
            } catch (e: IOException) {
                throw IOException(ChannelHttp.safeNetworkMessage(e, req.url.toString(), token), e)
            }
            val code = pair.first
            val rawBody = pair.second
            val parsed = runCatching { json.parseToJsonElement(rawBody).jsonObject }.getOrNull()

            if (code == 429 && attempt == 0) {
                attempt++
                val retryAfterSec = parsed?.objectOrNull("parameters")?.get("retry_after")?.jsonPrimitive?.intOrNull
                val waitMs = if (retryAfterSec != null) {
                    (retryAfterSec.toLong() * 1000L).coerceIn(1_000L, 15_000L)
                } else {
                    2_000L
                }
                delay(waitMs)
                continue
            }

            if (parsed == null) {
                // Unreadable 200 or non-JSON HTTP error is Uncertain (no ChannelRejection marker).
                throw TelegramHttpException(code)
            }

            val ok = parsed["ok"]?.jsonPrimitive?.booleanOrNull == true
            if (!ok) {
                val errCode = parsed["error_code"]?.jsonPrimitive?.intOrNull ?: code
                val desc = ChannelHttp.scrubToken(parsed["description"]?.jsonPrimitive?.contentOrNull ?: "Telegram API error", token)
                val retryAfterSec = parsed.objectOrNull("parameters")?.get("retry_after")?.jsonPrimitive?.intOrNull
                throw TelegramApiException(errCode, desc, retryAfterSec)
            }
            if (code !in 200..299) {
                throw TelegramHttpException(code)
            }
            return parsed["result"] ?: buildJsonObject {}
        }
    }

    companion object {
        const val MAX_MESSAGE_CHARS = 4096
        const val MAX_CAPTION_CHARS = 1024
        const val MAX_DOWNLOAD_BYTES = 20L * 1024L * 1024L
        const val DEFAULT_POLL_TIMEOUT_SEC = 30
        const val MAX_UPDATE_PAGE_SIZE = 100

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val BOT_PREFIX_WITH_DIGIT = Regex("^bot(?=\\d)", RegexOption.IGNORE_CASE)
        private val TOKEN_FORMAT = Regex("^\\d{5,16}:[A-Za-z0-9_-]{20,}$")

        fun sanitizeToken(raw: String): String =
            raw.trim().trim('"', '\'').trim().replaceFirst(BOT_PREFIX_WITH_DIGIT, "")

        fun isValidTokenFormat(raw: String): Boolean =
            TOKEN_FORMAT.matches(sanitizeToken(raw))
    }
}
