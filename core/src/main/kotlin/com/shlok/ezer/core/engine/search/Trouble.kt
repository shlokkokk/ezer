package com.shlok.ezer.core.engine.search

import com.shlok.ezer.core.engine.net.NetProxy
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.net.ProxyFailure
import com.shlok.ezer.core.search.WebFetchResult
import com.shlok.ezer.core.search.WebSearchResult
import kotlinx.coroutines.CancellationException
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.io.IOException
import kotlin.math.ceil

/** Why a request gave nothing. [code] is a fixed word for the agent, [message] never holds a key or text from the server. */
internal class Trouble(val code: String, val message: String, val retryAfterSeconds: Long? = null) {
    fun ofSearch() = WebSearchResult.Failure(code, message, retryAfterSeconds)
    fun ofPage() = WebFetchResult.Failure(code, message, retryAfterSeconds)

    companion object {
        fun badKey() = Trouble("authentication_failed", "The service rejected the key.")
        fun unusableKey() = Trouble("authentication_failed", "The key is missing, or the key or a header has unusable characters.")
        fun badAnswer() = Trouble("invalid_response", "The service returned an answer that cannot be read.")
        fun tooLarge() = Trouble("invalid_response", "The search service response is too large.")

        fun ofStatus(status: Int, retryAfterSeconds: Long?): Trouble = when (status) {
            401, 403 -> badKey()
            402 -> Trouble("quota_exhausted", "The quota of the service is used up.")
            407 -> Trouble("offline", PROXY_LOGIN)
            429 -> Trouble("rate_limited", "The service limits the number of requests. Try again later.", retryAfterSeconds)
            else -> Trouble("service_unavailable", "The service failed with HTTP $status.")
        }

        /** Runs [work] and turns everything but a cancel into a result. */
        suspend fun <T> caught(client: OkHttpClient, url: HttpUrl?, result: (Trouble) -> T, work: suspend () -> T): T = try {
            work()
        } catch (e: CancellationException) {
            throw e
        } catch (e: ModelError.IllegalHeader) {
            result(unusableKey())
        } catch (e: IOException) {
            result(Trouble("offline", proxyFault(client, url, e) ?: "The service cannot be reached. Check the network and the proxy."))
        } catch (e: Exception) {
            result(badAnswer())
        } catch (e: StackOverflowError) {
            result(badAnswer())
        }

        fun proxyFault(client: OkHttpClient, url: HttpUrl?, e: IOException): String? =
            when (url?.let { NetProxy.failure(client, it, e) }) {
                ProxyFailure.AuthFailed -> PROXY_LOGIN
                ProxyFailure.Unreachable -> "The network proxy cannot be reached or cannot connect. Check the proxy setting."
                null -> null
            }

        private const val PROXY_LOGIN = "The network proxy rejected the user name or password."
    }
}

/** `Retry-After` in whole seconds, rounded up: a number or a date. */
internal fun Headers.retryAfterSeconds(now: Long = System.currentTimeMillis()): Long? {
    val text = this["Retry-After"]?.trim() ?: return null
    if (NUMBER.matches(text)) return ceil(text.toDouble()).toLong().coerceAtLeast(0)
    return getDate("Retry-After")?.let { ((it.time - now + 999) / 1_000).coerceAtLeast(0) }
}

private val NUMBER = Regex("""-?\d{1,12}(\.\d{1,9})?""")
