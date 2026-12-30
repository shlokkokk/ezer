package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.engine.net.awaitBody
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

class RelayPairing(val gateway: String, val deviceToken: String)

@Serializable
internal data class PairRequest(val code: String)

@Serializable
internal data class PairResponse(val deviceToken: String, val mcpUrl: String)

class RelayGateway(
    val url: HttpUrl,
    private val http: OkHttpClient = http(),
) {
    class Failure(
        val unauthorized: Boolean = false,
        val rateLimited: Boolean = false,
    ) : IOException(
        when {
            unauthorized -> "invalid_pairing_code"
            rateLimited -> "rate_limited"
            else -> "relay_request_failed"
        },
    )

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun pair(code: String): RelayPairing {
        val trimmed = code.trim()
        if (trimmed.length !in MIN_CODE..MAX_CODE) throw Failure(unauthorized = true)
        val payload = json.encodeToString(PairRequest(trimmed)).toRequestBody(JSON_MEDIA)
        val req = Request.Builder()
            .url(url.newBuilder().addPathSegments("pair").build())
            .post(payload)
            .build()
        val body = exchange(req, allowUnauthorizedAsOk = false)
        val parsed = try {
            json.decodeFromString<PairResponse>(body)
        } catch (_: Exception) {
            throw Failure()
        }
        val expectedMcp = url.toString().removeSuffix("/") + "/mcp"
        if (!DEVICE_TOKEN_RE.matches(parsed.deviceToken) || parsed.mcpUrl != expectedMcp) {
            throw Failure()
        }
        return RelayPairing(url.toString(), parsed.deviceToken)
    }

    suspend fun unpair(deviceToken: String) {
        val req = Request.Builder()
            .url(url.newBuilder().encodedPath("/device").build())
            .header("Authorization", "Bearer $deviceToken")
            .delete()
            .build()
        exchange(req, allowUnauthorizedAsOk = true)
    }

    private suspend fun exchange(req: Request, allowUnauthorizedAsOk: Boolean): String = try {
        http.newCall(req).awaitBody { read(it, allowUnauthorizedAsOk) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Failure) {
        throw e
    } catch (_: Exception) {
        throw Failure()
    }

    private fun read(resp: Response, allowUnauthorizedAsOk: Boolean): String {
        if (resp.isSuccessful) {
            val source = resp.body?.source() ?: return ""
            if (source.request(MAX_RESPONSE_BYTES + 1L)) throw Failure()
            return source.readUtf8()
        }
        if (resp.code == 401 && allowUnauthorizedAsOk) return ""
        // Only the gateway's own word says that the code was wrong: anything on the way can answer 401.
        val error = if (resp.code == 401 || resp.code == 403) gatewayError(resp) else null
        throw Failure(unauthorized = error == REJECTED_PAIRING_CODE, rateLimited = error == ACCESS_DENIED || resp.code == 429)
    }

    companion object {
        private fun gatewayError(resp: Response): String? {
            val text = runCatching { resp.peekBody(MAX_RESPONSE_BYTES.toLong()).string() }.getOrNull() ?: return null
            return runCatching {
                (Json.parseToJsonElement(text) as? kotlinx.serialization.json.JsonObject)
                    ?.get("error")
                    ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
            }.getOrNull()
        }

        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private const val REJECTED_PAIRING_CODE = "invalid_pairing_code"
        private const val ACCESS_DENIED = "access_denied"
        private val DEVICE_TOKEN_RE = Regex("^[A-Za-z0-9_-]{43}$")
        private const val MIN_CODE = 8
        private const val MAX_CODE = 64
        private const val MAX_RESPONSE_BYTES = 16_384
        private const val CALL_TIMEOUT_S = 20L

        fun parse(raw: String, allowLoopbackHttp: Boolean = false): HttpUrl {
            val url = raw.trim().toHttpUrlOrNull()
                ?: throw IllegalArgumentException("Invalid gateway URL")
            if (url.username.isNotEmpty() || url.password.isNotEmpty() ||
                url.query != null || url.fragment != null || url.encodedPath != "/"
            ) {
                throw IllegalArgumentException("Gateway URL must be a bare origin")
            }
            val scheme = url.scheme.lowercase()
            val host = url.host.lowercase()
            val ok = when (scheme) {
                "https" -> true
                "http" -> allowLoopbackHttp && (host == "127.0.0.1" || host == "::1" || host == "[::1]")
                else -> false
            }
            if (!ok) throw IllegalArgumentException("Gateway URL must use HTTPS")
            return url
        }

        fun http(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .callTimeout(CALL_TIMEOUT_S, TimeUnit.SECONDS)
            .build()
    }
}
