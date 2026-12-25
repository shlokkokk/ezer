package com.shlok.ezer.core.engine.channels

import com.shlok.ezer.core.run.ChannelMarkup
import com.shlok.ezer.core.run.ChannelText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URI

/**
 * Pure JVM Slack Web API client.
 * Fixes F1 (send-once mutations), strict download host allowlist (never leaks bot token),
 * and rejects HTML responses returned with 200 on private file downloads.
 */
class SlackApi(
    private val http: OkHttpClient,
    baseUrl: String = DEFAULT_BASE_URL,
) {
    private val base = baseUrl.trimEnd('/')
    private val baseHost = runCatching { URI(base).host?.lowercase() }.getOrNull()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val sendOnceHttp = ChannelHttp.sendOnceClient(http)

    suspend fun authTest(rawBotToken: String): SlackBotIdentity = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawBotToken)
        val req = authRequest("$base/auth.test", token)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        val obj = callJson(readOnly = true, req = req, token = token)
        json.decodeFromJsonElement(SlackBotIdentity.serializer(), obj)
    }

    suspend fun openSocketConnection(rawAppToken: String): String = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawAppToken)
        val req = authRequest("$base/apps.connections.open", token)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        val obj = callJson(readOnly = true, req = req, token = token)
        obj["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw IOException("Slack socket URL missing")
    }

    suspend fun postMessage(
        rawBotToken: String,
        channelId: String,
        text: String,
        threadTs: String? = null,
    ): String? = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawBotToken)
        val parts = ChannelText.prepare(text, ChannelMarkup.SlackMrkdwn, MAX_MESSAGE_CHARS).ifEmpty { listOf(" ") }
        var firstTs: String? = null
        for ((index, part) in parts.withIndex()) {
            val payload = buildJsonObject {
                put("channel", channelId)
                put("text", part)
                if (!threadTs.isNullOrBlank()) put("thread_ts", threadTs)
            }.toString()
            val req = authRequest("$base/chat.postMessage", token)
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            val obj = callJson(readOnly = false, req = req, token = token)
            if (index == 0) {
                firstTs = obj["ts"]?.jsonPrimitive?.contentOrNull
            }
        }
        firstTs
    }

    suspend fun historyAfter(
        rawBotToken: String,
        channelId: String,
        oldestTs: String,
        limit: Int = 100,
    ): List<SlackMessage> = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawBotToken)
        val pageSize = limit.coerceIn(1, 200)
        var cursor: String? = null
        val collected = LinkedHashMap<String, SlackMessage>()
        while (true) {
            val url = buildString {
                append("$base/conversations.history?channel=$channelId&oldest=$oldestTs&limit=$pageSize&inclusive=false")
                if (!cursor.isNullOrBlank()) append("&cursor=$cursor")
            }
            val req = authRequest(url, token).get().build()
            val obj = callJson(readOnly = true, req = req, token = token)
            val msgs = obj["messages"] as? JsonArray ?: break
            var added = 0
            for (el in msgs) {
                val mObj = el as? JsonObject ?: continue
                val parsed = parseHistoryMessage(mObj, channelId) ?: continue
                if (!slackTsAfter(parsed.ts, oldestTs)) continue
                if (collected.putIfAbsent(parsed.eventId, parsed) == null) added++
            }
            val nextCursor = obj["response_metadata"]?.jsonObject?.get("next_cursor")?.jsonPrimitive?.contentOrNull
            val hasMore = obj["has_more"]?.jsonPrimitive?.booleanOrNull == true
            if (!hasMore || nextCursor.isNullOrBlank() || nextCursor == cursor || added == 0) break
            cursor = nextCursor
        }
        collected.values.sortedWith { a, b ->
            val cmp = a.ts.trim().toBigDecimalOrNull()?.compareTo(b.ts.trim().toBigDecimalOrNull() ?: java.math.BigDecimal.ZERO)
                ?: a.ts.compareTo(b.ts)
            if (cmp != 0) cmp else a.eventId.compareTo(b.eventId)
        }
    }

    suspend fun deleteMessage(
        rawBotToken: String,
        channelId: String,
        ts: String,
    ) = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawBotToken)
        val payload = buildJsonObject {
            put("channel", channelId)
            put("ts", ts)
        }.toString()
        val req = authRequest("$base/chat.delete", token)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        callJson(readOnly = false, req = req, token = token)
    }

    suspend fun uploadImage(
        rawBotToken: String,
        channelId: String,
        bytes: ByteArray,
        fileName: String,
        caption: String = "",
        threadTs: String? = null,
    ) = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawBotToken)
        val safeName = fileName.trim().ifEmpty { "image.jpg" }
        val getUrlForm = FormBody.Builder()
            .add("filename", safeName)
            .add("length", bytes.size.toString())
            .build()
        val getUrlReq = authRequest("$base/files.getUploadURLExternal", token)
            .post(getUrlForm)
            .build()
        val urlObj = callJson(readOnly = true, req = getUrlReq, token = token)
        val uploadUrl = urlObj["upload_url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw IOException("Slack upload_url missing")
        val fileId = urlObj["file_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw IOException("Slack file_id missing")

        // Upload bytes without the bot token.
        val putReq = Request.Builder()
            .url(uploadUrl)
            .post(bytes.toRequestBody(ChannelHttp.imageContentType(safeName).toMediaType()))
            .build()
        ChannelHttp.executeSendOnce(sendOnceHttp, putReq) { resp ->
            if (!resp.isSuccessful) throw IOException("Slack file upload HTTP ${resp.code}")
        }

        val completePayload = buildJsonObject {
            put(
                "files",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("id", fileId)
                            put("title", safeName)
                        },
                    )
                },
            )
            put("channel_id", channelId)
            if (!threadTs.isNullOrBlank()) put("thread_ts", threadTs)
            if (caption.isNotBlank()) put("initial_comment", caption.take(MAX_MESSAGE_CHARS))
        }.toString()
        val completeReq = authRequest("$base/files.completeUploadExternal", token)
            .post(completePayload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        callJson(readOnly = false, req = completeReq, token = token)
    }

    suspend fun downloadPrivateFile(
        rawBotToken: String,
        url: String,
        maxBytes: Long = MAX_DOWNLOAD_BYTES,
    ): ByteArray = withContext(Dispatchers.IO) {
        if (!isAllowedDownloadUrl(url)) {
            throw IOException("Refusing Slack download from disallowed host: ${ChannelHttp.hostOnly(url)}")
        }
        val token = sanitizeToken(rawBotToken)
        val req = authRequest(url, token).get().build()
        ChannelHttp.executeRead(http, req) { resp ->
            if (!resp.isSuccessful) throw IOException("Slack file download HTTP ${resp.code}")
            val contentType = resp.header("Content-Type")?.lowercase().orEmpty()
            if (contentType.startsWith("text/html")) {
                throw IOException("Slack returned HTML instead of a file (check files:read scope)")
            }
            ChannelHttp.readBytesLimited(resp, maxBytes, "Slack file")
        }
    }

    internal fun isAllowedDownloadUrl(rawUrl: String): Boolean {
        val parsed = rawUrl.toHttpUrlOrNull() ?: return false
        val host = parsed.host.lowercase()
        val scheme = parsed.scheme.lowercase()
        if (baseHost != null && host == baseHost) {
            return scheme == "https" || scheme == "http"
        }
        if (scheme != "https") return false
        return host == "slack.com" || host.endsWith(".slack.com")
    }

    private suspend fun callJson(readOnly: Boolean, req: Request, token: String): JsonObject {
        var attempt = 0
        while (true) {
            val pair = try {
                val client = if (readOnly) http else sendOnceHttp
                val exec: suspend (OkHttpClient, Request, Int?, (Response) -> Pair<Int, Pair<String?, String>>) -> Pair<Int, Pair<String?, String>> =
                    if (readOnly) ChannelHttp::executeRead else ChannelHttp::executeSendOnce
                exec(client, req, null) { resp ->
                    resp.code to (resp.header("Retry-After") to resp.body?.string().orEmpty())
                }
            } catch (e: IOException) {
                throw IOException(ChannelHttp.safeNetworkMessage(e, req.url.toString(), token), e)
            }
            val code = pair.first
            val retryAfter = pair.second.first
            val body = pair.second.second
            if (code == 429 && attempt == 0) {
                attempt++
                val sec = retryAfter?.trim()?.toLongOrNull() ?: 2L
                delay((sec * 1000L).coerceIn(1_000L, 15_000L))
                continue
            }
            if (code == 401) {
                throw SlackAuthException("invalid_auth", "Slack authentication failed (HTTP 401)")
            }
            if (code !in 200..299) {
                throw IOException("Slack HTTP $code")
            }
            val obj = try {
                json.parseToJsonElement(body).jsonObject
            } catch (e: Exception) {
                throw SlackApiException("invalid_json", "Slack returned unreadable JSON")
            }
            val ok = obj["ok"]?.jsonPrimitive?.booleanOrNull == true
            if (!ok) {
                val err = obj["error"]?.jsonPrimitive?.contentOrNull ?: "unknown_error"
                if (err in AUTH_ERRORS) {
                    throw SlackAuthException(err, "Slack auth error: $err")
                }
                throw SlackApiException(err, "Slack API error: $err")
            }
            return obj
        }
    }

    private fun parseHistoryMessage(mObj: JsonObject, channelId: String): SlackMessage? {
        val subtype = mObj["subtype"]?.jsonPrimitive?.contentOrNull
        if (subtype != null && subtype != "file_share") return null
        if (!mObj["bot_id"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()) return null
        val userId = mObj["user"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val ts = mObj["ts"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val eventId = mObj["client_msg_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "$channelId:$ts"
        val files = (mObj["files"] as? JsonArray)?.mapNotNull { el ->
            runCatching { json.decodeFromJsonElement(SlackFile.serializer(), el) }.getOrNull()
        }.orEmpty()
        return SlackMessage(
            eventId = eventId,
            channelId = channelId,
            channelType = "im",
            userId = userId,
            teamId = mObj["team"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            text = mObj["text"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            ts = ts,
            threadTs = mObj["thread_ts"]?.jsonPrimitive?.contentOrNull,
            files = files,
        )
    }

    private fun authRequest(url: String, token: String): Request.Builder =
        Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")

    companion object {
        const val DEFAULT_BASE_URL = "https://slack.com/api"
        const val APPS_PORTAL_URL = "https://api.slack.com/apps"
        const val MAX_MESSAGE_CHARS = 3900
        const val MAX_DOWNLOAD_BYTES = 20L * 1024L * 1024L

        val AUTH_ERRORS: Set<String> = setOf(
            "invalid_auth",
            "not_authed",
            "token_revoked",
            "token_expired",
            "account_inactive",
            "team_disabled",
        )

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun sanitizeToken(raw: String): String {
            var s = raw.trim().trim('"', '\'').trim()
            if (s.startsWith("Bearer ", ignoreCase = true)) {
                s = s.substring(7).trim()
            }
            return s
        }

        fun isValidBotTokenFormat(raw: String): Boolean {
            val s = sanitizeToken(raw)
            return s.startsWith("xoxb-") && s.length >= 20 && s.none { it.isWhitespace() }
        }

        fun isValidAppTokenFormat(raw: String): Boolean {
            val s = sanitizeToken(raw)
            return s.startsWith("xapp-") && s.length >= 20 && s.none { it.isWhitespace() }
        }

        fun dmDeepLink(teamId: String, botUserId: String): String =
            "slack://user?team=$teamId&id=$botUserId"

        fun appManifestJson(): String = buildJsonObject {
            put(
                "display_information",
                buildJsonObject {
                    put("name", "Ezer")
                },
            )
            put(
                "oauth_config",
                buildJsonObject {
                    put(
                        "scopes",
                        buildJsonObject {
                            put(
                                "bot",
                                buildJsonArray {
                                    add(kotlinx.serialization.json.JsonPrimitive("app_mentions:read"))
                                    add(kotlinx.serialization.json.JsonPrimitive("chat:write"))
                                    add(kotlinx.serialization.json.JsonPrimitive("im:history"))
                                    add(kotlinx.serialization.json.JsonPrimitive("files:read"))
                                    add(kotlinx.serialization.json.JsonPrimitive("files:write"))
                                },
                            )
                        },
                    )
                },
            )
            put(
                "settings",
                buildJsonObject {
                    put(
                        "event_subscriptions",
                        buildJsonObject {
                            put(
                                "bot_events",
                                buildJsonArray {
                                    add(kotlinx.serialization.json.JsonPrimitive("app_mention"))
                                    add(kotlinx.serialization.json.JsonPrimitive("message.im"))
                                },
                            )
                        },
                    )
                    put("socket_mode_enabled", true)
                },
            )
        }.toString()
    }
}
