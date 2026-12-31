package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.engine.net.awaitBody
import com.shlok.ezer.core.engine.net.newCallSentOnce
import com.shlok.ezer.core.engine.net.scalar
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** The message is one of the fixed `oauth_` codes. It never contains what a login server wrote, apart from its short error code. */
class McpOAuthException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** One try to sign in. [verifier] stays on the phone until the exchange, only its [challenge] goes through the browser. */
data class McpOAuthAttempt(val state: String, val verifier: String, val redirectUri: String) {
    val challenge: String get() = webSafe(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
}

data class McpOAuthServer(
    val authorizationEndpoint: HttpUrl,
    val tokenEndpoint: HttpUrl,
    val registrationEndpoint: HttpUrl?,
    val resource: HttpUrl?,
    val scope: String? = null,
)

data class McpOAuthRegistration(val clientId: String, val clientSecret: String?)

/** Saved as JSON with these names. */
@Serializable
data class McpOAuthTokens(
    val accessToken: String,
    val refreshToken: String? = null,
    val expiresAtMs: Long? = null,
    val clientId: String,
    val clientSecret: String? = null,
    val tokenEndpoint: String,
    val resource: String? = null,
) {
    fun isFresh(nowMs: Long = System.currentTimeMillis()): Boolean = expiresAtMs == null || expiresAtMs - nowMs > SPARE_MS

    internal companion object {
        const val SPARE_MS = 60_000L
    }
}

/** The login at a server that asks for one: finding the login server, registering, and getting and renewing tokens. */
class McpOAuth(http: OkHttpClient, private val now: () -> Long = System::currentTimeMillis) {
    private val web = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
    private val random = SecureRandom()

    suspend fun discover(serverUrl: HttpUrl): McpOAuthServer = McpOAuthDiscovery(web).find(serverUrl)

    suspend fun register(server: McpOAuthServer, redirectUri: String, clientName: String = "Ezer"): McpOAuthRegistration {
        val at = server.registrationEndpoint ?: throw McpOAuthException("oauth_registration_unsupported")
        val wanted = buildJsonObject {
            put("client_name", clientName)
            put("redirect_uris", list(redirectUri))
            put("grant_types", list("authorization_code", "refresh_token"))
            put("response_types", list("code"))
            put("token_endpoint_auth_method", "none")
        }
        val (status, text) = post(at, wanted.toString().toRequestBody(JSON))
        if (status !in 200..299) throw McpOAuthException("oauth_registration_http_$status")
        val given = objectOf(text) ?: throw McpOAuthException("oauth_registration_invalid")
        val id = given.filled("client_id") ?: throw McpOAuthException("oauth_registration_no_client")
        return McpOAuthRegistration(id, given.filled("client_secret"))
    }

    fun newAttempt(redirectUri: String) = McpOAuthAttempt(state = secret(24), verifier = secret(32), redirectUri = redirectUri)

    fun authorizeUrl(server: McpOAuthServer, registration: McpOAuthRegistration, attempt: McpOAuthAttempt, resource: HttpUrl?): String {
        val asked = listOf(
            "response_type" to "code",
            "client_id" to registration.clientId,
            "redirect_uri" to attempt.redirectUri,
            "code_challenge" to attempt.challenge,
            "code_challenge_method" to "S256",
            "state" to attempt.state,
            "resource" to resource?.toString(),
            "scope" to server.scope,
        )
        val url = safe(server.authorizationEndpoint).newBuilder()
        asked.forEach { (name, value) -> if (value != null) url.addQueryParameter(name, value) }
        return url.build().toString()
    }

    suspend fun exchange(
        server: McpOAuthServer, registration: McpOAuthRegistration, code: String, attempt: McpOAuthAttempt, resource: HttpUrl?,
    ): McpOAuthTokens = tokens(
        server.tokenEndpoint, registration, resource?.toString(), refreshToken = null,
        "grant_type" to "authorization_code", "code" to code, "redirect_uri" to attempt.redirectUri, "client_id" to registration.clientId,
        "code_verifier" to attempt.verifier,
    )

    suspend fun refresh(tokens: McpOAuthTokens): McpOAuthTokens {
        val token = tokens.refreshToken?.takeIf { it.isNotBlank() } ?: throw McpOAuthException("oauth_refresh_missing")
        val at = tokens.tokenEndpoint.toHttpUrlOrNull() ?: throw McpOAuthException("oauth_token_endpoint_invalid")
        val client = McpOAuthRegistration(tokens.clientId, tokens.clientSecret)
        return tokens(at, client, tokens.resource, token, "grant_type" to "refresh_token", "refresh_token" to token, "client_id" to client.clientId)
    }

