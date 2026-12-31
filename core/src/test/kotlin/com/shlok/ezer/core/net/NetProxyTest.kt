package com.shlok.ezer.core.net

import com.shlok.ezer.core.engine.net.NetProxy as AppNetProxy
import com.shlok.ezer.core.agent.RetryPolicy
import com.shlok.ezer.core.model.HttpSupport
import com.shlok.ezer.core.model.ListFailure
import com.shlok.ezer.core.engine.model.ModelCatalog
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelListResult
import kotlinx.coroutines.test.runTest
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.Proxy
import java.net.ServerSocket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI

class NetProxyTest {
    private lateinit var server: MockWebServer

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    
    private fun closedPort(): Int = ServerSocket(0).use { it.localPort }

    @Test fun parsesAddressesAndNeverShowsCredentials() {
        val p = ProxyAddress.parse(" http://alice:s3cret@10.0.0.2:8080 ")!!
        assertEquals("http", p.scheme)
        assertEquals("10.0.0.2", p.host)
        assertEquals(8080, p.port)
        assertEquals("alice", p.user)
        assertEquals("s3cret", p.password)
        assertEquals("http://10.0.0.2:8080", p.display)
        assertFalse(p.toString().contains("s3cret"))
        assertEquals(Proxy.Type.HTTP, p.javaProxy().type())

        val v6 = ProxyAddress.parse("socks5h://u:p@[::1]:1080")!!
        assertEquals("::1", v6.host)
        assertEquals("socks5h://[::1]:1080", v6.display)
        assertEquals(Proxy.Type.SOCKS, v6.javaProxy().type())
        assertTrue(v6.forApp)

        assertFalse("Only containers can use an https proxy", ProxyAddress.parse("https://proxy.example.com:443")!!.forApp)
        for (bad in listOf("", "127.0.0.1:7890", "ftp://h:21", "http://host", "http://h:80/path", "http://h :80")) assertNull(bad, ProxyAddress.parse(bad))
    }

    @Test fun localAndLanHostsAreRecognized() {
        for (h in listOf("localhost", "LOCALHOST", "127.0.0.1", "10.1.2.3", "172.20.0.1", "192.168.1.5", "169.254.1.1", "100.100.1.1",
            "::1", "[::1]", "fe80::1", "fd12:3456::1", "nas", "printer.local", "box.lan", "router.home.arpa", "svc.internal")) {
            assertTrue(h, LocalHosts.bypassesProxy(h))
        }
        for (h in listOf("api.openai.com", "8.8.8.8", "172.32.0.1", "100.128.0.1", "192.169.0.1", "2001:db8::1", "generativelanguage.googleapis.com")) {
            assertFalse(h, LocalHosts.bypassesProxy(h))
        }
        assertFalse(LocalHosts.isLocal("nas"))
        assertFalse(LocalHosts.isLocal("box.lan"))
    }

    @Test fun selectorSendsRemoteHostsThroughTheProxyAndKeepsLanDirect() {
        var setting = "socks5://127.0.0.1:1080"
        val net = NetProxy { setting }
        val remote = net.selector.select(URI("https://api.example.com/v1"))
        assertEquals(Proxy.Type.SOCKS, remote.single().type())
        assertEquals(listOf(Proxy.NO_PROXY), net.selector.select(URI("http://192.168.1.20:11434/v1")))
        assertEquals(listOf(Proxy.NO_PROXY), net.selector.select(URI("http://localhost:1234/v1")))

        setting = "http://10.0.0.2:8080"
        assertEquals(Proxy.Type.HTTP, net.selector.select(URI("https://api.example.com/v1")).single().type())
        setting = ""
        assertEquals(listOf(Proxy.NO_PROXY), net.selector.select(URI("https://api.example.com/v1")))
        setting = "https://proxy.example.com:443"
        assertEquals(listOf(Proxy.NO_PROXY), net.selector.select(URI("https://api.example.com/v1")))
    }

