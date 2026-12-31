package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.chatgpt.SignInException
import com.shlok.ezer.core.model.chatgpt.SignInFailure
import com.shlok.ezer.core.model.oauth.AccountSignInException
import com.shlok.ezer.core.model.oauth.AccountSignInFailure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Socket
import java.util.Collections

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SignInTest {
    private val now = 1_000_000_000L
    private val pages = Collections.synchronizedList(ArrayList<String>())
    private val registered = Collections.synchronizedList(ArrayList<String>())
    private val all = "openid ${ChatGptAuth.PLAN_SCOPE}"

    private fun claims(nonce: String, change: Map<String, String?> = emptyMap()): String =
        (mapOf("iss" to "\"https://auth.openai.com\"", "aud" to "\"app\"", "sub" to "\"u\"", "email" to "\"u@x.example\"", "nonce" to "\"$nonce\"", "exp" to "${now / 1_000 + 600}") + change).filterValues { it != null }.entries.joinToString(",", "{", "}") { "\"${it.key}\":${it.value}" }

    /** Runs a sign-in in which the browser comes back with [queries], in which `STATE` stands for the right one. */
    private fun signIn(vararg queries: String, clientId: String? = "app", token: Said? = null, scope: String = all, timeoutMs: Long = 5_000, finishMs: Long = 20_000, slowMs: Long = 0): Result<ChatGptSession> = runBlocking {
        var nonce = ""
        val wire = Wire { asked, _ ->
            if (asked.path.endsWith("jwks.json")) says(Issuer.keys) else {
                Thread.sleep(slowMs)
                token ?: says("""{"access_token":"AT","refresh_token":"RT","expires_in":3600,"scope":"$scope","id_token":"${Issuer.token(claims(nonce))}"}""")
            }
        }
        var browser: Job? = null
        val outer: CoroutineScope = this
        val result = runCatching {
            signInWithChatGpt(ChatGptAuth(wire.http, now = { now }), "HOST", clientId, null, { url ->
                val page: HttpUrl = url.toHttpUrl()
                nonce = page.queryParameter("nonce")!!
                val port = page.queryParameter("redirect_uri")!!.toHttpUrl().port
                browser = outer.launch(Dispatchers.IO) { for (query in queries) pages += browse(port, query.replace("STATE", page.queryParameter("state")!!)) }
            }, { registered += it }, { error -> "PAGE ${error?.reason}" }, timeoutMs, finishMs, { now })
        }
        browser?.join()
        result
    }
    private fun reason(result: Result<*>) = (result.exceptionOrNull() as? SignInException)?.reason

    @Test fun `a sign-in`() {
        val session = signIn("/auth/callback?code=C&state=STATE&client_id=app", clientId = null).getOrThrow()
        assertEquals(ChatGptSession("app", "u", "u@x.example", "AT", "RT", session.idToken, now + 3_600_000, all.split(' ')), session)
        assertEquals(listOf("app"), registered)
        assertTrue(pages.single().endsWith("PAGE null"))
        assertFalse("AT" in session.toString() || "RT" in session.toString())
    }

    @Test fun `7_62 strange visitors do not end the waiting`() {
        assertTrue(signIn("/favicon.ico", "/auth/callback", "/auth/callback?code=C&state=old", "/auth/callback?error=access_denied&state=old", "/auth/callback?code=C&state=STATE").isSuccess)
        assertEquals(listOf("404", "400", "400", "400", "200"), pages.map { it.substring(9, 12) })
    }

    @Test fun `7_61 all ways to fail have their name`() {
        val back = "/auth/callback?code=C&state=STATE"
        assertEquals(SignInFailure.Denied, reason(signIn("/auth/callback?error=access_denied&state=STATE")))
        assertEquals(SignInFailure.Region, reason(signIn("/auth/callback?error=unsupported_country&state=STATE")))
        assertEquals(SignInFailure.ClientMismatch, reason(signIn("$back&client_id=other")))
        assertEquals(SignInFailure.NoClientId, reason(signIn(back, clientId = null)))
        assertEquals(SignInFailure.Blocked, reason(signIn(back, token = says("<html>", 403))))
        assertEquals(SignInFailure.CodeExpired, reason(signIn(back, token = says("""{"error":"invalid_grant"}""", 400))))
        assertEquals(SignInFailure.Region, reason(signIn(back, token = says("""{"error":{"code":"unsupported_country_region_territory"}}""", 403))))
        assertEquals(SignInFailure.Network, reason(signIn(back, token = says("", 500))))
        assertEquals(SignInFailure.NoPlanScope, reason(signIn(back, scope = "openid")))
        assertTrue(pages.all { "200 OK" in it && "PAGE null" !in it })
    }

    @Test fun `7_63 a slow service and a user who never comes`() {
        val begin = System.nanoTime()
        assertEquals(SignInFailure.Network, reason(signIn("/auth/callback?code=C&state=STATE", finishMs = 100, slowMs = 2_000)))
        assertTrue(pages.single().endsWith("PAGE Network"))
        assertTrue((System.nanoTime() - begin) / 1_000_000 < 1_500)
        assertEquals(SignInFailure.TimedOut, reason(signIn(timeoutMs = 50)))
    }

    @Test fun `9_3_6 silent and endless connections block nobody`() = runBlocking {
        LoopbackCallback.open().use { callback ->
            val silent = List(5) { Socket("127.0.0.1", callback.port) }
            silent[0].getOutputStream().write("GET /auth/callback?code=1".toByteArray())
            val endless = launch(Dispatchers.IO) { runCatching { Socket("127.0.0.1", callback.port).use { s -> while (true) s.getOutputStream().write("x: y\r\n".toByteArray()) } } }
            val waiting = async { callback.await(4_000, { "code" in it }) { "PAGE" } }
            val begin = System.nanoTime()
            launch(Dispatchers.IO) { browse(callback.port, "/auth/callback?code=2&x=a%20b+c%zz") }
            assertEquals(mapOf("code" to "2", "x" to "a%20b+c%zz"), waiting.await())
            assertTrue((System.nanoTime() - begin) / 1_000_000 < 2_000)
            endless.join()
            silent.forEach { it.close() }
        }
    }

    @Test fun `the port is closed after the end, also after a stop`() = runBlocking {
        val callback = LoopbackCallback.open()
        fun known() = callback.port in com.shlok.ezer.core.engine.device.OwnListeningPortsRegistry.snapshot()
        assertTrue("a search for adb leaves it alone", known())
        val waiting = launch { callback.await(60_000) { "" } }
        delay(50)
        waiting.cancelAndJoin()
        assertTrue(!known())
        assertTrue(runCatching { Socket("127.0.0.1", callback.port).close() }.isFailure)
    }

    @Test fun `an id token is checked`() = runBlocking {
        suspend fun check(change: Map<String, String?> = emptyMap(), head: String? = null, keys: Said = says(Issuer.keys), twist: (String) -> String = { it }): String? {
            val token = twist(if (head == null) Issuer.token(claims("N", change)) else Issuer.token(claims("N", change), head))
            return (runCatching { ChatGptAuth(Wire { _, _ -> keys }.http, now = { now }).verifyIdToken(token, "app", "N") }.exceptionOrNull() as SignInException?)?.reason?.name
        }
        val second = now / 1_000
        for (good in listOf(emptyMap(), mapOf("aud" to """["x","app"]"""), mapOf("exp" to "${second - 119}"), mapOf("iat" to "${second + 119}"), mapOf("exp" to "${second + 5}.5"))) assertNull("$good", check(good))
        for (bad in listOf(mapOf("aud" to "\"x\""), mapOf("iss" to "\"https://evil.example\""), mapOf("nonce" to "\"M\""), mapOf("nonce" to null), mapOf("exp" to "${second - 121}"), mapOf("exp" to null), mapOf("sub" to null), mapOf("nbf" to "${second + 90_000}")))
            assertEquals("$bad", "IdToken", check(bad))
        for (head in listOf("""{"alg":"none"}""", """{"alg":"HS256","kid":"k1"}""", """{"alg":"RS256","kid":"k2"}""")) assertEquals(head, "IdToken", check(head = head))
        assertEquals("IdToken", check { it.dropLast(8) + "AAAAAAAA" })
        assertEquals("IdToken", check { it.substringBeforeLast('.') })
        assertEquals("IdToken", check(keys = says("", 500)))
    }

    // xAI and OpenRouter

    private fun discovery(change: (String) -> String = { it }) =
        says(change("""{"issuer":"https://auth.x.ai","device_authorization_endpoint":"https://auth.x.ai/d","token_endpoint":"https://auth.x.ai/t","userinfo_endpoint":"https://auth.x.ai/u"}"""))
    private val device = """{"device_code":"DC","user_code":"UC","verification_uri":"https://accounts.x.ai/v","expires_in":60,"interval":5}"""

    private fun xai(poll: (Int) -> Said, found: Said = discovery(), start: String = device): Triple<Result<AccountSession>, Wire, String?> {
        var polls = 0
        var opened: String? = null
        val wire = Wire { asked, _ -> when { asked.path.endsWith("configuration") -> found; asked.path == "/d" -> says(start); asked.path == "/t" -> poll(polls++); else -> says("""{"sub":"u","email":"u@x.example"}""") } }
        var result: Result<AccountSession>? = null
        runTest { result = runCatching { XaiAuth(wire.http, now = { testScheduler.currentTime }).signIn({ opened = it }, {}) } }
        return Triple(result!!, wire, opened)
    }
    private val token = says("""{"access_token":"AT","refresh_token":"RT","scope":"openid api:access"}""")
    private fun why(result: Result<*>) = (result.exceptionOrNull() as? AccountSignInException)?.reason

    @Test fun `7_64 one odd answer does not end the sign-in, three in a row do`() {
        val pending = says("""{"error":"authorization_pending"}""", 400)
        val (good, wire, opened) = xai({ n -> listOf(pending, says("", 500), says("<html>"), pending, says("""{"error":"slow_down"}""", 400), token)[n] })
        assertEquals("u@x.example", good.getOrThrow().label)
        assertEquals("https://accounts.x.ai/v", opened)
        assertEquals(6, wire.asked.count { it.path == "/t" })
        assertEquals(AccountSignInFailure.Network, why(xai({ says("", 500) }).first))
        assertEquals(3, xai({ says("", 500) }).second.asked.count { it.path == "/t" })
        assertEquals(AccountSignInFailure.Rejected, why(xai({ says("<html>") }).first))
        assertEquals(AccountSignInFailure.Denied, why(xai({ says("""{"error":"access_denied"}""", 400) }).first))
        assertEquals(AccountSignInFailure.TimedOut, why(xai({ pending }).first))
        assertEquals(AccountSignInFailure.NoSubscription, why(xai({ says("""{"access_token":"AT","scope":"openid"}""") }).first))
    }

    @Test fun `7_65 8_3 addresses that only look right are refused before any request`() {
        for (evil in listOf("https://auth.x.ai@evil.example/t", "https://evil.example/t", "http://auth.x.ai/t", "https://auth.x.ai.evil.example/t", "https://user@auth.x.ai/t")) {
            val (result, wire, _) = xai({ token }, discovery { it.replace("https://auth.x.ai/t", evil) })
            assertEquals(evil, AccountSignInFailure.BadIssuer, why(result))
            assertEquals(evil, 1, wire.asked.size)
        }
        assertEquals(AccountSignInFailure.BadIssuer, why(xai({ token }, discovery { it.replace("\"issuer\":\"https://auth.x.ai\"", "\"issuer\":\"https://evil.example\"") }).first))
        assertEquals("https://accounts.x.ai/oauth2/device", xai({ token }, start = device.replace("accounts.x.ai", "evil.example")).third)
    }

    @Test fun `7_66 errors of OpenRouter hold no text of the answer`() = runBlocking {
        val wanted = mapOf(400 to AccountSignInFailure.Rejected, 403 to AccountSignInFailure.Expired, 429 to AccountSignInFailure.Network, 500 to AccountSignInFailure.Network)
        for ((status, reason) in wanted) {
            val auth = OpenRouterAuth(Wire { _, _ -> says("""{"error":"SECRET"}""", status) }.http)
            val error = runCatching { auth.exchange("C", auth.newAttempt("http://localhost:1/auth/callback")) }.exceptionOrNull() as AccountSignInException
            assertEquals(reason, error.reason)
            assertFalse("SECRET" in error.toString())
        }
        var pagesOf = ""
        val key = signInWithOpenRouter(OpenRouterAuth(Wire { _, _ -> says("""{"key":"sk-1"}""") }.http), { url ->
            val address = url.toHttpUrl()
            launch(Dispatchers.IO) { pagesOf = browse(address.queryParameter("callback_url")!!.toHttpUrl().port, "/auth/callback?code=C&state=${address.queryParameter("state")}") }
        }, { "PAGE $it" })
        assertEquals("sk-1", key)
    }

    @Test fun `a second tab with another state is not this sign-in`() {
        val auth = OpenRouterAuth(testHttp)
        val attempt = auth.newAttempt("http://localhost:1/auth/callback")
        assertTrue(auth.accepts(mapOf("state" to attempt.state), attempt))
        assertTrue(auth.accepts(mapOf("error" to "access_denied"), attempt))
        assertFalse(auth.accepts(mapOf("error" to "access_denied", "state" to "other"), attempt))
        assertFalse(auth.accepts(mapOf("code" to "C"), attempt))
    }
}
