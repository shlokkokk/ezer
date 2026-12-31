package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelError
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** For parts that talk to a model service in a way of their own: the same errors and the same care with keys as everywhere else. */
object ServiceCalls {
    /** What a refusal means. */
    fun errorOf(status: Int, retryAfter: String?, body: String, model: String, nowMs: Long = System.currentTimeMillis()): ModelError =
        ErrorText.of(body).let { text -> ServiceErrors(model).of(status, WaitTime.of(retryAfter, text.words, nowMs), text) }

    /** How long the service wants to be left alone, from the header or from its words. */
    fun waitMsOf(retryAfter: String?, body: String, nowMs: Long = System.currentTimeMillis()): Long? = WaitTime.of(retryAfter, body, nowMs)

    /** Sets a header, or [ModelError.IllegalHeader] when the value holds what no header may. */
    fun header(request: Request.Builder, name: String, value: String): Request.Builder = request.checkedHeader(name, value)

    /** Sends [request] once and gives the JSON object of the answer. [secrets] never get into the words of an error. */
    suspend fun json(http: OkHttpClient, request: Request, model: String, timeoutSec: Int, secrets: List<String> = emptyList()): JsonObject =
        http.exchange(request, timeoutSec) { response ->
            if (!response.isSuccessful) throw refusal(response, model, secrets)
            response.rootUpTo(MediaLine.SMALL) ?: throw ModelError.BadResponse("The answer is not valid JSON or too large")
        }

    private fun refusal(response: Response, model: String, secrets: List<String>): ModelError {
        val text = ErrorText.of(MediaLine.startOf(response), secrets.filter { it.length >= MediaLine.MIN_SECRET })
        return ServiceErrors(model).of(response.code, WaitTime.of(response.header("Retry-After"), text.words, System.currentTimeMillis()), text)
    }
}
