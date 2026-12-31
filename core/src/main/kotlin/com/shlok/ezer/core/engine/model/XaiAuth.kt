package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.jsonObjectOrNull
import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.oauth.AccountSignInException
import com.shlok.ezer.core.model.oauth.AccountSignInFailure
import com.shlok.ezer.core.model.oauth.DeviceChallenge
import com.shlok.ezer.core.model.oauth.OauthTokenResult
import com.shlok.ezer.core.model.oauth.XaiEndpoints
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import java.util.Base64

/** Sign-in with an xAI account. Every address the service names must be its own. */
class XaiAuth(
    private val http: OkHttpClient, private val issuer: String = ISSUER, private val clientId: String = CLIENT_ID, private val issuerHosts: Set<String> = setOf(HOST),
    private val verifyHosts: Set<String> = setOf(HOST, "accounts.x.ai"), private val now: () -> Long = System::currentTimeMillis,
) {
    private val line = OauthLine(http, OauthLine.JSON)

    suspend fun discover(): XaiEndpoints {
        val answer = try { line.send(OauthUrls.check("$issuer/.well-known/openid-configuration", issuerHosts), null, emptyList()) } catch (e: ModelError) {
            throw AccountSignInException(AccountSignInFailure.Network, cause = e)
        }
        if (!answer.good) throw AccountSignInException(AccountSignInFailure.Network, "http_${answer.status}")
        if (answer.has("issuer")?.trimEnd('/') != issuer.trimEnd('/')) throw AccountSignInException(AccountSignInFailure.BadIssuer, "issuer")
        fun address(name: String) = answer.has(name).orEmpty().also { OauthUrls.check(it, issuerHosts) }
        return XaiEndpoints(address("device_authorization_endpoint"), address("token_endpoint"), answer.has("userinfo_endpoint")?.takeIf { OauthUrls.allowed(it, issuerHosts) })
    }

    suspend fun signIn(
        openBrowser: (String) -> Unit, onChallenge: (DeviceChallenge) -> Unit, sleep: suspend (Long) -> Unit = ::oauthSleep, clock: () -> Long = now,
    ): AccountSession {
        val at = discover()
        val device = DeviceCodeClient(http, at.deviceUrl, at.tokenUrl, clientId, SCOPES, issuerHosts)
        val grant = device.start()
        val challenge = grant.challenge
        onChallenge(challenge)
        openBrowser(listOfNotNull(challenge.verificationUriComplete, challenge.verificationUri).firstOrNull { OauthUrls.allowed(it, verifyHosts) } ?: VERIFY_PAGE)
        val tokens = awaitDeviceGrant(grant, clock, sleep, device::poll)
        if (tokens.scopes.isNotEmpty() && SCOPE_API !in tokens.scopes) throw AccountSignInException(AccountSignInFailure.NoSubscription, "scope")
        val (id, label) = account(at.userinfoUrl, tokens.accessToken, tokens.idToken)
        return AccountSession(
            PROVIDER, id, label, tokens.accessToken, tokens.refreshToken.orEmpty(), clock() + tokens.expiresInSec * 1_000, tokens.scopes, API_BASE, clientId, issuer, at.tokenUrl,
        )
    }

    /** Only for the screen, so a failure here does not end the sign-in. */
    private suspend fun account(url: String?, accessToken: String, idToken: String?): Pair<String, String> {
        val claims = idClaims(idToken)
        val answer = try {
            url?.let { line.send(OauthUrls.check(it, issuerHosts), null, listOf(accessToken), mapOf("Authorization" to "Bearer $accessToken")) }
        } catch (e: ModelError) { null }
        val info = answer?.takeIf { it.good }?.root ?: return claims
        return (info.str("sub") ?: claims.first) to (info.str("email") ?: claims.second)
    }

    suspend fun refresh(session: AccountSession): OauthTokenResult {
        val address = session.tokenUrl.ifEmpty { "$ISSUER/oauth2/token" }
        if (!OauthUrls.allowed(address, issuerHosts)) return OauthTokenResult.Rejected("host", terminal = true)
        val answer = try {
            line.form(OauthUrls.check(address, issuerHosts), "grant_type" to "refresh_token", "refresh_token" to session.refreshToken, "client_id" to session.clientId.ifEmpty { clientId })
        } catch (e: ModelError) { return OauthTokenResult.Failed(e) }
        if (answer.status >= 500) return OauthTokenResult.Failed(ModelError.Server(answer.status))
        if (answer.good && answer.root != null && answer.error == null) {
            return answer.tokens()?.let { OauthTokenResult.Ok(it.copy(apiBase = API_BASE)) } ?: OauthTokenResult.Rejected("no_access_token", terminal = false)
        }
        val code = answer.error ?: "http_${answer.status}"
        return OauthTokenResult.Rejected(code, code in ChatGptAuth.TERMINAL_REFRESH_ERRORS || code == "http_401")
    }

    companion object {
        const val PROVIDER = "xai"
        const val HOST = "auth.x.ai"
        const val ISSUER = "https://auth.x.ai"
        const val CLIENT_ID = "b1a00492-073a-47ea-816f-4c329264a828"
        const val SCOPE_CLI = "grok-cli:access"
        const val SCOPE_API = "api:access"
        const val SCOPES = "openid profile email offline_access $SCOPE_CLI $SCOPE_API"
        const val API_BASE = "https://api.x.ai/v1"
        private const val VERIFY_PAGE = "https://accounts.x.ai/oauth2/device"

        /** Id and mail address, for the screen only: nothing is checked here. Empty when they are missing. */
        fun idClaims(idToken: String?): Pair<String, String> {
            val claims = idToken?.split('.')?.getOrNull(1)?.let(::jwtPart)
            return claims?.str("sub").orEmpty() to claims?.str("email").orEmpty()
        }
    }
}

/** One part of a signed token. */
internal fun jwtPart(text: String): JsonObject? = try { Json.jsonObjectOrNull(Base64.getUrlDecoder().decode(text).decodeToString()) } catch (e: IllegalArgumentException) { null }