    @Test fun requestsGoThroughHttpProxyWithCredentialsOnChallenge() = runTest {
        val net = NetProxy { "http://alice:s3cret@${server.hostName}:${server.port}" }
        server.enqueue(MockResponse().setResponseCode(407).setHeader("Proxy-Authenticate", "Basic realm=\"proxy\""))
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        val http = net.client()
        val raw = HttpSupport.execute(http, Request.Builder().url("http://api.example.test/v1/models").build())
        assertEquals(200, raw.status)

        val first = server.takeRequest()
        assertEquals("GET http://api.example.test/v1/models HTTP/1.1", first.requestLine)
        assertNull(first.getHeader("Proxy-Authorization"))
        val second = server.takeRequest()
        assertEquals("GET http://api.example.test/v1/models HTTP/1.1", second.requestLine)
        assertEquals(Credentials.basic("alice", "s3cret"), second.getHeader("Proxy-Authorization"))
    }

    @Test fun streamingThroughTheProxyStillArrivesEventByEvent() = runTest {
        val net = NetProxy { "http://${server.hostName}:${server.port}" }
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: a\n\ndata: b\n\n"))
        val events = mutableListOf<String>()
        HttpSupport.stream(net.client(), Request.Builder().url("http://api.example.test/v1/chat").build()) { event ->
            events += event
            false
        }
        assertEquals(listOf("a", "b"), events)
        assertEquals("GET http://api.example.test/v1/chat HTTP/1.1", server.takeRequest().requestLine)
    }

    @Test fun lanHostsBypassTheProxy() = runTest {
        val net = NetProxy { "http://alice:pw@127.0.0.1:${closedPort()}" }
        server.enqueue(MockResponse().setBody("ok"))
        val raw = HttpSupport.execute(net.client(), Request.Builder().url(server.url("/v1/models")).build())
        assertEquals("ok", raw.body)
        val recorded = server.takeRequest()
        assertEquals("GET /v1/models HTTP/1.1", recorded.requestLine)
        assertNull(recorded.getHeader("Proxy-Authorization"))
    }

    /** Java reads no host from such a name, and OkHttp then connects directly without asking for the proxy. */
    @Test fun aHostNameTheProxyCannotTakeIsAnErrorInsteadOfADirectCall() = runTest {
        var lookups = 0
        val dns = object : okhttp3.Dns {
            override fun lookup(hostname: String) = listOf(java.net.InetAddress.getLoopbackAddress()).also { lookups++ }
        }
        val target = MockWebServer().also { it.start() }
        val odd = "http://my_host.example.test:${target.port}/"
        var setting = "http://127.0.0.1:${server.port}"
        val http = NetProxy { setting }.client(OkHttpClient.Builder().dns(dns))
        suspend fun get(url: String) = HttpSupport.execute(http, Request.Builder().url(url).build())
        try {
            get(odd)
            fail("expected an error")
        } catch (e: ModelError.Network) {
            assertTrue(generateSequence<Throwable>(e) { it.cause }.any { "my_host.example.test" in it.message.orEmpty() })
        }
        assertEquals(0, lookups)
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", odd))
        try {
            get("http://api.example.test/")
            fail("expected an error")
        } catch (e: ModelError.Network) {
            assertTrue(generateSequence<Throwable>(e) { it.cause }.any { "my_host.example.test" in it.message.orEmpty() })
        }
        assertEquals("nothing is sent past the proxy", 0, target.requestCount)

        target.enqueue(MockResponse().setBody("lan"))
        assertEquals("a local name needs no proxy", "lan", get("http://my_nas:${target.port}/").body)
        target.enqueue(MockResponse().setBody("loopback"))
        assertEquals("loopback", get("http://127.1:${target.port}/").body)
        setting = ""
        target.enqueue(MockResponse().setBody("no proxy"))
        assertEquals("no proxy", get(odd).body)
        target.shutdown()
    }

