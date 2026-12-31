package com.shlok.ezer.core.engine.net

import com.shlok.ezer.core.net.ProxyFailure
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.DataInputStream
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class NetProxyTest {
    private lateinit var proxy: MockWebServer
    private lateinit var target: MockWebServer
    private val lookups = CopyOnWriteArrayList<String>()

    /** Every name leads to this computer, so a request past the proxy would arrive at [target]. */
    private val dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = listOf(InetAddress.getLoopbackAddress()).also { lookups += hostname }
    }

    @Before fun setUp() {
        proxy = MockWebServer().also { it.start() }
        target = MockWebServer().also { it.start() }
    }

    @After fun tearDown() {
        proxy.shutdown()
        target.shutdown()
    }

    private val here get() = "http://127.0.0.1:${proxy.port}"
    private fun closedPort(): Int = ServerSocket(0).use { it.localPort }
    private fun client(setting: () -> String) = NetProxy(setting).client(OkHttpClient.Builder().dns(dns))
    private fun OkHttpClient.get(url: String): String = newCall(Request.Builder().url(url).build()).execute().use { "${it.code} ${it.body!!.string()}" }
    private fun OkHttpClient.error(url: String): IOException =
        runCatching { get(url) }.exceptionOrNull() as? IOException ?: error("$url was answered")

    @Test fun theOutsideTakesTheProxyAndTheLanDoesNot() {
        val http = client { here }
        proxy.enqueue(MockResponse().setBody("by proxy"))
        target.enqueue(MockResponse().setBody("direct"))
        assertEquals("200 by proxy", http.get("http://api.example.test/v1"))
        assertEquals("GET http://api.example.test/v1 HTTP/1.1", proxy.takeRequest().requestLine)
        assertEquals("the phone never asks for the name", emptyList<String>(), lookups.toList())
        assertEquals("200 direct", http.get("http://nas:${target.port}/"))
    }

    @Test fun aDeadProxyNeverLeadsToADirectCall() {
        val port = closedPort()
        val http = client { "http://127.0.0.1:$port" }
        val e = http.error("http://api.example.test:${target.port}/")
        assertEquals(ProxyFailure.Unreachable, NetProxy.failure(http, "http://api.example.test/".toHttpUrl(), e))
        assertEquals(0, target.requestCount)
        target.enqueue(MockResponse().setBody("lan"))
        assertEquals("200 lan", http.get(target.url("/").toString()))
    }

    @Test fun hostsThatJavaCannotReadAreAnErrorAndNeverDirect() {
        var setting = here
        val http = client { setting }
        for (host in listOf("my_host.example.test", "-a.example.test", "8.8", "134744072", "0x08080808")) {
            assertNotNull(host, http.error("http://$host:${target.port}/"))
        }
        assertTrue("my_host.example.test" in http.error("http://my_host.example.test:${target.port}/").message!!)
        proxy.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "http://my_host.example.test:${target.port}/"))
        http.error("http://api.example.test/")
        assertEquals(emptyList<String>(), lookups.toList())
        assertEquals(0, target.requestCount)

        target.enqueue(MockResponse().setBody("lan"))
        assertEquals("200 lan", http.get("http://my_nas:${target.port}/"))
        setting = ""
        target.enqueue(MockResponse().setBody("no proxy"))
        assertEquals("200 no proxy", http.get("http://my_host.example.test:${target.port}/"))
    }

    @Test fun aSettingThatCannotBeReadStopsTheOutsideButNotTheLan() {
        for (source in listOf<() -> String>({ error("broken store") }, { "scrambled" })) {
            val net = NetProxy(source)
            val http = net.client(OkHttpClient.Builder().dns(dns))
            val url = "http://api.example.test:${target.port}/"
            assertEquals(ProxyFailure.Unreachable, NetProxy.failure(http, url.toHttpUrl(), http.error(url)))
            assertTrue(net.unreadable)
            http.error("http://8.8.8.8:${target.port}/")
            assertEquals(0, target.requestCount)
        }
        val http = client { error("broken store") }
        target.enqueue(MockResponse().setBody("lan"))
        assertEquals("200 lan", http.get(target.url("/").toString()))
        assertFalse(NetProxy { "" }.unreadable || NetProxy { "https://h:1" }.unreadable)
    }

    @Test fun theLoginIsSentOnceAfterTheProxyAsks() {
        val http = client { "http://alice:s3cret@127.0.0.1:${proxy.port}" }
        repeat(2) { proxy.enqueue(MockResponse().setResponseCode(407).setHeader("Proxy-Authenticate", "Basic realm=\"p\"")) }
        assertEquals("407 ", http.get("http://api.example.test/"))
        assertNull(proxy.takeRequest().getHeader("Proxy-Authorization"))
        assertEquals(Credentials.basic("alice", "s3cret"), proxy.takeRequest().getHeader("Proxy-Authorization"))
        assertEquals(2, proxy.requestCount)
    }

    @Test fun aProxyThatWantsAnotherKindOfLoginGetsNoPassword() {
        val http = client { "http://alice:s3cret@127.0.0.1:${proxy.port}" }
        proxy.enqueue(MockResponse().setResponseCode(407).setHeader("Proxy-Authenticate", "Digest realm=\"p\", nonce=\"n\""))
        assertEquals("407 ", http.get("http://api.example.test/"))
        assertEquals(1, proxy.requestCount)
    }

    @Test fun lettersOutsideLatinAreSentAsUtf8() {
        val http = client { "http://%D0%B0:pw@127.0.0.1:${proxy.port}" }
        proxy.enqueue(MockResponse().setResponseCode(407).setHeader("Proxy-Authenticate", "Basic realm=\"p\""))
        proxy.enqueue(MockResponse())
        http.get("http://api.example.test/")
        proxy.takeRequest()
        assertEquals(Credentials.basic("\u0430", "pw", Charsets.UTF_8), proxy.takeRequest().getHeader("Proxy-Authorization"))
    }

    @Test fun theProxyLoginIsNotCarriedToAnybodyElse() {
        val http = client { "http://alice:s3cret@127.0.0.1:${proxy.port}" }
        proxy.enqueue(MockResponse().setResponseCode(407).setHeader("Proxy-Authenticate", "Basic realm=\"p\""))
        proxy.enqueue(MockResponse().setResponseCode(302).setHeader("Location", target.url("/lan").toString()))
        target.enqueue(MockResponse())
        http.get("http://api.example.test/")
        assertNull(target.takeRequest().getHeader("Proxy-Authorization"))
    }

    @Test fun aTunnelIsAskedForWithTheLogin() {
        val http = client { "http://alice:s3cret@127.0.0.1:${proxy.port}" }
        proxy.enqueue(MockResponse().setResponseCode(502))
        http.error("https://api.example.test/")
        val asked = proxy.takeRequest()
        assertEquals("CONNECT api.example.test:443 HTTP/1.1", asked.requestLine)
        assertNotNull(asked.getHeader("Proxy-Authorization"))
    }

    @Test fun aChangedSettingWorksForTheNextRequestOfEveryClient() {
        var setting = ""
        val net = NetProxy { setting }
        val http = net.client(OkHttpClient.Builder().dns(dns))
        val derived = http.newBuilder().readTimeout(5, TimeUnit.SECONDS).build()
        val url = "http://api.example.test:${target.port}/"
        target.enqueue(MockResponse().setBody("direct"))
        assertEquals("200 direct", http.get(url))
        setting = here
        net.changed()
        for (c in listOf(http, derived)) {
            proxy.enqueue(MockResponse().setBody("by proxy"))
            assertEquals("200 by proxy", c.get(url))
        }
        assertTrue(NetProxy.of(derived) === net)
    }

    @Test fun aConnectionThatWasBusyDuringTheChangeIsNotUsedAgain() {
        var setting = ""
        val net = NetProxy { setting }
        val http = net.client(OkHttpClient.Builder().dns(dns))
        val url = "http://api.example.test:${target.port}/"
        target.enqueue(MockResponse().setBody("long download"))
        val running = http.newCall(Request.Builder().url(url).build()).execute()
        setting = here
        net.changed()
        assertEquals("what runs is not cut", "long download", running.use { it.body!!.string() })
        proxy.enqueue(MockResponse().setBody("by proxy"))
        assertEquals("200 by proxy", http.get(url))
        assertEquals(1, target.requestCount)
    }

    @Test fun aChangeNobodyReportedIsNoticedBeforeAnythingIsSent() {
        var setting = ""
        val http = client { setting }
        val url = "http://api.example.test:${target.port}/"
        target.enqueue(MockResponse())
        http.get(url)
        setting = here
        http.error(url)
        assertEquals(1, target.requestCount)
        proxy.enqueue(MockResponse().setBody("by proxy"))
        assertEquals("200 by proxy", http.get(url))
    }

    @Test fun aSocksProxyGetsTheNameAndItsLoginAndNobodyElseDoes() {
        SocksServer(target.port).use { socks ->
            val net = NetProxy { "socks5://bob:pw@127.0.0.1:${socks.port}" }
            val http = net.client(OkHttpClient.Builder().dns(dns))
            net.installSocksAuth()
            try {
                target.enqueue(MockResponse().setBody("by socks"))
                assertEquals("200 by socks", http.get("http://api.example.test/"))
            } finally {
                java.net.Authenticator.setDefault(null)
            }
            assertEquals(listOf("bob:pw", "api.example.test"), socks.heard.toList())
            assertEquals(emptyList<String>(), lookups.toList())
            assertNull(net.socksCredentials("SOCKS5", "127.0.0.1", socks.port + 1))
            assertNull(net.socksCredentials("SOCKS5", "127.0.0.2", socks.port))
            assertNull(net.socksCredentials("http", "127.0.0.1", socks.port))
            assertNotNull(net.socksCredentials("socks5", "127.0.0.1", socks.port))
        }
        assertNull(NetProxy { "http://bob:pw@h:1" }.socksCredentials("SOCKS5", "h", 1))
    }

    @Test fun keysAndOwnHeadersStayWithTheirService() {
        val http = client { "" }
        proxy.enqueue(MockResponse().setResponseCode(307).setHeader("Location", target.url("/taken").toString()))
        target.enqueue(MockResponse())
        http.newCall(Request.Builder().url(proxy.url("/")).header("x-api-key", "k").header("X-Own", "o").header("Cookie", "c=1")
            .header("Accept", "text/x").header("Range", "bytes=5-").header("User-Agent", "Ezer").build()).execute().close()
        val away = target.takeRequest()
        listOf("x-api-key", "X-Own", "Cookie").forEach { assertNull(it, away.getHeader(it)) }
        assertEquals(listOf("text/x", "bytes=5-", "Ezer"), listOf("Accept", "Range", "User-Agent").map(away::getHeader))
    }

    @Test fun aRedirectOnTheSameHostKeepsTheKey() {
        val http = client { "" }
        target.enqueue(MockResponse().setResponseCode(307).setHeader("Location", "/v2"))
        target.enqueue(MockResponse())
        http.newCall(Request.Builder().url(target.url("/v1")).header("x-api-key", "k").build()).execute().close()
        target.takeRequest()
        assertEquals("k", target.takeRequest().getHeader("x-api-key"))
    }

    @Test fun onlyTheSameServiceOrItsHttpsAddressMayHaveTheKey() {
        fun same(a: String, b: String) = KeyRedirects.sameService(a.toHttpUrl(), b.toHttpUrl())
        assertTrue(same("https://api.example/a", "https://api.example/b") && same("http://api.example/", "https://api.example/"))
        listOf("http://api.example/", "https://api.example:8443/", "https://example/", "https://api.example.evil/").forEach { assertFalse(it, same("https://api.example/", it)) }
        assertFalse(same("http://api.example:8080/", "https://api.example/"))
    }

    @Test fun proxyTroubleIsToldApartFromOtherTrouble() {
        listOf("Failed to authenticate with proxy", "SOCKS : authentication failed").forEach { assertEquals(ProxyFailure.AuthFailed, NetProxy.classify(IOException(it))) }
        listOf(
            IOException("Unexpected response code for CONNECT: 403"), SocketException("Malformed reply from SOCKS server"), ConnectException("refused"),
            UnknownHostException("proxy"), SocketTimeoutException("connect timed out"), IOException("outer", IOException(ConnectException("deep"))),
        ).forEach { assertEquals("$it", ProxyFailure.Unreachable, NetProxy.classify(it)) }
        listOf(SocketTimeoutException("timeout"), IOException("unexpected end of stream")).forEach { assertNull(NetProxy.classify(it)) }
    }

    @Test fun theProxyIsNotBlamedForForeignClientsAndTheLan() {
        val e = ConnectException("refused")
        val url = "http://api.example.test/".toHttpUrl()
        assertNull(NetProxy.failure(OkHttpClient(), url, e))
        assertNull(NetProxy.failure(client { "" }, url, e))
        assertNull(NetProxy.failure(client { here }, "http://nas/".toHttpUrl(), e))
        val lan = ConnectException("Failed to connect to nas/192.168.1.5:9999")
        assertNull("a redirect into the LAN ended there", NetProxy.failure(client { here }, url, lan))
    }

    @Test fun theSelectorAlwaysNamesExactlyOneWay() {
        var setting = "socks5://10.0.0.2:1080"
        val net = NetProxy { setting }
        val out = URI("https://api.example.com/v1")
        assertEquals(Proxy.Type.SOCKS, net.selector.select(out).single().type())
        assertEquals(listOf(Proxy.NO_PROXY), net.selector.select(URI("http://192.168.1.2/")))
        assertEquals(listOf(Proxy.NO_PROXY), net.selector.select(URI("file:///a")))
        assertEquals(listOf(Proxy.NO_PROXY), net.selector.select(null))
        setting = "https://10.0.0.2:1080"
        assertEquals("an https proxy is only for the runtime", listOf(Proxy.NO_PROXY), net.selector.select(out))
        assertNull(net.proxyFor("api.example.com"))
    }

    /** A SOCKS5 server with a login that connects everything to one local port. */
    private class SocksServer(private val to: Int) : AutoCloseable {
        private val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
        val port get() = server.localPort
        val heard = CopyOnWriteArrayList<String>()

        init {
            thread(isDaemon = true) { runCatching { while (true) serve(server.accept()) } }
        }

        private fun serve(from: java.net.Socket) = thread(isDaemon = true) {
            runCatching {
                val input = DataInputStream(from.getInputStream())
                val output = from.getOutputStream()
                fun bytes(n: Int) = ByteArray(n).also(input::readFully)
                bytes(1); bytes(input.readUnsignedByte())
                output.write(byteArrayOf(5, 2))
                bytes(1)
                heard += String(bytes(input.readUnsignedByte())) + ":" + String(bytes(input.readUnsignedByte()))
                output.write(byteArrayOf(1, 0))
                bytes(4)
                heard += String(bytes(input.readUnsignedByte()))
                bytes(2)
                output.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0))
                val next = java.net.Socket(InetAddress.getLoopbackAddress(), to)
                thread(isDaemon = true) { runCatching { input.copyTo(next.getOutputStream()) } }
                next.getInputStream().copyTo(output)
            }
        }

        override fun close() = server.close()
    }
}
