package com.shlok.ezer.core.engine.mcpclient

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.random.Random
import com.shlok.ezer.core.cap.mcp.McpOAuth as OldOAuth
import com.shlok.ezer.core.cap.mcp.McpOAuthAttempt as OldAttempt
import com.shlok.ezer.core.cap.mcp.McpOAuthRegistration as OldRegistration
import com.shlok.ezer.core.cap.mcp.McpOAuthServer as OldServer
import com.shlok.ezer.core.cap.mcp.McpOAuthTokens as OldTokens

/** The same logins through the part in use and this one. Only the differences that are wanted may show. */
internal class McpOAuthOldNewTest {
    private val random = Random(20261225)
    private fun <T> List<T>.any1(): T = this[random.nextInt(size)]
    private fun chance(percent: Int) = random.nextInt(100) < percent
    private val login = LoginServer()
    @After fun down() = login.close()
    private val http = OkHttpClient()
    private val old = OldOAuth(http) { NOW }
    private val new = McpOAuth(http) { NOW }
    private val problems = mutableListOf<String>()
    private var compared = 0

    private suspend fun code(run: suspend () -> Any?): String = try { run().toString() } catch (e: IOException) { "network" } catch (e: Exception) { e.message.orEmpty() }

    private suspend fun check(input: String, wanted: Boolean, o: suspend () -> Any?, n: suspend () -> Any?, sameRequests: Boolean = true) {
        login.got.clear()
        val a = code(o)
        val before = login.got.toList()
        login.got.clear()
        val b = code(n)
        compared++
        if (wanted) return
        if (a != b) problems += "$input\n  old $a\n  new $b"
        else if (sameRequests && before != login.got.toList()) problems += "$input asks\n  old $before\n  new ${login.got}"
    }

    private fun report() = assertTrue("${problems.size} of $compared\n" + problems.take(12).joinToString("\n"), problems.isEmpty() && compared > 0)

    @Test fun loginServersAreFoundTheSame() = runBlocking {
        val b = login.base
        repeat(500) {
            login.pages.clear()
            // Wanted: junk does not end the search, an incomplete document neither, and a foreign resource is not taken over.
            var junk = false
            fun put(path: String, vararg texts: String) {
                if (chance(45)) return
                val text = texts.toList().any1()
                if (text in JUNK || "elsewhere.example/r" in text) junk = true
                login.page(path, text, if (chance(85)) 200 else listOf(404, 500, 302).any1())
            }
            val about = arrayOf("""{"resource":"$b/mcp/x","authorization_servers":["$b/as"],"scopes_supported":["a","b"]}""", """{"authorization_servers":["$b"]}""", """{"authorization_servers":["$b/as/"],"scopes_supported":[]}""",
                """{"authorization_servers":["http://evil.example/"]}""", """{"authorization_servers":[]}""", """{"resource":"https://elsewhere.example/r"}""", "<html>", "[]")
            put("/.well-known/oauth-protected-resource", *about)
            put("/.well-known/oauth-protected-resource/mcp/x", *about)
            if (chance(50)) login.pages["/mcp/x"] = { okhttp3.mockwebserver.MockResponse().setResponseCode(listOf(401, 401).any1()).setHeader("WWW-Authenticate", "Bearer resource_metadata=\"$b/meta\"") }
            put("/meta", *about)
            val docs = arrayOf(login.doc, login.doc, """{"authorization_endpoint":"$b/a","token_endpoint":"$b/t","scopes_supported":["z"]}""", """{"authorization_endpoint":"$b/a"}""", """{"token_endpoint":"$b/t"}""", """{"authorization_endpoint":"http://evil.example/a","token_endpoint":"$b/t"}""", "<html>")
            for (p in listOf("/.well-known/oauth-authorization-server", "/.well-known/oauth-authorization-server/as", "/.well-known/openid-configuration", "/.well-known/openid-configuration/as", "/as/.well-known/openid-configuration")) put(p, *docs)
            val incomplete = login.pages.values.any { p -> p().getBody()?.readUtf8().orEmpty().let { "authorization_endpoint" in it != "token_endpoint" in it } }
            val at = login.url(listOf("/mcp/x", "/mcp/x", "/", "/mcp/x/").any1())
            check("$at ${login.pages.map { (k, v) -> k + v().status + v().getBody()?.readUtf8() }}", junk || incomplete, { old.discover(at) }, { new.discover(at) })
        }
        report()
    }

