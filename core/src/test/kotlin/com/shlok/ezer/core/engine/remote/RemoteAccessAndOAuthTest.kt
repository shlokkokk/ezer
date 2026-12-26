package com.shlok.ezer.core.engine.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class RemoteAccessAndOAuthTest {
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val lan = InetAddress.getByName("192.168.1.10")
    private val anyLocal = InetAddress.getByName("0.0.0.0")

    private fun req(
        method: String = "GET",
        path: String = "/api/v1",
        token: String? = null,
        remote: InetAddress = loopback,
        origin: String? = null,
        query: String = "",
        body: String = "",
        source: String = remote.hostAddress ?: "?",
    ): HttpRequest {
        val headers = linkedMapOf<String, String>()
        if (token != null) headers["Authorization"] = "Bearer $token"
        if (origin != null) headers["Origin"] = origin
        return HttpRequest(method, path, headers, body.toByteArray(StandardCharsets.UTF_8), remote, query, source)
    }

    @Test
    fun originHeaderAlwaysRejectedWith403() {
        val access = RemoteAccess(token = { "net-secret" })
        val v = access.check(req(token = "net-secret", origin = "https://evil.example"))
        assertTrue(v is RemoteAccess.Verdict.Reject)
        assertEquals(403, (v as RemoteAccess.Verdict.Reject).status)
    }

    @Test
    fun usbTokenOnlyAllowedFromLoopback() {
        val access = RemoteAccess(token = { "net-secret" }, loopbackToken = { "usb-secret" })
        val ok = access.check(req(token = "usb-secret", remote = loopback))
        assertTrue(ok is RemoteAccess.Verdict.Pass && ok.owner == RemoteOwnership.USB)

        val fromLan = access.check(req(token = "usb-secret", remote = lan))
        assertEquals(401, (fromLan as RemoteAccess.Verdict.Reject).status)

        val fromRelay = access.check(req(token = "usb-secret", remote = anyLocal, source = "relay|1.2.3.4"))
        assertEquals(401, (fromRelay as RemoteAccess.Verdict.Reject).status)
    }

    @Test
    fun lockoutBlocksEvenValidTokenAndExpiresAfterLockMs() {
        var now = 1_000L
        val access = RemoteAccess(token = { "good" }, clock = { now }, maxFailures = 5, windowMs = 60_000L, lockMs = 60_000L)
        repeat(5) {
            val r = access.check(req(token = "bad", remote = lan))
            assertEquals(401, (r as RemoteAccess.Verdict.Reject).status)
        }
        val locked = access.check(req(token = "good", remote = lan)) as RemoteAccess.Verdict.Reject
        assertEquals(429, locked.status)
        assertEquals("60", locked.headers["Retry-After"])

        now += 60_001L
        val after = access.check(req(token = "good", remote = lan))
        assertTrue(after is RemoteAccess.Verdict.Pass)
    }

    @Test
    fun privateAddressChecksAllRanges() {
        assertTrue(RemoteAccess.privateAddress(InetAddress.getByName("127.0.0.1")))
        assertTrue(RemoteAccess.privateAddress(InetAddress.getByName("10.0.0.5")))
        assertTrue(RemoteAccess.privateAddress(InetAddress.getByName("172.16.0.1")))
        assertTrue(RemoteAccess.privateAddress(InetAddress.getByName("192.168.1.1")))
        assertTrue(RemoteAccess.privateAddress(InetAddress.getByName("100.64.0.1")))
        assertTrue(RemoteAccess.privateAddress(InetAddress.getByName("169.254.1.2")))
        assertTrue(RemoteAccess.privateAddress(InetAddress.getByName("fc00::1")))
        assertTrue(RemoteAccess.privateAddress(InetAddress.getByName("fe80::1")))
        assertFalse(RemoteAccess.privateAddress(InetAddress.getByName("8.8.8.8")))
        assertFalse(RemoteAccess.privateAddress(InetAddress.getByName("172.32.0.1")))
    }

    @Test
    fun oauthFullFlowCodeReuseWrongVerifierExpiredCodeAndBug5Bug6Bug13() {
        var now = 10_000L
        var saved: String? = null
        val oauth = RemoteOAuth(
            issuer = { "https://ezer.example" },
            resourcePath = "/mcp",
            load = { saved },
            save = { saved = it },
            clock = { now },
            random = SecureRandom(ByteArray(16) { 7 }),
        )
        // Register
        val regResp = oauth.handle(req(
            method = "POST",
            path = RemoteOAuth.REGISTER,
            body = """{"client_name":"Test Client","redirect_uris":["https://client.example/cb"]}""",
        ))!!
        assertEquals(201, regResp.status)
        val clientId = Json.parseToJsonElement(regResp.body.toString(Charsets.UTF_8))
            .jsonObject["client_id"]!!.jsonPrimitive.content

        val verifier = "a".repeat(48)
        val challenge = RemoteOAuth.s256(verifier)

        // GET authorize page should not contain CJK font names (Bug 13)
        val getAuth = oauth.handle(req(
            method = "GET",
            path = RemoteOAuth.AUTHORIZE,
            query = "client_id=$clientId&redirect_uri=${enc("https://client.example/cb")}&response_type=code&code_challenge=$challenge&code_challenge_method=S256&state=xyz",
        ))!!
        assertEquals(200, getAuth.status)
        val html = getAuth.body.toString(Charsets.UTF_8)
        assertFalse(html.contains("PingFang"))
        assertFalse(html.contains("Noto Sans SC"))

        // Bug 6: duplicate form field rejected with 400
        val dupForm = oauth.handle(req(
            method = "POST",
            path = RemoteOAuth.AUTHORIZE,
            body = "client_id=$clientId&client_id=$clientId&action=allow&code=${oauth.code.value}",
        ))!!
        assertEquals(400, dupForm.status)

        // Allow with spaces inside 6-digit code
        val c = oauth.code.value
        val spaced = c.substring(0, 3) + " " + c.substring(3)
        val postAuth = oauth.handle(req(
            method = "POST",
            path = RemoteOAuth.AUTHORIZE,
            body = "client_id=$clientId&redirect_uri=${enc("https://client.example/cb")}&response_type=code&code_challenge=$challenge&code_challenge_method=S256&state=xyz&action=allow&code=${enc(spaced)}",
        ))!!
        assertEquals(302, postAuth.status)
        val loc = postAuth.headers["Location"]!!
        val authCode = Regex("code=([^&]+)").find(loc)!!.groupValues[1]

        // Bug 5: omitted redirect_uri in token call rejected when sent at authorize
        val missingRedir = oauth.handle(req(
            method = "POST",
            path = RemoteOAuth.TOKEN,
            body = "grant_type=authorization_code&code=$authCode&client_id=$clientId&code_verifier=$verifier",
        ))!!
        assertEquals(400, missingRedir.status)

        // Wrong verifier rejected (and code consumed)
        val badPkce = oauth.handle(req(
            method = "POST",
            path = RemoteOAuth.TOKEN,
            body = "grant_type=authorization_code&code=$authCode&client_id=$clientId&redirect_uri=${enc("https://client.example/cb")}&code_verifier=${"b".repeat(48)}",
        ))!!
        assertEquals(400, badPkce.status)

        // Reusing code fails
        val reuse = oauth.handle(req(
            method = "POST",
            path = RemoteOAuth.TOKEN,
            body = "grant_type=authorization_code&code=$authCode&client_id=$clientId&redirect_uri=${enc("https://client.example/cb")}&code_verifier=$verifier",
        ))!!
        assertEquals(400, reuse.status)

        // Expired code fails
        val c2 = oauth.code.value
        val postAuth2 = oauth.handle(req(
            method = "POST",
            path = RemoteOAuth.AUTHORIZE,
            body = "client_id=$clientId&redirect_uri=${enc("https://client.example/cb")}&response_type=code&code_challenge=$challenge&code_challenge_method=S256&action=allow&code=$c2",
        ))!!
        val authCode2 = Regex("code=([^&]+)").find(postAuth2.headers["Location"]!!)!!.groupValues[1]
        now += 6 * 60_000L
        val expired = oauth.handle(req(
            method = "POST",
            path = RemoteOAuth.TOKEN,
            body = "grant_type=authorization_code&code=$authCode2&client_id=$clientId&redirect_uri=${enc("https://client.example/cb")}&code_verifier=$verifier",
        ))!!
        assertEquals(400, expired.status)

        // Fresh happy path + refresh + revoke
        val c3 = oauth.code.value
        val postAuth3 = oauth.handle(req(
            method = "POST",
            path = RemoteOAuth.AUTHORIZE,
            body = "client_id=$clientId&redirect_uri=${enc("https://client.example/cb")}&response_type=code&code_challenge=$challenge&code_challenge_method=S256&action=allow&code=$c3",
        ))!!
        val authCode3 = Regex("code=([^&]+)").find(postAuth3.headers["Location"]!!)!!.groupValues[1]
        val tokResp = oauth.handle(req(
            method = "POST",
            path = RemoteOAuth.TOKEN,
            body = "grant_type=authorization_code&code=$authCode3&client_id=$clientId&redirect_uri=${enc("https://client.example/cb")}&code_verifier=$verifier",
        ))!!
        assertEquals(200, tokResp.status)
        val tokObj = Json.parseToJsonElement(tokResp.body.toString(Charsets.UTF_8)).jsonObject
        val accessTok = tokObj["access_token"]!!.jsonPrimitive.content
        assertTrue(oauth.accepts(accessTok))
        assertNotNull(saved)

        oauth.revokeAll()
        assertFalse(oauth.accepts(accessTok))
    }

    @Test
    fun oauthCapsPendingCodesAt64() {
        val now = 5_000L
        val oauth = RemoteOAuth(
            issuer = { "https://ezer.example" },
            resourcePath = "/mcp",
            clock = { now },
        )
        val reg = oauth.handle(req(
            method = "POST",
            path = RemoteOAuth.REGISTER,
            body = """{"redirect_uris":["https://c.example/cb"]}""",
        ))!!
        val clientId = Json.parseToJsonElement(reg.body.toString(Charsets.UTF_8))
            .jsonObject["client_id"]!!.jsonPrimitive.content
        val ch = RemoteOAuth.s256("v".repeat(48))
        val codes = mutableListOf<String>()
        repeat(70) {
            val r = oauth.handle(req(
                method = "POST",
                path = RemoteOAuth.AUTHORIZE,
                body = "client_id=$clientId&redirect_uri=${enc("https://c.example/cb")}&response_type=code&code_challenge=$ch&code_challenge_method=S256&action=allow&code=${oauth.code.value}",
            ))!!
            codes.add(Regex("code=([^&]+)").find(r.headers["Location"]!!)!!.groupValues[1])
        }
        // Only the newest 64 codes can exist in pending (actually cap is checked before insert).
        var accepted = 0
        for (code in codes) {
            val r = oauth.handle(req(
                method = "POST",
                path = RemoteOAuth.TOKEN,
                body = "grant_type=authorization_code&code=$code&client_id=$clientId&redirect_uri=${enc("https://c.example/cb")}&code_verifier=${"v".repeat(48)}",
            ))!!
            if (r.status == 200) accepted++
        }
        assertTrue(accepted <= 64)
        assertEquals(64, accepted)
    }

    @Test
    fun tokenClientsOldFormatAndExpiryAndRevocation() {
        var now = 1_000L
        val legacy = """{"clients":[{"name":"OldCli","via":"Usb","firstAt":100,"lastAt":200}]}"""
        var saved: String? = legacy
        val tc = TokenClients(load = { saved }, save = { saved = it }, clock = { now })
        assertEquals(1, tc.clients.value.size)
        assertEquals(TokenKind.Usb, tc.clients.value[0].kind)
        assertEquals("usb:OldCli", tc.clients.value[0].id)

        val tok = tc.newToken()
        tc.issue(tok, TokenClients.FROM_CLI)
        val grant = tc.grantFor(tok)
        assertNotNull(grant)

        now += TokenClients.UNUSED_MS + 1L
        assertNull(tc.grantFor(tok))

        // Issue and use it: once used, it must not expire by age.
        val tok2 = tc.newToken()
        tc.issue(tok2, TokenClients.FROM_CLI)
        val grant2 = tc.grantFor(tok2)!!
        tc.seen("Laptop / 1.0", RemoteTransport.Network, grant = grant2)
        now += 30L * TokenClients.UNUSED_MS
        assertEquals(grant2, tc.grantFor(tok2))

        assertTrue(tc.remove(grant2))
        assertNull(tc.grantFor(tok2))
    }

    private fun enc(s: String): String = URLEncoder.encode(s, StandardCharsets.UTF_8.name())
}
