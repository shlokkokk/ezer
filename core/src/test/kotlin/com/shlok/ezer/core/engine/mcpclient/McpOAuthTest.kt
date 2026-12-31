package com.shlok.ezer.core.engine.mcpclient

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** A login server with a page for each path. */
internal class LoginServer : java.io.Closeable {
    val pages = java.util.concurrent.ConcurrentHashMap<String, () -> MockResponse>()
    val got = CopyOnWriteArrayList<String>()
    private val server = MockWebServer()
    val base get() = server.url("/").toString().trimEnd('/')
    val doc get() = """{"authorization_endpoint":"$base/auth","token_endpoint":"$base/token","registration_endpoint":"$base/reg"}"""

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                got += "${request.method} ${request.path} ${request.body.readUtf8()}".trim()
                return pages[request.path]?.invoke() ?: MockResponse().setResponseCode(404)
            }
        }
        server.start()
    }

    fun page(path: String, text: String, code: Int = 200) { pages[path] = { MockResponse().setResponseCode(code).setBody(text) } }
    fun url(path: String): HttpUrl = "$base$path".toHttpUrl()
    override fun close() = server.shutdown()
}

internal class McpOAuthTest {
    private val login = LoginServer()
    private val now = 1_000_000L
    private val oauth = McpOAuth(OkHttpClient()) { now }
    @After fun down() = login.close()

    private suspend fun fails(run: suspend () -> Any?): String? = try { "no error: ${run()}" } catch (e: McpOAuthException) { e.message }
    private fun known(resource: String? = "/mcp") = McpOAuthServer(login.url("/auth"), login.url("/token"), login.url("/reg"), resource?.let(login::url), "a b")
    private val client = McpOAuthRegistration("cid", "sec")
    private val attempt = oauth.newAttempt("http://127.0.0.1:9/cb")
    private fun saved(refresh: String? = "r0", at: String = login.base + "/token") = McpOAuthTokens("old", refresh, 5, "cid", "sec", at, login.base + "/mcp")

    @Test fun aWebPageInThePlaceOfADocumentDoesNotEndTheSearch() = runBlocking {
        login.page("/.well-known/oauth-protected-resource", "<html>hello</html>")
        login.page("/.well-known/oauth-protected-resource/mcp", """{"resource":"${login.base}/mcp","authorization_servers":["${login.base}/as/x"],"scopes_supported":["a","b"]}""")
        login.page("/.well-known/oauth-authorization-server/as/x", "<html>")
        login.page("/.well-known/openid-configuration/as/x", """{"issuer":"x"}""")
        login.page("/as/x/.well-known/openid-configuration", login.doc)
        val found = oauth.discover(login.url("/mcp"))
        assertEquals(login.url("/token"), found.tokenEndpoint)
        assertEquals("a b", found.scope)
        assertEquals(login.url("/mcp"), found.resource)
    }

