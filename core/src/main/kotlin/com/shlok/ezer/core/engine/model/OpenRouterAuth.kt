package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.oauth.AccountSignInException
import com.shlok.ezer.core.model.oauth.AccountSignInFailure
import com.shlok.ezer.core.model.oauth.OpenRouterAttempt
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** Sign-in with OpenRouter. The result is an ordinary key. */
class OpenRouterAuth(http: OkHttpClient, private val authUrl: String = AUTH_URL, private val keysUrl: String = KEYS_URL) {
    private val line = OauthLine(http, OauthLine.JSON)

    fun newAttempt(callbackUrl: String): OpenRouterAttempt = OpenRouterAttempt(Pkce.state(), Pkce.verifier(), callbackUrl)

    fun authorizeUrl(attempt: OpenRouterAttempt): String = authUrl.toHttpUrl().newBuilder()
        .addQueryParameter("callback_url", attempt.callbackUrl)
        .addQueryParameter("code_challenge", Pkce.challenge(attempt.verifier))
        .addQueryParameter("code_challenge_method", "S256")
        .addQueryParameter("key_label", KEY_LABEL)
        .addQueryParameter("state", attempt.state)
        .build().toString()

    /** Whether the browser came back for this attempt. A refusal comes without the state. */
    fun accepts(params: Map<String, String>, attempt: OpenRouterAttempt): Boolean = params["state"] == attempt.state || (!params["error"].isNullOrEmpty() && "state" !in params)

    /** The code for the key. */
    fun readCallback(params: Map<String, String>, attempt: OpenRouterAttempt): String {
        params["error"]?.takeIf { it.isNotEmpty() }?.let { throw AccountSignInException(AccountSignInFailure.Denied, it.takeWhole(MAX_CODE)) }
        val code = params["code"]?.takeIf { it.isNotEmpty() } ?: throw AccountSignInException(AccountSignInFailure.Denied, "no_code")
        if (params["state"] != attempt.state) throw AccountSignInException(AccountSignInFailure.Rejected, "state")
        return code
    }

    suspend fun exchange(code: String, attempt: OpenRouterAttempt): String {
        val body = MediaLine.body(buildJsonObject { put("code", code); put("code_verifier", attempt.verifier); put("code_challenge_method", "S256") })
        val answer = try { line.send(keysUrl.toHttpUrl(), body, listOf(code, attempt.verifier)) } catch (e: ModelError) { throw AccountSignInException(AccountSignInFailure.Network, cause = e) }
        val status = "http_${answer.status}"
        return when {
            answer.good -> answer.has("key")?.trim()?.takeIf { key -> key.all { it in '!'..'~' } } ?: throw AccountSignInException(AccountSignInFailure.Rejected, "no_key")
            answer.status == 403 -> throw AccountSignInException(AccountSignInFailure.Expired, status)
            answer.status == 429 || answer.status >= 500 -> throw AccountSignInException(AccountSignInFailure.Network, status)
            else -> throw AccountSignInException(AccountSignInFailure.Rejected, status)
        }
    }

    companion object {
        const val AUTH_URL = "https://openrouter.ai/auth"
        const val KEYS_URL = "https://openrouter.ai/api/v1/auth/keys"
        const val API_BASE = "https://openrouter.ai/api/v1"
        const val KEYS_PAGE = "https://openrouter.ai/settings/keys"
        const val KEY_LABEL = "Ezer"
        const val CALLBACK_HOST = "localhost"
        private const val MAX_CODE = 100
    }
}

/** All of it: opens the browser, waits for the user, and gives the key. [page] is what the browser shows in the end. */
suspend fun signInWithOpenRouter(
    auth: OpenRouterAuth, openBrowser: (String) -> Unit, page: (AccountSignInException?) -> String, timeoutMs: Long = 5 * 60_000L, finishTimeoutMs: Long = 20_000L,
): String = signInWithBrowser(
    timeoutMs, finishTimeoutMs,
    begin = { callback -> auth.newAttempt(callback.redirectUri(OpenRouterAuth.CALLBACK_HOST)).also { openBrowser(auth.authorizeUrl(it)) } },
    accept = auth::accepts,
    finish = { params, attempt -> auth.exchange(auth.readCallback(params, attempt), attempt) },
    failure = { it as? AccountSignInException ?: AccountSignInException(AccountSignInFailure.Network, if (it is FinishTooSlow) "timeout" else null, it) },
    page = page,
) ?: throw AccountSignInException(AccountSignInFailure.TimedOut)
