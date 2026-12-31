package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.chatgpt.IdClaims
import com.shlok.ezer.core.model.chatgpt.SignInAttempt
import com.shlok.ezer.core.model.chatgpt.SignInException
import com.shlok.ezer.core.model.chatgpt.SignInFailure
import com.shlok.ezer.core.model.chatgpt.TokenResult
import com.shlok.ezer.core.model.chatgpt.TokenSet
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

/** The steps of "Sign in with ChatGPT" for an app on the user's own device: no secret of the app, a new client id for each device. */
class ChatGptAuth(http: OkHttpClient, private val issuer: String = ISSUER, now: () -> Long = System::currentTimeMillis, private val random: SecureRandom = SecureRandom()) {
    private val line = OauthLine(http)
    private val idTokens = IdTokens(line, at(".well-known/jwks.json"), issuer, now)

    private fun at(path: String): HttpUrl = issuer.toHttpUrl().newBuilder().addPathSegments(path).build()

    fun newAttempt(redirectUri: String): SignInAttempt = SignInAttempt(random.text(32), random.text(32), random.text(48), redirectUri)

    /** Without a [clientId] the service makes one and brings it along when the browser comes back. */
    fun authorizeUrl(attempt: SignInAttempt, clientId: String?, hostId: String, idTokenHint: String? = null, loginHint: String? = null): String = at("api/accounts/authorize").newBuilder().apply {
        fun put(name: String, value: String?) { if (!value.isNullOrEmpty()) addQueryParameter(name, value) }
        put("client_id", clientId ?: REGISTER_CLIENT_ID)
        if (clientId == null) put("agent_name_hint", APP_NAME)
        put("ext_agent_host_id", hostId)
        if (clientId != null) {
            put("id_token_hint", idTokenHint)
            put("login_hint", loginHint)
        }
        put("response_type", "code")
        put("redirect_uri", attempt.redirectUri)
        put("scope", SCOPES)
        put("resource", RESOURCE)
        put("state", attempt.state)
        put("nonce", attempt.nonce)
        put("code_challenge_method", "S256")
        put("code_challenge", Pkce.challenge(attempt.verifier))
    }.build().toString()

    /** The code and the client id it is for. */
    fun readCallback(params: Map<String, String>, attempt: SignInAttempt, clientId: String?): Pair<String, String> {
        fun given(name: String) = params[name]?.takeIf { it.isNotEmpty() }
        if (given("state") != attempt.state) throw SignInException(SignInFailure.StateMismatch)
        given("error")?.let { error ->
            // Here the user was asked, so what names no other reason is a no of the user.
            val reason = failureOf(error, given("error_description")).takeIf { it == SignInFailure.Region || it == SignInFailure.NoPlanScope } ?: SignInFailure.Denied
            throw SignInException(reason, error.takeWhole(MAX_CODE), code = error.takeWhole(MAX_CODE))
        }
        val code = given("code") ?: throw SignInException(SignInFailure.Exchange, "no code")
        val brought = given("client_id")
        if (clientId != null && brought != null && brought != clientId) throw SignInException(SignInFailure.ClientMismatch)
        return code to (brought ?: clientId ?: throw SignInException(SignInFailure.NoClientId))
    }

    suspend fun exchange(clientId: String, code: String, attempt: SignInAttempt): TokenResult = tokens(
        "grant_type" to "authorization_code", "client_id" to clientId, "code" to code, "code_verifier" to attempt.verifier, "redirect_uri" to attempt.redirectUri, "resource" to RESOURCE,
    )

    suspend fun refresh(clientId: String, refreshToken: String): TokenResult =
        tokens("grant_type" to "refresh_token", "client_id" to clientId, "refresh_token" to refreshToken, "resource" to RESOURCE)

    private suspend fun tokens(vararg fields: Pair<String, String>): TokenResult {
        val answer = try { line.form(at("api/accounts/oauth/token"), *fields) } catch (e: ModelError) { return TokenResult.Failed(e) }
        if (answer.status >= 500) return TokenResult.Failed(ModelError.Server(answer.status))
        if (!answer.good) {
            val code = answer.error ?: "http_${answer.status}"
            return TokenResult.Rejected(code, code in TERMINAL_REFRESH_ERRORS, answer.detail, nonJson = answer.root == null)
        }
        val access = answer.has("access_token") ?: return TokenResult.Failed(ModelError.BadResponse("Token exchange response has no access_token"))
        return TokenResult.Ok(TokenSet(access, answer.has("refresh_token"), answer.has("id_token"), answer.lifeSec(), answer.scopes()))
    }

