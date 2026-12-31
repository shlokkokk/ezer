package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.KeyRedirects
import com.shlok.ezer.core.model.ModelError
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException

/**
 * Requests that are no chat: pictures, videos, speech, lists. A POST goes out once at most, because it may cost money. Every request has a
 * largest time and every answer a largest size.
 */
internal class MediaLine(
    client: OkHttpClient,
    private val headers: Map<String, String>,
    private val errors: ServiceErrors,
    private val outside: Outside,
    private val login: Request.Builder.(key: String) -> Unit = { checkedHeader("Authorization", "Bearer $it") },
) {
    /** A key and the headers of the user stay with the host they are for. */
    private val http = KeyRedirects.addTo(client)

    /** What to ask for. No [body] means GET. */
    class Ask(
        val url: HttpUrl, val body: RequestBody? = null, val extra: Map<String, String> = emptyMap(), val maxBytes: Long = SMALL, val timeoutSec: Int = SHORT_SEC,
        val method: String? = null,
    )

    /** One request with [key]. A refusal is thrown as the error it means, a lost answer as [ModelError.Network]. */
    suspend fun <T> send(ask: Ask, key: String?, refused: (Refused) -> Exception = { it.error }, read: (Response, secrets: List<String>) -> T): T {
        val request = Request.Builder().url(ask.url)
        for ((name, value) in headers + ask.extra) request.checkedHeader(name, value)
        if (!key.isNullOrEmpty()) request.login(key)
        request.method(ask.method ?: if (ask.body == null) "GET" else "POST", ask.body)
        val secrets = (headers.values + key.orEmpty()).filter { it.length >= MIN_SECRET }
        return http.exchange(request.build(), ask.timeoutSec) { response ->
            if (!response.isSuccessful) throw refused(refusal(response, secrets))
            read(response, secrets)
        }
    }

    /** The answer as it came, or null when it is no JSON object or too large. */
    suspend fun root(ask: Ask, key: String?): JsonObject? = send(ask, key) { response, _ -> response.rootUpTo(ask.maxBytes) }

    suspend fun json(ask: Ask, key: String?): JsonObject = send(ask, key) { response, secrets ->
        val root = response.rootUpTo(ask.maxBytes) ?: throw ModelError.BadResponse("The answer is not valid JSON or too large")
        errors.inside(root["error"], inStream = false, secrets)?.let { throw it }
        root
    }

    /** One GET without the key. */
    suspend fun <T> open(url: HttpUrl, extra: Map<String, String>, timeoutSec: Int, read: (Response) -> T): T =
        http.exchange(Request.Builder().url(url).apply { for ((name, value) in extra) header(name, value) }.build(), timeoutSec, read)

    /**
     * Loads a finished file. The link says who may have it, so neither the key nor other headers go there. Loading costs nothing, so what
     * passes by itself is tried again.
     */
    suspend fun download(link: String, maxBytes: Long, timeoutSec: Int): ByteArray {
        val url = link.toHttpUrlOrNull() ?: throw ModelError.BadResponse("The link to the file is not valid")
        return again { http.exchange(Request.Builder().url(url).build(), timeoutSec) { if (it.isSuccessful) it.readUpTo(maxBytes) else throw ModelError.Server(it.code) } }
    }

    /** Runs [load] up to [TRIES] times while the errors are such that pass. Only for what may be repeated. */
    suspend fun <T> again(load: suspend () -> T): T {
        for (wait in WAITS) {
            try { return load() } catch (e: ModelError) { if (!ModelErrors.transient(e)) throw e }
            delay(wait)
        }
        return load()
    }

    private fun refusal(response: Response, secrets: List<String>): Refused {
        val text = ErrorText.of(startOf(response), secrets)
        return Refused(response.code, text, errors.of(response.code, WaitTime.of(response.header("Retry-After"), text.words, outside.nowMs()), text))
    }

    companion object {
        /** Enough for any answer without files. */
        const val SMALL = 4L * 1024 * 1024
        private const val SHORT_SEC = 60
        const val MIN_SECRET = 8
        private const val MAX_ERROR = 64 * 1024L
        private val WAITS = listOf(1_000L, 4_000L)
        private val JSON = "application/json; charset=utf-8".toMediaType()

        /** The beginning of a refusal, as far as it came. */
        fun startOf(response: Response): String = try {
            response.body!!.source().let { it.request(MAX_ERROR); it.buffer.readUtf8(minOf(it.buffer.size, MAX_ERROR)) }
        } catch (e: IOException) { "" }

        fun body(json: JsonObject): RequestBody = json.toString().toByteArray().toRequestBody(JSON)

        fun url(text: String): HttpUrl = text.trim().toHttpUrlOrNull() ?: throw ModelError.BadResponse("Invalid endpoint URL")
    }
}