    @Test fun rejectedCredentialsAreAProxyAuthFailure() = runTest {
        val net = NetProxy { "http://alice:wrong@${server.hostName}:${server.port}" }
        repeat(3) { server.enqueue(MockResponse().setResponseCode(407).setHeader("Proxy-Authenticate", "Basic realm=\"proxy\"")) }
        try {
            HttpSupport.execute(net.client(), Request.Builder().url("http://api.example.test/v1/models").build())
            fail("expected a proxy error")
        } catch (e: ModelError.Proxy) {
            assertEquals(ProxyFailure.AuthFailed, e.failure)
            assertFalse("No retry on wrong credentials", RetryPolicy.transient(e))
            assertEquals("proxy_auth", RetryPolicy.label(e))
        }
        assertEquals(2, server.requestCount)
    }

    @Test fun unreachableProxyIsSaidSoAndDirectFailuresStayNetworkErrors() = runTest {
        val port = closedPort()
        val net = AppNetProxy { "http://127.0.0.1:$port" }
        try {
            HttpSupport.execute(net.client(), Request.Builder().url("https://api.example.test/v1/models").build())
            fail("expected a proxy error")
        } catch (e: ModelError.Proxy) {
            assertEquals(ProxyFailure.Unreachable, e.failure)
            assertTrue(RetryPolicy.transient(e))
        }
        try {
            HttpSupport.execute(OkHttpClient(), Request.Builder().url("http://127.0.0.1:$port/v1").build())
            fail("expected a network error")
        } catch (e: ModelError) {
            assertTrue(e is ModelError.Network)
        }
    }

    @Test fun modelListSaysWhenTheProxyIsTheProblem() = runTest {
        val port = closedPort()
        val net = AppNetProxy { "http://127.0.0.1:$port" }
        val r = ModelCatalog(net.client()).openAiCompat("https://api.example.test/v1", "k", emptyMap())
        assertEquals(ListFailure.ProxyUnreachable, (r as ModelListResult.Failed).reason)
        assertEquals(ListFailure.ProxyAuth, ListFailure.of(ModelError.Proxy(ProxyFailure.AuthFailed)))
        assertEquals(ListFailure.Network, ListFailure.of(ModelError.Network()))
    }

    @Test fun failuresAreClassified() {
        assertEquals(ProxyFailure.AuthFailed, NetProxy.classify(IOException("Failed to authenticate with proxy")))
        assertEquals(ProxyFailure.AuthFailed, NetProxy.classify(SocketException("SOCKS : authentication failed")))
        assertEquals(ProxyFailure.Unreachable, NetProxy.classify(IOException("Unexpected response code for CONNECT: 403")))
        assertEquals(ProxyFailure.Unreachable, NetProxy.classify(SocketException("Malformed reply from SOCKS server")))
        assertEquals(ProxyFailure.Unreachable, NetProxy.classify(ConnectException("Failed to connect to /127.0.0.1:7890")))
        assertEquals(ProxyFailure.Unreachable, NetProxy.classify(SocketTimeoutException("connect timed out")))
        assertNull("A timeout while reading the reply is not the proxy's fault", NetProxy.classify(SocketTimeoutException("timeout")))
        assertNull(NetProxy.classify(IOException("unexpected end of stream")))
    }

    @Test fun socksCredentialsOnlyForTheConfiguredProxy() {
        var setting = "socks5://bob:pw@10.0.0.9:1080"
        val net = NetProxy { setting }
        val pa = net.socksCredentials("SOCKS5", "10.0.0.9", 1080)!!
        assertEquals("bob", pa.userName)
        assertEquals("pw", String(pa.password))
        assertNull("Does not answer for another host", net.socksCredentials("SOCKS5", "10.0.0.8", 1080))
        assertNull("Does not answer for another port", net.socksCredentials("SOCKS5", "10.0.0.9", 1081))
        assertNull("Does not answer a non-SOCKS request", net.socksCredentials("http", "10.0.0.9", 1080))
        setting = "http://bob:pw@10.0.0.9:1080"
        assertNull("HTTP proxies are not handed out here", net.socksCredentials("SOCKS5", "10.0.0.9", 1080))
    }

    @Test fun onlyClientsBuiltHereAreConsideredProxied() {
        val net = NetProxy { "http://10.0.0.2:8080" }
        assertTrue(NetProxy.of(net.client()) === net)
        assertNull(NetProxy.of(OkHttpClient()))
    }
}
