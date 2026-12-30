package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.KeyRedirects
import com.shlok.ezer.core.engine.net.NetProxy
import com.shlok.ezer.core.engine.net.awaitBody
import com.shlok.ezer.core.engine.net.newCallSentOnce
import com.shlok.ezer.core.model.KeyLedger
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelProtocol
import com.shlok.ezer.core.model.ModelReply
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** The service said no. [error] is what the caller of the model gets when the adapter cannot help itself. */
internal class Refused(val status: Int, val text: ErrorText, val error: ModelError) : Exception(error) {
    /** A field of the request is the reason. The next request may leave it out. */
    fun names(vararg fields: String): Boolean = (status == 400 || status == 422) && error !is ModelError.ContextTooLong && error !is ModelError.ReasoningEffortRejected &&
        fields.any { Regex("\\b" + Regex.escape(it) + "\\b") in text.words }
}

/** The key a model was made with, and more of them when the user has several. */
internal class Keys(private val fixed: String?, private val more: (() -> String?)? = null, val ledger: KeyLedger? = null) {
    /** Only the start may use the fixed key: when all keys rest, the user gets to see the real answer of the service. */
    fun inOrder(): () -> String? {
        var first = true
        return {
            val next = more?.invoke()?.takeIf { it.isNotEmpty() }
            if (first) (next ?: fixed).also { first = false } else next
        }
    }
}

/** Sends the requests of one adapter and reads the answers. Knows nothing of what is in them. */
internal class ModelLine(
    client: OkHttpClient,
    private val protocol: ModelProtocol,
    private val headers: Map<String, String>,
    private val errors: ServiceErrors,
    private val outside: Outside,
    private val login: Request.Builder.(key: String) -> Unit,
) {
    /** A key and the headers of the user stay with the host they are for. */
    private val http = KeyRedirects.addTo(client)

    suspend fun conversation() = Conversation(currentCoroutineContext()[RequestWatch])

    /** One call of the model. It may need several requests. */
    inner class Conversation(private val watch: RequestWatch?) {
        private var attempts = 0

        suspend fun send(address: String, body: JsonObject, accept: String?, keys: Keys, reader: () -> ReplyReader): ModelReply {
            val url = address.toHttpUrlOrNull() ?: throw ModelError.BadResponse("Invalid endpoint URL")
            val bytes = body.toString().toByteArray()
            var begun = false
            return changingKeys(keys.inOrder(), keys.ledger, mayRetry = { !begun }) { key ->
                val request = Request.Builder().url(url).post(bytes.toRequestBody(JSON))
                for ((name, value) in headers) request.checkedHeader(name, value)
                if (accept != null) request.header("Accept", accept)
                if (!key.isNullOrEmpty()) request.login(key)
                val secrets = (headers.values + key.orEmpty()).filter { it.length >= MIN_SECRET }
                watch?.sending(++attempts, protocol, url.host, body)
                exchange(request.build()) { answer ->
                    watch?.answered(answer.status)
                    if (!answer.ok) throw refusal(answer, secrets)
                    if (!key.isNullOrEmpty()) keys.ledger?.accepted(key)
                    answer.read(reader(), { error, inStream -> errors.inside(error, inStream, secrets)?.let { throw it } }) { begun = true }
                }
            }
        }

        private fun refusal(answer: Answer, secrets: List<String>): Refused {
            val body = answer.errorText()
            watch?.refused(ErrorText.mask(body, secrets))
            val text = ErrorText.of(body, secrets)
            return Refused(answer.status, text, errors.of(answer.status, WaitTime.of(answer.retryAfter, text.words, outside.nowMs()), text))
        }

        private suspend fun <T> exchange(request: Request, read: (Answer) -> T): T {
            fun lost(e: IOException): ModelError = NetProxy.failure(http, request.url, e)?.let { ModelError.Proxy(it, e) } ?: ModelError.Network(e)
            val call = http.newCallSentOnce(request)
            // The result travels as a value: an IOException from the caller's own code is no network failure.
            val result = try {
                call.awaitBody { response ->
                    runCatching { read(Answer(response, Silence(http.readTimeoutMillis * 2L, outside.elapsedMs), watch, call::isCanceled, ::lost)) }
                }
            } catch (e: IOException) {
                throw lost(e)
            }
            return result.getOrThrow()
        }
    }

    companion object {
        const val STREAM = "text/event-stream"
        const val WHOLE = "application/json"
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private const val MIN_SECRET = 8
    }
}
