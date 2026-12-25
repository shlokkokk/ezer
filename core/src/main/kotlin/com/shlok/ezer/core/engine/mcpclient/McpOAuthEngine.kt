package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.engine.net.awaitBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

class McpOAuthException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class McpOAuthAttempt(
    val state: String,
    val verifier: String,
    val redirectUri: String,
) {
    val challenge: String
        get() {
            val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        }
}

data class McpOAuthServer(
    val authorizationEndpoint: HttpUrl,
    val tokenEndpoint: HttpUrl,
    val registrationEndpoint: HttpUrl?,
    val resource: HttpUrl?,
    val scope: String? = null,
)

data class McpOAuthRegistration(
    val clientId: String,
    val clientSecret: String?,
)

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
    fun isFresh(nowMs: Long = System.currentTimeMillis()): Boolean {
        val exp = expiresAtMs ?: return true
        return nowMs < exp - 60_000L
    }
}

/**
 * Pure JVM OAuth 2.1 + PKCE S256 client for MCP servers.
 * Enforces HTTPS (except localhost/127.0.0.1/::1), 1 MiB doc cap, 20 s timeout,
 * skips HTML 200 metadata docs, and sends client_secret on exchange/refresh when present.
 */
class McpOAuth(
    http: OkHttpClient,
    private val now: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) {
    private val client = http.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(TIMEOUT_SEC.toLong(), TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SEC.toLong(), TimeUnit.SECONDS)
        .writeTimeout(TIMEOUT_SEC.toLong(), TimeUnit.SECONDS)
        .build()

    fun newAttempt(redirectUri: String): McpOAuthAttempt {
        val state = randomToken(24)
        val verifier = randomToken(48)
        return McpOAuthAttempt(state = state, verifier = verifier, redirectUri = redirectUri)
    }

    suspend fun discover(serverUrl: HttpUrl): McpOAuthServer = withContext(Dispatchers.IO) {
        val root = serverUrl.newBuilder().encodedPath("/").query(null).fragment(null).build()
        val path = serverUrl.encodedPath.trimEnd('/')
        val prmCandidates = buildList {
            add(root.newBuilder().encodedPath("/.well-known/oauth-protected-resource").build())
            if (path.isNotEmpty()) {
                add(root.newBuilder().encodedPath("/.well-known/oauth-protected-resource$path").build())
            }
        }
        var prm: JsonObject? = null
        for (url in prmCandidates) {
            prm = fetchJsonOrNull(url)
            if (prm != null) break
        }
        if (prm == null) {
            // Probe server unauthenticated for WWW-Authenticate resource_metadata
            val probe = Request.Builder().url(serverUrl).get().build()
            val metaUrl = runCatching {
                client.newCall(probe).awaitBody(TIMEOUT_SEC) { resp ->
                    if (resp.code == 401) {
                        val header = resp.header("WWW-Authenticate").orEmpty()
                        RESOURCE_METADATA_RE.find(header)?.groupValues?.getOrNull(1)?.toHttpUrlOrNull()
                    } else null
                }
            }.getOrNull()
            if (metaUrl != null && isAllowedEndpoint(metaUrl)) {
                prm = fetchJsonOrNull(metaUrl)
            }
        }

        val authServerBase = (prm?.get("authorization_servers") as? JsonArray)
            ?.firstOrNull()?.jsonPrimitive?.contentOrNull?.toHttpUrlOrNull()
            ?: root
        val asPath = authServerBase.encodedPath.trimEnd('/')
        val asRoot = authServerBase.newBuilder().encodedPath("/").query(null).fragment(null).build()
        val asCandidates = listOf(
            asRoot.newBuilder().encodedPath("/.well-known/oauth-authorization-server$asPath").build(),
            asRoot.newBuilder().encodedPath("/.well-known/openid-configuration$asPath").build(),
            asRoot.newBuilder().encodedPath("$asPath/.well-known/openid-configuration").build(),
        )
        var asDoc: JsonObject? = null
        for (url in asCandidates) {
            asDoc = fetchJsonOrNull(url)
            if (asDoc != null) break
        }
        if (asDoc == null) throw McpOAuthException("oauth_server_metadata_missing")

        val authEp = asDoc["authorization_endpoint"]?.jsonPrimitive?.contentOrNull?.toHttpUrlOrNull()
            ?: throw McpOAuthException("oauth_authorization_endpoint_missing")
        val tokenEp = asDoc["token_endpoint"]?.jsonPrimitive?.contentOrNull?.toHttpUrlOrNull()
            ?: throw McpOAuthException("oauth_token_endpoint_missing")
        if (!isAllowedEndpoint(authEp) || !isAllowedEndpoint(tokenEp)) {
            throw McpOAuthException("oauth_insecure_endpoint")
        }
        val regEp = asDoc["registration_endpoint"]?.jsonPrimitive?.contentOrNull?.toHttpUrlOrNull()?.also {
            if (!isAllowedEndpoint(it)) throw McpOAuthException("oauth_insecure_endpoint")
        }
        val resource = prm?.get("resource")?.jsonPrimitive?.contentOrNull?.toHttpUrlOrNull() ?: serverUrl
        val scope = (prm?.get("scopes_supported") as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
            ?.joinToString(" ")
            ?.takeIf { it.isNotBlank() }
        McpOAuthServer(authEp, tokenEp, regEp, resource, scope)
    }

    suspend fun register(
        server: McpOAuthServer,
        redirectUri: String,
        clientName: String = "Ezer",
    ): McpOAuthRegistration = withContext(Dispatchers.IO) {
        val regUrl = server.registrationEndpoint ?: throw McpOAuthException("oauth_registration_unsupported")
        if (!isAllowedEndpoint(regUrl)) throw McpOAuthException("oauth_insecure_endpoint")
        val body = buildJsonObject {
            put("client_name", clientName)
            put("redirect_uris", buildJsonArray { add(JsonPrimitive(redirectUri)) })
            put("grant_types", buildJsonArray { add(JsonPrimitive("authorization_code")); add(JsonPrimitive("refresh_token")) })
            put("response_types", buildJsonArray { add(JsonPrimitive("code")) })
            put("token_endpoint_auth_method", "none")
        }.toString()
        val req = Request.Builder().url(regUrl).post(body.toRequestBody(JSON_MEDIA_TYPE)).build()
        val (code, text) = client.newCall(req).awaitBody(TIMEOUT_SEC) { resp ->
            resp.code to String(McpRpcSupport.readBytesLimited(resp.body!!.byteStream(), McpRpcSupport.MAX_OAUTH_BODY_BYTES, "OAuth registration"), Charsets.UTF_8)
        }
        if (code !in 200..299) throw McpOAuthException("oauth_registration_http_$code")
        val obj = runCatching { McpRpcSupport.json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: throw McpOAuthException("oauth_registration_invalid")
        val clientId = obj["client_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw McpOAuthException("oauth_registration_no_client")
        val clientSecret = obj["client_secret"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        McpOAuthRegistration(clientId, clientSecret)
    }

    fun authorizeUrl(
        server: McpOAuthServer,
        registration: McpOAuthRegistration,
        attempt: McpOAuthAttempt,
        resource: HttpUrl?,
    ): String {
        if (!isAllowedEndpoint(server.authorizationEndpoint)) {
            throw McpOAuthException("oauth_insecure_endpoint")
        }
        val b = server.authorizationEndpoint.newBuilder()
            .addQueryParameter("response_type", "code")
            .addQueryParameter("client_id", registration.clientId)
            .addQueryParameter("redirect_uri", attempt.redirectUri)
            .addQueryParameter("state", attempt.state)
            .addQueryParameter("code_challenge", attempt.challenge)
            .addQueryParameter("code_challenge_method", "S256")
        server.scope?.let { b.addQueryParameter("scope", it) }
        (resource ?: server.resource)?.let { b.addQueryParameter("resource", it.toString()) }
        return b.build().toString()
    }

    fun readCallbackError(params: Map<String, String>, attempt: McpOAuthAttempt): McpOAuthException? {
        val state = params["state"]
        if (state != attempt.state) return McpOAuthException("oauth_state_mismatch")
        val error = params["error"]?.takeIf { it.isNotBlank() } ?: return null
        return McpOAuthException("oauth_denied_${error.take(40)}")
    }

    fun readCode(params: Map<String, String>, attempt: McpOAuthAttempt): String {
        if (params["state"] != attempt.state) throw McpOAuthException("oauth_state_mismatch")
        val error = params["error"]?.takeIf { it.isNotBlank() }
        if (error != null) throw McpOAuthException("oauth_denied_${error.take(40)}")
        return params["code"]?.takeIf { it.isNotBlank() } ?: throw McpOAuthException("oauth_no_code")
    }

    suspend fun exchange(
        server: McpOAuthServer,
        registration: McpOAuthRegistration,
        code: String,
        attempt: McpOAuthAttempt,
        resource: HttpUrl?,
    ): McpOAuthTokens = withContext(Dispatchers.IO) {
        if (!isAllowedEndpoint(server.tokenEndpoint)) throw McpOAuthException("oauth_insecure_endpoint")
        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", attempt.redirectUri)
            .add("client_id", registration.clientId)
            .add("code_verifier", attempt.verifier)
        registration.clientSecret?.let { form.add("client_secret", it) }
        (resource ?: server.resource)?.let { form.add("resource", it.toString()) }
        tokenRequest(server.tokenEndpoint, form.build(), registration.clientId, registration.clientSecret, null, (resource ?: server.resource)?.toString())
    }

    suspend fun refresh(tokens: McpOAuthTokens): McpOAuthTokens = withContext(Dispatchers.IO) {
        val refreshToken = tokens.refreshToken?.takeIf { it.isNotBlank() }
            ?: throw McpOAuthException("oauth_refresh_missing")
        val endpoint = tokens.tokenEndpoint.toHttpUrlOrNull()
            ?: throw McpOAuthException("oauth_token_endpoint_invalid")
        if (!isAllowedEndpoint(endpoint)) throw McpOAuthException("oauth_insecure_endpoint")
        val form = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .add("client_id", tokens.clientId)
        tokens.clientSecret?.let { form.add("client_secret", it) }
        tokens.resource?.let { form.add("resource", it) }
        tokenRequest(endpoint, form.build(), tokens.clientId, tokens.clientSecret, refreshToken, tokens.resource)
    }

    private suspend fun tokenRequest(
        endpoint: HttpUrl,
        form: FormBody,
        clientId: String,
        clientSecret: String?,
        previousRefresh: String?,
        resource: String?,
    ): McpOAuthTokens {
        val req = Request.Builder().url(endpoint).post(form).build()
        val (code, text) = client.newCall(req).awaitBody(TIMEOUT_SEC) { resp ->
            resp.code to String(McpRpcSupport.readBytesLimited(resp.body!!.byteStream(), McpRpcSupport.MAX_OAUTH_BODY_BYTES, "OAuth token"), Charsets.UTF_8)
        }
        val obj = runCatching { McpRpcSupport.json.parseToJsonElement(text).jsonObject }.getOrNull()
        if (code !in 200..299) {
            val err = obj?.get("error")?.jsonPrimitive?.contentOrNull?.take(40)
            // Never include raw response body in exception message.
            throw McpOAuthException("oauth_token_http_$code${err?.let { "_$it" }.orEmpty()}")
        }
        if (obj == null) throw McpOAuthException("oauth_token_invalid")
        val access = obj["access_token"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw McpOAuthException("oauth_token_missing")
        val refresh = obj["refresh_token"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: previousRefresh
        val expiresIn = obj["expires_in"]?.jsonPrimitive?.longOrNull
        val expiresAt = expiresIn?.let { now() + it * 1000L - 30_000L }
        return McpOAuthTokens(
            accessToken = access,
            refreshToken = refresh,
            expiresAtMs = expiresAt,
            clientId = clientId,
            clientSecret = clientSecret,
            tokenEndpoint = endpoint.toString(),
            resource = resource,
        )
    }

    private suspend fun fetchJsonOrNull(url: HttpUrl): JsonObject? {
        if (!isAllowedEndpoint(url)) return null
        val req = Request.Builder().url(url).header("Accept", "application/json").get().build()
        return runCatching {
            client.newCall(req).awaitBody(TIMEOUT_SEC) { resp ->
                if (!resp.isSuccessful) return@awaitBody null
                val ct = resp.header("Content-Type")?.lowercase().orEmpty()
                if (ct.startsWith("text/html")) return@awaitBody null
                val bytes = McpRpcSupport.readBytesLimited(resp.body!!.byteStream(), McpRpcSupport.MAX_OAUTH_BODY_BYTES, "OAuth metadata")
                McpRpcSupport.json.parseToJsonElement(String(bytes, Charsets.UTF_8)).jsonObject
            }
        }.getOrNull()
    }

    private fun randomToken(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    companion object {
        private const val TIMEOUT_SEC = 20
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val RESOURCE_METADATA_RE = Regex("""resource_metadata="([^"]+)"""")

        fun isAllowedEndpoint(url: HttpUrl): Boolean {
            if (url.scheme == "https") return true
            if (url.scheme != "http") return false
            val h = url.host.lowercase().trim('[', ']')
            return h == "localhost" || h == "127.0.0.1" || h == "::1"
        }
    }
}