    /** False when the service may still accept the token. */
    suspend fun revoke(clientId: String, refreshToken: String): Boolean =
        try { line.form(at("api/accounts/oauth/revoke"), "token" to refreshToken, "token_type_hint" to "refresh_token", "client_id" to clientId).good } catch (e: ModelError) { false }

    suspend fun verifyIdToken(idToken: String, clientId: String, nonce: String): IdClaims = idTokens.verify(idToken, clientId, nonce)

    companion object {
        const val ISSUER = "https://auth.openai.com"
        const val REGISTER_CLIENT_ID = "dynamic_agent_client"
        const val APP_NAME = "Ezer"
        const val PLAN_SCOPE = "chatgpt.tokens.use.direct"
        const val SCOPES = "openid profile email offline_access resource.invoke $PLAN_SCOPE"
        const val RESOURCE = "https://api.openai.com/v1"
        const val API_BASE = "https://api.openai.com/v1"
        const val USAGE_URL = "https://chatgpt.com/settings/usage"

        /** After these a refresh token is of no use any more. */
        val TERMINAL_REFRESH_ERRORS = setOf("invalid_grant", "invalid_refresh_token", "token_expired", "refresh_token_expired", "refresh_token_invalidated", "refresh_token_reused")

        private const val MAX_CODE = 100
        private val REGION = listOf("unsupported_country", "region", "territory")
        private val PLAN = listOf("scope", "plan", "subscription")
        private val DENIED = setOf("access_denied", "consent_required", "login_required", "interaction_required")

        fun failureOf(code: String, detail: String?, nonJson: Boolean = false): SignInFailure {
            val words = "$code ${detail.orEmpty()}".lowercase()
            fun says(any: List<String>) = any.any { Regex("(?<![a-z])$it").containsMatchIn(words) }
            return when {
                // A page instead of an answer comes from the guard in front of the service.
                nonJson && (code == "http_403" || code == "http_429") -> SignInFailure.Blocked
                says(REGION) -> SignInFailure.Region
                code in DENIED -> SignInFailure.Denied
                code == "invalid_grant" -> SignInFailure.CodeExpired
                says(PLAN) -> SignInFailure.NoPlanScope
                else -> SignInFailure.Exchange
            }
        }

        fun rejected(r: TokenResult.Rejected): SignInException =
            SignInException(failureOf(r.code, r.detail, r.nonJson), listOfNotNull(r.code, r.detail).joinToString(": "), code = r.code)

        fun b64url(b: ByteArray): String = base64Url(b)
        fun b64urlDecode(s: String): ByteArray = Base64.getUrlDecoder().decode(s)

        /** Names this phone to the service, for as long as the app keeps it. */
        fun newHostId(): String = "urn:uuid:${UUID.randomUUID()}"
    }
}

/**
 * All steps of the sign-in. A new client id goes to [onRegistered] before anything else can fail. The browser gets [page] in the end, with
 * the error or null.
 */
suspend fun signInWithChatGpt(
    auth: ChatGptAuth, hostId: String, clientId: String?, previous: ChatGptSession?, openBrowser: (String) -> Unit, onRegistered: (String) -> Unit, page: (SignInException?) -> String,
    timeoutMs: Long = 5 * 60_000L, finishTimeoutMs: Long = 20_000L, now: () -> Long = System::currentTimeMillis,
): ChatGptSession = signInWithBrowser(
    timeoutMs, finishTimeoutMs,
    begin = { callback ->
        auth.newAttempt(callback.redirectUri).also { openBrowser(auth.authorizeUrl(it, clientId, hostId, previous?.takeIf { old -> old.signedIn }?.idToken, previous?.email)) }
    },
    accept = { params, attempt -> params["state"] == attempt.state },
    finish = { params, attempt ->
        val (code, client) = auth.readCallback(params, attempt, clientId)
        if (clientId == null) onRegistered(client)
        val tokens = when (val result = auth.exchange(client, code, attempt)) {
            is TokenResult.Ok -> result.tokens
            is TokenResult.Rejected -> throw ChatGptAuth.rejected(result)
            is TokenResult.Failed -> throw result.error
        }
        val who = auth.verifyIdToken(tokens.idToken ?: throw SignInException(SignInFailure.IdToken, "missing"), client, attempt.nonce)
        ChatGptSession(client, who.sub, who.email, tokens.accessToken, tokens.refreshToken.orEmpty(), tokens.idToken.orEmpty(), now() + tokens.expiresInSec * 1_000, tokens.scopes)
            .also { if (!it.planUsage) throw SignInException(SignInFailure.NoPlanScope, "scope") }
    },
    failure = { it as? SignInException ?: SignInException(SignInFailure.Network, it.message.orEmpty(), it) },
    page = page,
) ?: throw SignInException(SignInFailure.TimedOut)
