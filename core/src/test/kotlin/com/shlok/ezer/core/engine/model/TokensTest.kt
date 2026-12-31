package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.BearerToken
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.oauth.OauthTokenResult
import com.shlok.ezer.core.model.oauth.OauthTokens
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Access tokens that are renewed in time. The refresh token works only once. */
class TokensTest {
    private val base = AccountSession("xai", "u", "l", "OLD", "R1", 1_000_000, listOf("s"), "https://api.x.ai/v1", "c", "https://auth.x.ai", "https://auth.x.ai/oauth2/token")
    private val new = OauthTokenResult.Ok(OauthTokens("NEW", "R2", expiresInSec = 3_600))
    private var saved: AccountSession? = base
    private var renewals = 0
    private fun tokens(answer: suspend () -> OauthTokenResult = { new }): BearerToken = AccountTokens("xAI", { renewals++; answer() }, { saved }, { _, after -> saved = after }, { 1_000_000 })

    @Test fun `a token that lasts is used, another one renewed`() = runBlocking {
        saved = base.copy(expiresAtMs = 1_300_001)
        assertEquals("OLD", tokens().get(false))
        assertEquals(0, renewals)
        saved = base.copy(expiresAtMs = 1_300_000)
        assertEquals("NEW", tokens().get(false))
        assertEquals(base.copy(accessToken = "NEW", refreshToken = "R2", expiresAtMs = 4_600_000), saved)
        assertEquals("NEW", tokens().get(false))
        assertEquals(1, renewals)
    }

    @Test fun `7_59 many calls at once make one renewal`() = runBlocking {
        val go = CompletableDeferred<Unit>()
        val tokens = tokens { go.await(); new }
        for (fresh in listOf(false, true)) {
            saved = base; renewals = 0
            val calls = List(20) { async { tokens.get(fresh) } }
            repeat(50) { yield() }
            go.complete(Unit)
            assertEquals(setOf("NEW"), calls.awaitAll().toSet())
            assertEquals(1, renewals)
        }
    }

    @Test fun `7_60 8_7 9_1_B a stop during the renewal still saves the new token`() = runBlocking {
        val began = CompletableDeferred<Unit>()
        val go = CompletableDeferred<Unit>()
        val tokens = tokens { began.complete(Unit); go.await(); new }
        val call = async { tokens.get(false) }
        began.await()
        withTimeout(500) { call.cancelAndJoin() }
        assertEquals("OLD", saved?.accessToken)
        go.complete(Unit)
        withTimeout(2_000) { while (saved?.refreshToken != "R2") yield() }
        assertEquals("NEW", tokens.get(false))
        assertEquals(1, renewals)
    }

    @Test fun `7_59 only a final no signs out`() = runBlocking {
        for (failed in listOf(OauthTokenResult.Rejected("x", false), OauthTokenResult.Failed(ModelError.Network()))) {
            assertTrue(runCatching { tokens { failed }.get(false) }.exceptionOrNull() is ModelError)
            assertEquals(base, saved)
        }
        val error = runCatching { tokens { OauthTokenResult.Rejected("invalid_grant", true) }.get(false) }.exceptionOrNull()
        assertTrue(error is ModelError.SignInExpired)
        assertEquals(base.signedOut(), saved)
        assertTrue(runCatching { tokens().get(false) }.exceptionOrNull() is ModelError.SignInExpired)
        saved = null
        assertTrue(runCatching { tokens().get(false) }.exceptionOrNull() is ModelError.SignInExpired)
    }

    @Test fun `9_2_22 a token that still lasts is used when the renewal fails`() = runBlocking {
        for (failed in listOf(OauthTokenResult.Rejected("x", false), OauthTokenResult.Failed(ModelError.Network()), OauthTokenResult.Rejected("invalid_grant", true))) {
            saved = base.copy(expiresAtMs = 1_100_000)
            assertEquals("OLD", tokens { failed }.get(false))
            assertEquals(base.copy(expiresAtMs = 1_100_000), saved)
            assertTrue("the service has refused the old one", runCatching { tokens { failed }.get(true) }.isFailure)
        }
    }

    @Test fun `ChatGPT renews in the same way`() = runBlocking {
        var session: ChatGptSession? = ChatGptSession("app", "u", "", "OLD", "R1", "ID", 1_000_000, listOf(ChatGptAuth.PLAN_SCOPE))
        fun tokens(answer: Said) = ChatGptTokens(ChatGptAuth(Wire { _, _ -> answer }.http), { session }, { _, after -> session = after }, { 1_000_000 })
        assertEquals("NEW", tokens(says("""{"access_token":"NEW","refresh_token":"R2"}""")).get(false))
        assertEquals("R2" to "ID", session?.refreshToken to session?.idToken)
        session = session!!.copy(expiresAtMs = 0)
        assertTrue(runCatching { tokens(says("""{"access_token":"N3","refresh_token":"R3","scope":"openid"}""")).get(false) }.exceptionOrNull() is ModelError.ChatGptNotEligible)
        assertEquals("the new token is kept all the same", "R3", session?.refreshToken)
        session = session!!.copy(expiresAtMs = 0)
        assertTrue(runCatching { tokens(says("""{"error":"refresh_token_reused"}""", 400)).get(false) }.exceptionOrNull() is ModelError.SignInExpired)
        assertFalse(session!!.signedIn)
    }

    @Test fun `8_13 saved sign-ins of any age can be read`() {
        assertEquals(base, AccountSession.fromJson(base.toJson()))
        assertEquals(AccountSession("xai"), AccountSession.fromJson("""{"provider":"xai","later":1}"""))
        for (key in listOf(null, "", "sk-abc", "{", "[]")) {
            assertNull(AccountSession.fromJson(key))
            assertNull(ChatGptSession.fromJson(key))
        }
        assertFalse("OLD" in base.toString() || "R1" in base.toString())
    }
}
