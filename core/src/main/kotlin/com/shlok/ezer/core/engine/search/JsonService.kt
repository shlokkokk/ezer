package com.shlok.ezer.core.engine.search

import com.shlok.ezer.core.engine.net.KeyRedirects
import com.shlok.ezer.core.engine.net.awaitBody
import com.shlok.ezer.core.engine.net.jsonObjectOrNull
import com.shlok.ezer.core.engine.net.newCallSentOnce
import com.shlok.ezer.core.engine.model.ServiceCalls
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.IOException

/** What a service answered. [body] is null when it was too large. */
internal class Reply(val status: Int, val headers: Headers, val body: String?) {
    val ok: Boolean get() = status in 200..299
    val json: JsonObject? get() = body?.let(JSON::jsonObjectOrNull)

    private companion object {
        val JSON = Json { ignoreUnknownKeys = true }
    }
}

/** Sends one request to a JSON service and reads a bounded answer within [timeoutSec]. */
internal class JsonService(client: OkHttpClient, private val timeoutSec: Int) {
    val client: OkHttpClient = KeyRedirects.addTo(client)

    suspend fun send(request: Request): Reply = client.newCallSentOnce(request).awaitBody(timeoutSec) { answer ->
        Reply(answer.code, answer.headers, if (answer.isSuccessful) answer.body?.textUpTo(MAX_CHARS) else answer.startOfError())
    }

    /** Null when there is more than [max]. Stops reading right there. */
    private fun ResponseBody.textUpTo(max: Int): String? = charStream().use { reader ->
        val text = StringBuilder()
        val part = CharArray(8_192)
        while (true) {
            val n = reader.read(part)
            if (n < 0) return text.toString()
            if (text.length + n > max) return null
            text.append(part, 0, n)
        }
        @Suppress("UNREACHABLE_CODE") null
    }

    /** The status is what counts, so a broken or endless error page does not hide it. */
    private fun Response.startOfError(): String = try {
        body?.source()?.run {
            request(MAX_ERROR_BYTES)
            buffer.readUtf8(minOf(buffer.size, MAX_ERROR_BYTES))
        }.orEmpty()
    } catch (e: IOException) {
        ""
    }

    companion object {
        const val MAX_CHARS = 1_000_000
        private const val MAX_ERROR_BYTES = 16_384L
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        const val USER_AGENT = "Ezer (+https://github.com/shlokkokk/Ezer)"

        fun get(url: HttpUrl): Request.Builder =
            Request.Builder().url(url).header("Accept", "application/json").header("User-Agent", USER_AGENT)

        fun post(url: HttpUrl, body: JsonObject): Request.Builder = get(url).post(body.toString().toByteArray().toRequestBody(JSON_TYPE))
    }
}

/** Sets a key header. Nothing is sent without a usable key. */
internal fun Request.Builder.key(name: String, key: String, prefix: String = ""): Request.Builder {
    val text = key.trim()
    // A line break counts as unusable, which is just what a missing key is.
    return ServiceCalls.header(this, name, if (text.isEmpty()) "\n" else prefix + text)
}

internal fun Request.Builder.bearer(key: String): Request.Builder = key("Authorization", key, "Bearer ")
