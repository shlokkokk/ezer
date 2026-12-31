package com.shlok.ezer.core.engine.remote.oldtests

import com.shlok.ezer.core.engine.remote.*

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.net.ServerSocket

class RelayGatewayTest {
    @Test fun productionRequiresHttpsOriginWithoutCredentialsOrQuery() {
        assertEquals("https://relay.example/", RelayGateway.parse("https://relay.example").toString())
        for (bad in listOf("http://relay.example", "http://127.0.0.1", "https://user:pass@relay.example", "https://relay.example/path", "https://relay.example?key=secret", "https://relay.example/#fragment")) {
            try { RelayGateway.parse(bad); fail("unsafe address accepted") } catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun pairingSendsOnlyCodeAndChecksReturnedEndpoint() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("""{"deviceToken":"${"d".repeat(43)}","mcpUrl":"${server.url("/mcp")}"}"""))
            val result = RelayGateway(server.url("/"), RelayGateway.http()).pair("one-time-code")
            val sent = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            assertEquals("one-time-code", sent.getValue("code").jsonPrimitive.content)
            assertEquals(setOf("code"), sent.keys)
            assertFalse(result.toString().contains(result.deviceToken))
        }
    }

    @Test fun redirectsNeverReceivePairingSecrets() = runBlocking {
        MockWebServer().use { server -> MockWebServer().use { other ->
            server.start(); other.start()
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", other.url("/pair")))
            try { RelayGateway(server.url("/"), RelayGateway.http()).pair("one-time-code"); fail() }
            catch (_: RelayGateway.Failure) { }
            assertEquals(0, other.requestCount)
        } }
    }

    @Test fun revokedGatewayCanBeForgottenWithoutClearingAnotherDevice() = runBlocking {
        MockWebServer().use { server ->
            server.start(); server.enqueue(MockResponse().setResponseCode(401))
            RelayGateway(server.url("/"), RelayGateway.http()).unpair("old-device-token")
            assertEquals("DELETE", server.takeRequest().method)
        }
    }

    
    private suspend fun pairFailure(setup: (MockWebServer) -> Unit): RelayGateway.Failure {
        var failure: RelayGateway.Failure? = null
        MockWebServer().use { server ->
            server.start(); setup(server)
            try { RelayGateway(server.url("/"), RelayGateway.http()).pair("one-time-code") }
            catch (e: RelayGateway.Failure) { failure = e }
        }
        return requireNotNull(failure) { "pairing unexpectedly succeeded" }
    }

    @Test fun rejectedPairingCodeIsToldApartFromOtherFailures() = runBlocking {
        for (code in listOf(401, 403)) assertTrue("HTTP $code",
            pairFailure { it.enqueue(MockResponse().setResponseCode(code).setBody("""{"error":"invalid_pairing_code"}""")) }.unauthorized)
        assertFalse(pairFailure { it.enqueue(MockResponse().setResponseCode(409).setBody("""{"error":"pairing_unavailable"}""")) }.unauthorized)
        assertFalse(pairFailure { it.enqueue(MockResponse().setResponseCode(200).setBody("""{"deviceToken":"short","mcpUrl":"https://elsewhere.example/mcp"}""")) }.unauthorized)
        val port = ServerSocket(0).use { it.localPort }
        var unreachable: RelayGateway.Failure? = null
        try { RelayGateway("http://127.0.0.1:$port/".toHttpUrl(), RelayGateway.http()).pair("one-time-code") }
        catch (e: RelayGateway.Failure) { unreachable = e }
        assertNotNull(unreachable)
        assertFalse(unreachable!!.unauthorized)
    }

    
    @Test fun onlyTheGatewaysInvalidCodeCountsAsARejectedPairingCode() = runBlocking {
        assertFalse("rate limited", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"access_denied"}""")) }.unauthorized)
        assertFalse("blocked by a proxy", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("<html><body>403 Forbidden</body></html>")) }.unauthorized)
        assertFalse("empty body", pairFailure { it.enqueue(MockResponse().setResponseCode(403)) }.unauthorized)
        assertFalse("another gateway error", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"invalid_device_token"}""")) }.unauthorized)
        assertTrue("wrong code", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"invalid_pairing_code"}""")) }.unauthorized)
    }

    
    @Test fun onlyTheGatewaysAccessDeniedCountsAsRateLimitedPairing() = runBlocking {
        assertTrue("rate limited", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"access_denied"}""")) }.rateLimited)
        assertFalse("wrong code", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"invalid_pairing_code"}""")) }.rateLimited)
        assertFalse("blocked by a proxy", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("<html><body>403 Forbidden</body></html>")) }.rateLimited)
        assertFalse("empty body", pairFailure { it.enqueue(MockResponse().setResponseCode(403)) }.rateLimited)
        assertFalse("another gateway error", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"invalid_device_token"}""")) }.rateLimited)
        assertFalse("another status", pairFailure { it.enqueue(MockResponse().setResponseCode(409).setBody("""{"error":"access_denied"}""")) }.rateLimited)
    }
}
