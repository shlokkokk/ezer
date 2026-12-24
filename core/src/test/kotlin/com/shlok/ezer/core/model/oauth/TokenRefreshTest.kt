package com.shlok.ezer.core.model.oauth

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class TokenRefreshTest {
    @Test fun stoppingATaskDuringARefreshKeepsTheNewToken() = runTest {
        var stored = AccountSession("xai", accessToken = "old", refreshToken = "once", expiresAtMs = 0)
        val asked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        var refreshes = 0
        val tokens = AccountTokens(
            account = "xAI",
            refresh = {
                refreshes++
                asked.complete(Unit)
                answer.await()
                OauthTokenResult.Ok(OauthTokens("new", "next"))
            },
            load = { stored },
            save = { _, next -> stored = next },
            now = { 1_000 },
        )
        val task = launch { tokens.get(fresh = false) }
        asked.await()
        task.cancelAndJoin()
        answer.complete(Unit)
        assertEquals("new", tokens.get(fresh = false))
        assertEquals("next", stored.refreshToken)
        assertEquals("The one-time token is not sent twice", 1, refreshes)
    }

    @Test fun oneOddAnswerDoesNotEndASignIn() = runTest {
        val grant = DeviceGrant(DeviceChallenge("U", "https://x", null, 600, 1), "d")
        val odd = DevicePoll.Rejected("http_403", terminal = false)
        val answers = ArrayDeque(listOf(odd, odd, DevicePoll.Pending, odd, DevicePoll.Tokens(OauthTokens("ok"))))
        var now = 0L
        assertEquals("ok", awaitDeviceGrant(grant, now = { now }, sleep = { now += it }) { answers.removeFirst() }.accessToken)
        val failure = runCatching { awaitDeviceGrant(grant, now = { now }, sleep = { now += it }) { odd } }.exceptionOrNull()
        assertEquals(AccountSignInFailure.Rejected, (failure as AccountSignInException).reason)
    }
}