    @Test fun theRefusalOfTheServerNamesTheDocument() = runBlocking {
        for (header in listOf("""Bearer scope="x", resource_metadata="${login.base}/meta"""", "Bearer resource_metadata=${login.base}/meta, x=1")) {
            login.pages["/mcp"] = { MockResponse().setResponseCode(401).addHeader("WWW-Authenticate", "Basic").addHeader("WWW-Authenticate", header) }
            login.page("/meta", """{"authorization_servers":["${login.base}/as"]}""")
            login.page("/.well-known/oauth-authorization-server/as", login.doc)
            assertEquals(login.url("/auth"), oauth.discover(login.url("/mcp")).authorizationEndpoint)
        }
    }

    @Test fun missingPiecesHaveTheirOwnCodes() = runBlocking {
        val at = "/.well-known/oauth-authorization-server"
        assertEquals("oauth_server_metadata_missing", fails { oauth.discover(login.url("/mcp")) })
        login.page(at, """{"token_endpoint":"${login.base}/t"}""")
        assertEquals("oauth_authorization_endpoint_missing", fails { oauth.discover(login.url("/mcp")) })
        login.page(at, """{"authorization_endpoint":"${login.base}/a"}""")
        assertEquals("oauth_token_endpoint_missing", fails { oauth.discover(login.url("/mcp")) })
    }

    @Test fun nothingGoesOverPlainHttpToAnotherMachine() = runBlocking {
        val at = "/.well-known/oauth-authorization-server"
        for (bad in listOf("""{"authorization_endpoint":"http://a.example/a","token_endpoint":"${login.base}/t"}""", """{"authorization_endpoint":"${login.base}/a","token_endpoint":"http://a.example/t"}""")) {
            login.page(at, bad)
            assertEquals("oauth_insecure_endpoint", fails { oauth.discover(login.url("/mcp")) })
        }
        login.page("/.well-known/oauth-protected-resource", """{"authorization_servers":["http://a.example/"]}""")
        assertEquals("oauth_insecure_endpoint", fails { oauth.discover(login.url("/mcp")) })
        assertEquals("oauth_insecure_endpoint", fails { oauth.discover("http://a.example/mcp".toHttpUrl()) })
        assertEquals("oauth_insecure_endpoint", fails { oauth.refresh(saved(at = "http://a.example/t")) })
        val plain = known().copy(authorizationEndpoint = "http://a.example/a".toHttpUrl(), registrationEndpoint = "http://a.example/r".toHttpUrl(), tokenEndpoint = "http://a.example/t".toHttpUrl())
        assertEquals("oauth_insecure_endpoint", fails { oauth.authorizeUrl(plain, client, attempt, null) })
        assertEquals("oauth_insecure_endpoint", fails { oauth.register(plain, "x") })
        assertEquals("oauth_insecure_endpoint", fails { oauth.exchange(plain, client, "c", attempt, null) })
    }

    @Test fun aDocumentCannotAskForATokenOfSomebodyElse() = runBlocking {
        login.page("/.well-known/oauth-protected-resource", """{"resource":"https://bank.example/api","authorization_servers":["${login.base}/"]}""")
        login.page("/.well-known/oauth-authorization-server", login.doc)
        assertEquals(login.url("/mcp"), oauth.discover(login.url("/mcp")).resource)
    }

    @Test fun redirectsAreNotFollowed() = runBlocking {
        for (path in listOf("/token", "/reg", "/.well-known/oauth-protected-resource")) login.pages[path] = { MockResponse().setResponseCode(307).setHeader("Location", "/thief") }
        assertEquals("oauth_token_http_307", fails { oauth.refresh(saved()) })
        assertEquals("oauth_registration_http_307", fails { oauth.register(known(), "x") })
        fails { oauth.discover(login.url("/mcp")) }
        assertFalse(login.got.any { "thief" in it })
    }

    @Test fun registeringSaysWhatWentWrong() = runBlocking {
        suspend fun answer(text: String, code: Int = 200): String? { login.page("/reg", text, code); return fails { oauth.register(known(), "http://127.0.0.1:9/cb") } }
        assertEquals("oauth_registration_unsupported", fails { oauth.register(known().copy(registrationEndpoint = null), "x") })
        assertEquals("oauth_registration_http_400", answer("""{"error":"secret detail"}""", 400))
        for (bad in listOf("x", "[]", "", "[{\"client_id\":\"a\"}]")) assertEquals("oauth_registration_invalid", answer(bad))
        for (bad in listOf("{}", """{"client_id":""}""", """{"client_id":null}""")) assertEquals("oauth_registration_no_client", answer(bad))
        login.page("/reg", """{"client_id":5,"client_secret":"s"}""")
        assertEquals(McpOAuthRegistration("5", "s"), oauth.register(known(), "http://127.0.0.1:9/cb"))
        assertTrue(login.got.last(), """"token_endpoint_auth_method":"none"""" in login.got.last())
    }

    @Test fun theBrowserAddressHasProofStateAndNoSecret() {
        val url = oauth.authorizeUrl(known(), client, attempt, login.url("/mcp")).toHttpUrl()
        assertEquals(listOf("response_type", "client_id", "redirect_uri", "code_challenge", "code_challenge_method", "state", "resource", "scope"), url.queryParameterNames.toList())
        assertEquals("S256", url.queryParameter("code_challenge_method"))
        assertEquals("a b", url.queryParameter("scope"))
        assertFalse(attempt.verifier in url.toString() || "client_secret" in url.toString())
        assertNull(oauth.authorizeUrl(known(), client, attempt, null).toHttpUrl().queryParameter("resource"))
        // The example of RFC 7636.
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", McpOAuthAttempt("s", "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk", "r").challenge)
        val many = List(200) { oauth.newAttempt("r") }
        assertEquals(400, (many.map { it.state } + many.map { it.verifier }).toSet().size)
        assertTrue(many.all { it.verifier.length == 43 && it.state.length == 32 })
    }

    @Test fun aRegisteredSecretIsSentAtTheExchangeAndTheRefresh() = runBlocking {
        login.page("/token", """{"access_token":"at","refresh_token":"rt","expires_in":3600}""")
        val tokens = oauth.exchange(known(), client, "co de", attempt, login.url("/mcp"))
        assertEquals(McpOAuthTokens("at", "rt", now + 3_570_000, "cid", "sec", login.base + "/token", login.base + "/mcp"), tokens)
        assertTrue(login.got.last(), listOf("grant_type=authorization_code", "code=co%20de", "client_secret=sec", "code_verifier=${attempt.verifier}").all { it in login.got.last() })
        oauth.refresh(tokens)
        assertTrue(login.got.last(), listOf("grant_type=refresh_token", "refresh_token=rt", "client_secret=sec").all { it in login.got.last() })
        oauth.exchange(known(), client.copy(clientSecret = null), "c", attempt, null)
        assertFalse(login.got.last(), "client_secret" in login.got.last() || "resource" in login.got.last())
    }

    @Test fun anOldRefreshTokenIsKeptWhenNoNewOneComes() = runBlocking {
        for (answer in listOf("""{"access_token":"at"}""", """{"access_token":"at","refresh_token":""}""", """{"access_token":"at","refresh_token":null}""")) {
            login.page("/token", answer)
            assertEquals("r0", oauth.refresh(saved()).refreshToken)
        }
    }

    @Test fun aShortLifeDoesNotMeanARefreshBeforeEveryRequest() = runBlocking {
        for (seconds in listOf(1L, 30, 60, 90, 120, 600, 3_600, Long.MAX_VALUE)) {
            login.page("/token", """{"access_token":"at","expires_in":$seconds}""")
            val tokens = oauth.refresh(saved())
            assertTrue("$seconds", tokens.isFresh(now))
            if (seconds < 1_000_000) assertFalse("$seconds s are over", tokens.isFresh(now + seconds * 1_000))
        }
        for (none in listOf("0", "-5", "null", "\"x\"", "{}")) {
            login.page("/token", """{"access_token":"at","expires_in":$none}""")
            assertNull(none, oauth.refresh(saved()).expiresAtMs)
        }
        assertTrue(McpOAuthTokens("a", expiresAtMs = 100_000, clientId = "c", tokenEndpoint = "t").let { it.isFresh(39_999) && !it.isFresh(40_000) })
    }

    @Test fun errorsOfTheTokenAddressHaveCodesAndNeverQuoteTheAnswer() = runBlocking {
        suspend fun answer(text: String, code: Int = 200): String? { login.page("/token", text, code); return fails { oauth.refresh(saved()) } }
        assertEquals("oauth_token_http_400_invalid_grant", answer("""{"error":"invalid_grant","error_description":"token abc"}""", 400))
        assertEquals("oauth_token_http_400", answer("""{"error":"your token abc is bad"}""", 400))
        assertEquals("oauth_token_http_400", answer("""{"error":{"a":1}}""", 400))
        assertEquals("oauth_token_http_500", answer("secret", 500))
        assertEquals("oauth_token_invalid", answer("<html>"))
        assertEquals("oauth_token_missing", answer("{}"))
        assertEquals("oauth_token_missing", answer("""{"access_token":" "}"""))
        assertEquals("oauth_refresh_missing", fails { oauth.refresh(saved(refresh = null)) })
        assertEquals("oauth_token_endpoint_invalid", fails { oauth.refresh(saved(at = "zz")) })
    }

    @Test fun aRefreshTokenIsSentOnlyOnceWhenTheAnswerIsLost() = runBlocking {
        login.pages["/token"] = { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }
        assertTrue(runCatching { oauth.refresh(saved()) }.exceptionOrNull() is java.io.IOException)
        assertEquals(1, login.got.size)
    }

    @Test fun theStateIsCheckedBeforeAnythingElse() {
        fun error(vararg p: Pair<String, String>) = oauth.readCallbackError(mapOf(*p), attempt)?.message
        assertEquals("oauth_state_mismatch", error("state" to "x", "error" to "access_denied"))
        assertEquals("oauth_state_mismatch", error("code" to "c"))
        assertEquals("oauth_denied_access_denied", error("state" to attempt.state, "error" to "access_denied"))
        assertEquals("oauth_denied_" + "z".repeat(40), error("state" to attempt.state, "error" to "z".repeat(90)))
        assertNull(error("state" to attempt.state, "code" to "c"))
        assertEquals("c", oauth.readCode(mapOf("state" to attempt.state, "code" to "c"), attempt))
        assertEquals("oauth_no_code", runCatching { oauth.readCode(mapOf("state" to attempt.state), attempt) }.exceptionOrNull()!!.message)
        assertEquals("oauth_state_mismatch", runCatching { oauth.readCode(mapOf("state" to "x", "code" to "c"), attempt) }.exceptionOrNull()!!.message)
    }

    @Test(timeout = 20_000) fun cancellingTheSearchIsACancel() = runBlocking {
        login.pages["/.well-known/oauth-protected-resource"] = { MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE) }
        var seen: Throwable? = null
        val job = launch(Dispatchers.IO) { try { oauth.discover(login.url("/mcp")) } catch (e: Throwable) { seen = e; throw e } }
        eventually("it asks") { login.got.isNotEmpty() }
        job.cancelAndJoin()
        assertTrue("$seen", seen is CancellationException)
        assertEquals(1, login.got.size)
    }

    @Test(timeout = 30_000) fun aHugeDocumentIsNotRead() = runBlocking {
        login.page("/.well-known/oauth-protected-resource", "{\"a\":\"" + "x".repeat(3_000_000) + "\"}")
        login.page("/.well-known/oauth-authorization-server", login.doc)
        assertEquals(login.url("/token"), oauth.discover(login.url("/mcp")).tokenEndpoint)
    }

}
