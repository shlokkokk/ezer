package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.BearerToken
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.chatgpt.TokenResult
import com.shlok.ezer.core.model.oauth.OauthTokenResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Runs [block] to its end even when the caller is stopped: a refresh token works once, so its successor has to be saved. */
suspend fun <T> finishRefresh(block: suspend () -> T): T = withContext(NonCancellable) { block() }

/** The access token of an account, renewed in time. */
class AccountTokens(
    account: String, refresh: suspend (AccountSession) -> OauthTokenResult, load: () -> AccountSession?, save: (before: AccountSession, after: AccountSession) -> Unit,
    now: () -> Long = System::currentTimeMillis, refreshAheadMs: Long = REFRESH_AHEAD_MS,
) : BearerToken by RenewedToken(account, load, save, now, refreshAheadMs, { Held(it.accessToken, it.refreshToken, it.expiresAtMs) }, { it.signedOut() }, { session ->
    when (val result = refresh(session)) {
        is OauthTokenResult.Ok -> result.tokens.let { new ->
            Renewal.New(session.copy(
                accessToken = new.accessToken, refreshToken = new.refreshToken ?: session.refreshToken, expiresAtMs = now() + new.expiresInSec * 1_000,
                scopes = new.scopes.ifEmpty { session.scopes }, apiBase = new.apiBase ?: session.apiBase,
            ))
        }
        is OauthTokenResult.Rejected -> if (result.terminal) Renewal.Over else Renewal.Failed(ModelError.Auth())
        is OauthTokenResult.Failed -> Renewal.Failed(result.error)
    }
})

/** The same for ChatGPT. */
class ChatGptTokens(
    auth: ChatGptAuth, load: () -> ChatGptSession?, save: (before: ChatGptSession, after: ChatGptSession) -> Unit, now: () -> Long = System::currentTimeMillis, refreshAheadMs: Long = REFRESH_AHEAD_MS,
) : BearerToken by RenewedToken("ChatGPT", load, save, now, refreshAheadMs, { Held(it.accessToken, it.refreshToken, it.expiresAtMs) }, { it.signedOut() }, { session ->
    when (val result = auth.refresh(session.clientId, session.refreshToken)) {
        is TokenResult.Ok -> result.tokens.let { new ->
            val after = session.copy(
                accessToken = new.accessToken, refreshToken = new.refreshToken ?: session.refreshToken, idToken = new.idToken ?: session.idToken, expiresAtMs = now() + new.expiresInSec * 1_000,
                scopes = new.scopes.ifEmpty { session.scopes },
            )
            Renewal.New(after, if (after.planUsage) null else ModelError.ChatGptNotEligible())
        }
        is TokenResult.Rejected -> if (result.terminal) Renewal.Over else Renewal.Failed(ModelError.Auth())
        is TokenResult.Failed -> Renewal.Failed(result.error)
    }
})

private const val REFRESH_AHEAD_MS = 5 * 60_000L

/** What of a sign-in matters here. */
private class Held(val access: String, val refresh: String, val expiresAtMs: Long)

private sealed interface Renewal<out S> {
    /** [problem] makes the new token useless, but it has to be saved. */
    class New<S>(val session: S, val problem: ModelError? = null) : Renewal<S>
    data object Over : Renewal<Nothing>
    class Failed(val error: ModelError) : Renewal<Nothing>
}

private class RenewedToken<S : Any>(
    private val account: String, private val load: () -> S?, private val save: (before: S, after: S) -> Unit, private val now: () -> Long, private val aheadMs: Long,
    private val held: (S) -> Held, private val signedOut: (S) -> S, private val renew: suspend (S) -> Renewal<S>,
) : BearerToken {
    override val refreshable = true
    private val one = Mutex()

    override suspend fun get(fresh: Boolean): String {
        val seen = current()
        if (!fresh && lasts(held(seen), aheadMs)) return held(seen).access
        // A stopped caller leaves at once, while the renewal goes on by itself and saves what it gets.
        val work = CoroutineScope(currentCoroutineContext().minusKey(Job)).async { runCatching { one.withLock { renewed(held(seen).access, fresh) } } }
        return work.await().getOrThrow()
    }

    private fun current(): S = load()?.takeIf { held(it).run { access.isNotEmpty() || refresh.isNotEmpty() } } ?: throw ModelError.SignInExpired(account)

    private fun lasts(token: Held, ms: Long) = token.access.isNotEmpty() && token.expiresAtMs - now() > ms

    /** [refused] is the token the caller knows. Another one has been renewed while the caller waited. */
    private suspend fun renewed(refused: String, fresh: Boolean): String {
        val before = current()
        val old = held(before)
        if (old.access != refused && lasts(old, 0)) return old.access
        val usable = !fresh && lasts(old, 0)
        return when (val result = if (old.refresh.isEmpty()) Renewal.Over else renew(before)) {
            is Renewal.New -> {
                save(before, result.session)
                result.problem?.let { throw it }
                held(result.session).access
            }
            Renewal.Over -> {
                if (usable) return old.access
                save(before, signedOut(before))
                throw ModelError.SignInExpired(account)
            }
            is Renewal.Failed -> if (usable) old.access else throw result.error
        }
    }
}
