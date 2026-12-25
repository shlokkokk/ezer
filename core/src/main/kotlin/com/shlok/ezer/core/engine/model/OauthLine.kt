package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.scalar
import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.model.oauth.AccountSignInException
import com.shlok.ezer.core.model.oauth.AccountSignInFailure
import kotlinx.serialization.json.JsonObject
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody

/** What a sign-in service answered. [root] is null when it was no JSON object. */
internal class OauthAnswer(val status: Int, val root: JsonObject?, private val secrets: List<String>) {
    val good get() = status in 200..299

    /** The word for the error, also when the service puts it into an object. */
    val error: String? get() = (root?.scalar("error") ?: root?.obj("error")?.let { it.scalar("code") ?: it.scalar("type") })?.ifBlank { null }?.let(::clean)
    val detail: String? get() = (root?.str("error_description") ?: root?.obj("error")?.str("message"))?.ifBlank { null }?.let(::clean)

    fun has(name: String): String? = root?.scalar(name)?.ifBlank { null }

    /** A service may repeat what it was sent, and an error ends up in logs. */
    private fun clean(text: String) = ErrorText.mask(text, secrets).takeWhole(MAX_TEXT)

    private companion object {
        const val MAX_TEXT = 300
    }
}

/**
 * Requests to a sign-in service. Every one goes out once, because codes and refresh tokens work only once. A redirect is not followed: it
 * would carry them to somebody else.
 */
internal class OauthLine(http: OkHttpClient, private val headers: Map<String, String> = emptyMap()) {
    private val http = http.newBuilder().followRedirects(false).followSslRedirects(false).build()

    /** Fields that are secret never come back in an error. */
    suspend fun form(url: HttpUrl, vararg fields: Pair<String, String>): OauthAnswer {
        val body = FormBody.Builder(Charsets.UTF_8).apply { fields.forEach { (name, value) -> add(name, value) } }.build()
        return send(url, body, fields.filter { it.first in SECRET }.map { it.second })
    }

    suspend fun send(url: HttpUrl, body: RequestBody?, secrets: List<String>, more: Map<String, String> = emptyMap()): OauthAnswer {
        val request = Request.Builder().url(url).apply { for ((name, value) in headers + more) checkedHeader(name, value) }.method(if (body == null) "GET" else "POST", body).build()
        return http.exchange(request, TIME_SEC) { OauthAnswer(it.code, it.rootUpTo(MAX_BYTES), secrets.filter(String::isNotEmpty)) }
    }

    companion object {
        val JSON = mapOf("Accept" to "application/json")
        private const val TIME_SEC = 30
        private const val MAX_BYTES = 1L * 1024 * 1024
        private val SECRET = setOf("code", "code_verifier", "refresh_token", "device_code", "token")
    }
}

/** Only addresses that surely belong to the service. */
object OauthUrls {
    fun check(url: String, allowedHosts: Set<String>): HttpUrl =
        if (allowed(url, allowedHosts)) url.toHttpUrl() else throw AccountSignInException(AccountSignInFailure.BadIssuer, "host")

    /** A name in front of the host only serves to make another host look right. */
    fun allowed(url: String, allowedHosts: Set<String>): Boolean {
        val address = url.toHttpUrlOrNull() ?: return false
        return address.isHttps && address.host in allowedHosts && address.username.isEmpty() && address.password.isEmpty()
    }
}
