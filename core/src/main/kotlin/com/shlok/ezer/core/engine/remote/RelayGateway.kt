package com.shlok.ezer.core.engine.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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

    private suspend fun exchange(req: Request, allowUnauthorizedAsOk: Boolean): String = withContext(Dispatchers.IO) {
        http.newCall(req).execute().use { resp ->
            when (resp.code) {
                200, 201, 204 -> {
                    val bytes = readCapped(resp)
                    bytes.toString(Charsets.UTF_8)
                }
                401, 403 -> {
                    if (allowUnauthorizedAsOk && resp.code == 401) {
                        ""
                    } else {
                        val err = gatewayError(resp)
                        throw Failure(
                            unauthorized = err == REJECTED_PAIRING_CODE || (err == null && resp.code == 401),
                            rateLimited = err == ACCESS_DENIED,
                        )
                    }
                }
                429 -> throw Failure(rateLimited = true)
                else -> throw Failure()
            }
        }
    }

    private fun readCapped(resp: okhttp3.Response): ByteArray {
        val body = resp.body ?: return ByteArray(0)
        val stream = body.byteStream()
        val buf = ByteArray(4096)
        val out = java.io.ByteArrayOutputStream()
        while (true) {
            val r = stream.read(buf)
            if (r == -1) break
            if (out.size() + r > MAX_RESPONSE_BYTES) throw Failure()
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }

    companion object {
        private fun gatewayError(resp: okhttp3.Response): String? {
            val text = runCatching { resp.peekBody(MAX_RESPONSE_BYTES.toLong()).string() }.getOrNull() ?: return null
            return runCatching {
                (json.parseToJsonElement(text) as? kotlinx.serialization.json.JsonObject)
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