    @Test fun registrationsAndTokensAreReadTheSame() = runBlocking {
        val value = listOf("\"x\"", "\"\"", "5", "null", "{\"a\":1}", "true", "\" \"")
        repeat(300) {
            fun field(name: String, values: List<String> = value) = if (chance(75)) ",\"$name\":${values.any1()}" else ""
            val status = if (chance(75)) 200 else listOf(201, 302, 400, 401, 500).any1()
            val url = login.url("/mcp")
            val oldServer = OldServer(login.url("/auth"), login.url("/token"), login.url("/reg"), url)
            val newServer = McpOAuthServer(login.url("/auth"), login.url("/token"), login.url("/reg"), url)
            val reg = """{"z":1${field("client_id")}${field("client_secret")}}"""
            login.page("/reg", reg, status)
            check("register $status $reg", "{\"a\":1}" in reg, { old.register(oldServer, "http://127.0.0.1:9/cb").run { listOf(clientId, clientSecret) } }, { new.register(newServer, "http://127.0.0.1:9/cb").run { listOf(clientId, clientSecret) } })
            val seconds = listOf("3600", "\"600\"", "91", "0", "-5", "null", "1.5", "60")
            val answer = if (chance(5)) "<html>" else """{"z":1${field("access_token")}${field("refresh_token")}${field("expires_in", seconds)}${field("error", listOf("\"invalid_grant\"", "\"no good\"", "{}"))}}"""
            login.page("/token", answer, status)
            // Wanted: a life of 180 s or less is not cut to nothing, and only a plain error code is quoted.
            val wanted = "\"expires_in\":60" in answer || "\"expires_in\":91" in answer || "no good" in answer
            // Wanted: an object in the place of a text has a code too. The old error shows a class name.
            val odd = "{\"a\":1}" in answer
            val secret = listOf(null, "sec").any1()
            val to = listOf(null, url).any1()
            // Wanted: the secret is sent at the exchange.
            check("exchange $status $answer", wanted || odd, { old.exchange(oldServer, OldRegistration("cid", secret), "co de", OldAttempt("s", "v", "http://r"), to) },
                { new.exchange(newServer, McpOAuthRegistration("cid", secret), "co de", McpOAuthAttempt("s", "v", "http://r"), to) }, sameRequests = secret == null)
            val refresh = listOf(null, "r", "").any1()
            val at = listOf("${login.base}/token", "${login.base}/token", "zz", "http://evil.example/t").any1()
            check("refresh $refresh $at $status $answer", wanted || odd, { old.refresh(OldTokens("o", refresh, 5, "cid", secret, at, to?.toString())) }, { new.refresh(McpOAuthTokens("o", refresh, 5, "cid", secret, at, to?.toString())) })
        }
        report()
    }

    @Test fun addressesAndCallbacksAreTheSame() = runBlocking {
        val ends: List<HttpUrl> = listOf("https://a.example/auth", "https://a.example/auth?x=1&scope=z", "http://localhost:3/a", "http://127.0.0.1/a", "http://[::1]/a", "http://a.example/a", "http://localhost.example/a").map { it.toHttpUrl() }
        repeat(400) {
            val end = ends.any1()
            val scope = listOf(null, "a b", "é&=", "").any1()
            val resource = listOf(null, "https://m.example/mcp?x=1").any1()?.toHttpUrlOrNull()
            val token = "https://a.example/t".toHttpUrl()
            val redirect = listOf("http://127.0.0.1:9/cb", "ezer://cb?x=1").any1()
            // Wanted: an address without https is refused here too, not only when it is found.
            val open = end.host == "a.example" && !end.isHttps || end.host == "localhost.example"
            check("$end $scope $resource", open, { old.authorizeUrl(OldServer(end, token, null, resource, scope), OldRegistration("c d", "s"), OldAttempt("st", "ver", redirect), resource) },
                { new.authorizeUrl(McpOAuthServer(end, token, null, resource, scope), McpOAuthRegistration("c d", "s"), McpOAuthAttempt("st", "ver", redirect), resource) })
            val params = buildMap {
                if (chance(80)) put("state", listOf("st", "st", "st", "x", "").any1())
                if (chance(50)) put("code", listOf("c", "", " ").any1())
                if (chance(50)) put("error", listOf("access_denied", "", "e".repeat(60), "a b").any1())
            }
            // Wanted: an empty error counts as none.
            check("callback $params", params["error"] == "", { old.readCallbackError(params, OldAttempt("st", "v", "r"))?.message }, { new.readCallbackError(params, McpOAuthAttempt("st", "v", "r"))?.message })
            check("code $params", false, { old.readCode(params, OldAttempt("st", "v", "r")) }, { new.readCode(params, McpOAuthAttempt("st", "v", "r")) })
            assertEquals(OldAttempt("st", "$it", "r").challenge, McpOAuthAttempt("st", "$it", "r").challenge)
        }
        report()
    }

    private companion object {
        const val NOW = 1_000_000L
        val JUNK = setOf("<html>", "[]")
    }
}
