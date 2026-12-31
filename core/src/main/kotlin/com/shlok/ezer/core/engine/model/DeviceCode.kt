package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.oauth.AccountSignInException
import com.shlok.ezer.core.model.oauth.AccountSignInFailure
import com.shlok.ezer.core.model.oauth.DeviceChallenge
import com.shlok.ezer.core.model.oauth.DevicePoll
import com.shlok.ezer.core.model.oauth.OauthTokens
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient

/** A sign-in that waits for the user. The code for the service is not for the screen, so it is not part of [challenge]. */
class DeviceGrant internal constructor(val challenge: DeviceChallenge, internal val code: String)

/** Sign-in with a short code that the user confirms on a page of the service (RFC 8628). */
class DeviceCodeClient(
    http: OkHttpClient, deviceUrl: String, tokenUrl: String, private val clientId: String, private val scope: String, allowedHosts: Set<String>,
    private val extraDeviceForm: Map<String, String> = emptyMap(),
) {
    private val deviceUrl = OauthUrls.check(deviceUrl, allowedHosts)
    private val tokenUrl = OauthUrls.check(tokenUrl, allowedHosts)
    private val line = OauthLine(http, OauthLine.JSON)

    suspend fun start(): DeviceGrant {
        val answer = try { line.form(deviceUrl, "client_id" to clientId, "scope" to scope, *extraDeviceForm.toList().toTypedArray()) } catch (e: ModelError) {
            throw AccountSignInException(AccountSignInFailure.Network, cause = e)
        }
        if (answer.status >= 500) throw AccountSignInException(AccountSignInFailure.Network, cause = ModelError.Server(answer.status))
        if (!answer.good) throw AccountSignInException(AccountSignInFailure.Rejected, answer.error ?: "http_${answer.status}")
        fun needed(name: String) = answer.has(name) ?: throw AccountSignInException(AccountSignInFailure.Rejected, "no_$name")
        fun seconds(name: String, usual: Long) = answer.has(name)?.toDoubleOrNull()?.toLong()?.takeIf { it > 0 } ?: usual
        val code = needed("device_code")
        return DeviceGrant(DeviceChallenge(
            needed("user_code"), needed("verification_uri"), answer.has("verification_uri_complete"), seconds("expires_in", LIFE_SEC), seconds("interval", INTERVAL_SEC),
        ), code)
    }

    suspend fun poll(deviceCode: String): DevicePoll {
        val answer = try { line.form(tokenUrl, "client_id" to clientId, "device_code" to deviceCode, "grant_type" to DEVICE_GRANT) } catch (e: ModelError) { return DevicePoll.Failed(e) }
        val error = answer.error
        return when {
            answer.status >= 500 -> DevicePoll.Failed(ModelError.Server(answer.status))
            error == "authorization_pending" -> DevicePoll.Pending
            error == "slow_down" || (error == null && answer.status == 429) -> DevicePoll.SlowDown
            error != null -> DevicePoll.Rejected(error, terminal = true)
            !answer.good || answer.root == null -> DevicePoll.Rejected("http_${answer.status}", terminal = false)
            else -> answer.tokens()?.let(DevicePoll::Tokens) ?: DevicePoll.Rejected("no_access_token", terminal = true)
        }
    }

    companion object {
        const val DEVICE_GRANT = "urn:ietf:params:oauth:grant-type:device_code"
        private const val LIFE_SEC = 900L
        private const val INTERVAL_SEC = 5L
    }
}

/** Null when the answer holds no access token. */
internal fun OauthAnswer.tokens(): OauthTokens? {
    val access = has("access_token") ?: return null
    return OauthTokens(access, has("refresh_token"), has("id_token"), lifeSec(), scopes())
}

internal fun OauthAnswer.lifeSec(): Long = has("expires_in")?.toDoubleOrNull()?.toLong()?.takeIf { it > 0 } ?: 3_600
internal fun OauthAnswer.scopes(): List<String> = has("scope")?.split(' ', ',')?.filter { it.isNotEmpty() }.orEmpty()

suspend fun oauthSleep(ms: Long) = delay(ms)

/** Asks until the user has confirmed. One answer that says nothing is no reason to give up, several in a row are. */
suspend fun awaitDeviceGrant(grant: DeviceGrant, now: () -> Long, sleep: suspend (Long) -> Unit = ::oauthSleep, poll: suspend (String) -> DevicePoll): OauthTokens {
    val end = now() + grant.challenge.expiresInSec * 1_000
    var pauseMs = grant.challenge.intervalSec * 1_000
    var odd = 0
    while (now() < end) {
        val failure = when (val answer = poll(grant.code)) {
            is DevicePoll.Tokens -> return answer.tokens
            DevicePoll.Pending -> null
            DevicePoll.SlowDown -> null.also { pauseMs += SLOWER_MS }
            is DevicePoll.Failed -> AccountSignInException(AccountSignInFailure.Network, cause = answer.error)
            is DevicePoll.Rejected -> AccountSignInException(reasonOf(answer.code), answer.code).also { if (answer.terminal) throw it }
        }
        odd = if (failure == null) 0 else odd + 1
        if (failure != null && odd >= MAX_ODD) throw failure
        sleep(pauseMs)
    }
    throw AccountSignInException(AccountSignInFailure.TimedOut, "expired")
}

private fun reasonOf(code: String) = when (code) {
    "access_denied", "authorization_denied" -> AccountSignInFailure.Denied
    "expired_token" -> AccountSignInFailure.Expired
    else -> AccountSignInFailure.Rejected
}

private const val SLOWER_MS = 5_000L
private const val MAX_ODD = 3