    /** Null when the browser came back with a code. The state is checked first: an answer to somebody else's login proves nothing. */
    fun readCallbackError(params: Map<String, String>, attempt: McpOAuthAttempt): McpOAuthException? = when {
        !belongs(params, attempt) -> McpOAuthException("oauth_state_mismatch")
        !params["code"].isNullOrBlank() -> null
        else -> McpOAuthException("oauth_denied_${params["error"].orEmpty().ifBlank { "no_code" }.take(MAX_CODE)}")
    }

    fun readCode(params: Map<String, String>, attempt: McpOAuthAttempt): String {
        if (!belongs(params, attempt)) throw McpOAuthException("oauth_state_mismatch")
        return params["code"]?.takeIf { it.isNotBlank() } ?: throw McpOAuthException("oauth_no_code")
    }

    private fun belongs(params: Map<String, String>, attempt: McpOAuthAttempt) = params["state"] == attempt.state

    private suspend fun tokens(
        at: HttpUrl, client: McpOAuthRegistration, resource: String?, refreshToken: String?, vararg form: Pair<String, String>,
    ): McpOAuthTokens {
        val fields = form.toList() + listOf("client_secret" to client.clientSecret, "resource" to resource)
        val body = FormBody.Builder().apply { fields.forEach { (name, value) -> if (value != null) add(name, value) } }.build()
        val (status, text) = post(at, body)
        val given = objectOf(text)
        if (status !in 200..299) {
            val error = given?.scalar("error")?.takeIf(ERROR_CODE::matches)
            throw McpOAuthException(listOfNotNull("oauth_token_http_$status", error).joinToString("_"))
        }
        if (given == null) throw McpOAuthException("oauth_token_invalid")
        return McpOAuthTokens(
            accessToken = given.filled("access_token") ?: throw McpOAuthException("oauth_token_missing"),
            refreshToken = given.filled("refresh_token") ?: refreshToken,
            expiresAtMs = (given["expires_in"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 }?.let(::expiry),
            clientId = client.clientId, clientSecret = client.clientSecret, tokenEndpoint = at.toString(), resource = resource,
        )
    }

    /**
     * 30 s before the real end. [McpOAuthTokens.isFresh] takes off another minute, which would leave nothing of a short
     * life, so then the token counts as fresh for half of it.
     */
    private fun expiry(seconds: Long): Long {
        val life = seconds.coerceAtMost(TEN_YEARS_SEC) * 1_000
        return now() + maxOf(life - 30_000, life / 2 + McpOAuthTokens.SPARE_MS)
    }

    /** Codes and refresh tokens work once, so the request must not go out twice behind our back. */
    private suspend fun post(at: HttpUrl, body: RequestBody): Pair<Int, String> =
        web.newCallSentOnce(Request.Builder().url(safe(at)).header("Accept", "application/json").post(body).build())
            .awaitBody(TIMEOUT_SEC) { it.code to it.body?.byteStream()?.readAtMost(MAX_LOGIN_BYTES).orEmpty() }

    private fun secret(bytes: Int) = webSafe(ByteArray(bytes).also(random::nextBytes))

    private fun list(vararg items: String) = JsonArray(items.map(::JsonPrimitive))

    internal companion object {
        const val TIMEOUT_SEC = 20
        const val MAX_LOGIN_BYTES = 1024 * 1024
        private const val MAX_CODE = 40
        private const val TEN_YEARS_SEC = 315_360_000L
        private val ERROR_CODE = Regex("[A-Za-z0-9_.-]{1,40}")
        private val JSON = "application/json; charset=utf-8".toMediaType()

        /** A login goes only over https, or stays on this machine. */
        fun safe(url: HttpUrl): HttpUrl =
            if (url.isHttps || url.host in setOf("localhost", "127.0.0.1", "::1")) url else throw McpOAuthException("oauth_insecure_endpoint")

        fun objectOf(text: String): JsonObject? = RpcMessages.read(text).singleOrNull()?.takeIf { !text.trimStart().startsWith("[") }

        fun JsonObject.filled(key: String): String? = scalar(key)?.takeIf { it.isNotBlank() }
    }
}

private fun webSafe(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
