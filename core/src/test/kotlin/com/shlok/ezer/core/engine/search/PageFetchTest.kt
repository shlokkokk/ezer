package com.shlok.ezer.core.engine.search

import com.shlok.ezer.core.engine.net.NetProxy
import com.shlok.ezer.core.search.WebFetch
import com.shlok.ezer.core.search.WebFetchResult
import com.shlok.ezer.core.search.WebPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

class PageFetchTest {
    private lateinit var web: MockWebServer
    private lateinit var lan: MockWebServer
    private val http = OkHttpClient()

    @Before fun setUp() {
        web = MockWebServer().also { it.start() }
        lan = MockWebServer().also { it.start() }
    }

    @After fun tearDown() {
        web.shutdown()
        lan.shutdown()
    }

    /** Names under example.test are on the internet, which is [web]. Everything else is reached as it is. */
    private fun internet(names: Map<String, String> = emptyMap()) = OkHttpClient.Builder().dns(object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            names[hostname]?.let { listOf(InetAddress.getByName(it)) } ?: if (hostname.endsWith(".example.test")) listOf(InetAddress.getByName(PUBLIC)) else Dns.SYSTEM.lookup(hostname)
    }).socketFactory(object : SocketFactory() {
        override fun createSocket(): Socket = object : Socket() {
            override fun connect(to: SocketAddress, timeout: Int) =
                super.connect(if ((to as InetSocketAddress).address.hostAddress == PUBLIC) InetSocketAddress(InetAddress.getLoopbackAddress(), web.port) else to, timeout)
        }
        override fun createSocket(host: String, port: Int) = error("unused")
        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int) = error("unused")
        override fun createSocket(host: InetAddress, port: Int) = error("unused")
        override fun createSocket(host: InetAddress, port: Int, localHost: InetAddress, localPort: Int) = error("unused")
    }).build()

    private fun fetch(url: String, client: OkHttpClient = http, seconds: Int = 20) = runBlocking { withTimeout(30_000) { DirectFetch(client, seconds).fetch(url) } }
    private fun page(r: WebFetchResult) = (r as? WebFetchResult.Success)?.page ?: error("$r")
    private fun WebFetchResult.code() = (this as? WebFetchResult.Failure)?.code
    private fun text(body: String, type: String = "text/plain") = MockResponse().setHeader("Content-Type", type).setBody(body)
    private fun redirect(to: String, status: Int = 302) = MockResponse().setResponseCode(status).setHeader("Location", to)
    private val here get() = "${web.url("/")}"

    @Test fun aPublicPageNeverLeadsIntoTheLocalNetwork() {
        for (host in listOf("127.0.0.1", "localhost", "127.1", "0.0.0.0", "[::1]", "[::ffff:7f00:1]", "2130706433", "0x7f.1", "0177.0.0.1", "nas", "169.254.169.254")) {
            web.enqueue(redirect("http://$host:${lan.port}/admin"))
            assertEquals(host, "local_redirect", fetch("http://news.example.test/", internet()).code())
        }
        web.enqueue(redirect("http://more.example.test/", 307))
        web.enqueue(redirect("http://127.0.0.1:${lan.port}/admin", 301))
        assertEquals("local_redirect", fetch("http://news.example.test/", internet()).code())
        assertEquals(0, lan.requestCount)
    }

    @Test fun aNameThatLeadsHomeIsRefusedAfterARedirect() {
        web.enqueue(redirect("http://trap.example.test:${lan.port}/"))
        val names = mapOf("trap.example.test" to "127.0.0.1")
        assertEquals("local_redirect", fetch("http://news.example.test/", internet(names)).code())
        assertEquals(0, lan.requestCount)
    }

    @Test fun anOpenConnectionToALocalHostIsNoWayAroundTheRule() {
        val client = internet(mapOf("home.example.test" to "127.0.0.1"))
        lan.enqueue(text("mine"))
        assertEquals("mine", page(fetch("http://home.example.test:${lan.port}/", client)).text)
        web.enqueue(redirect("http://home.example.test:${lan.port}/admin"))
        assertEquals("local_redirect", fetch("http://news.example.test/", client).code())
        assertEquals(1, lan.requestCount)
    }

    @Test fun theRuleHoldsBehindAProxyToo() {
        val net = NetProxy { "http://127.0.0.1:${web.port}" }.client()
        web.enqueue(redirect("http://127.0.0.1:${lan.port}/admin"))
        assertEquals("local_redirect", fetch("http://news.example.test/", net).code())
        web.enqueue(redirect("http://more.example.test/"))
        web.enqueue(text("by proxy"))
        assertEquals("by proxy", page(fetch("http://news.example.test/", net)).text)
        assertEquals(0, lan.requestCount)
    }

    @Test fun aLocalPageTheUserNamedWorksWithItsRedirects() {
        lan.enqueue(redirect("http://localhost:${lan.port}/login"))
        lan.enqueue(text("login"))
        val read = page(fetch("http://127.0.0.1:${lan.port}/", internet()))
        assertEquals("login", read.text)
        assertEquals("http://127.0.0.1:${lan.port}/", read.url)
        assertEquals("http://localhost:${lan.port}/login", read.finalUrl)
        lan.enqueue(redirect("http://localhost:${lan.port}/login"))
        lan.enqueue(text("by name"))
        assertEquals("by name", page(fetch("http://home.example.test:${lan.port}/", internet(mapOf("home.example.test" to "127.0.0.1")))).text)
    }

    @Test fun endlessRedirectsAndOddTargetsEnd() {
        repeat(25) { web.enqueue(redirect("/again")) }
        assertEquals("unreachable", fetch(here).code())
        assertEquals(21, web.requestCount)
        web.shutdown()
        web = MockWebServer().also { it.start() }
        web.enqueue(redirect("intent://x"))
        assertEquals("http_error", fetch(here).code())
    }

    @Test fun aLoginInARedirectIsNotKept() {
        web.enqueue(redirect("http://u:pw@localhost:${web.port}/b"))
        web.enqueue(text("ok"))
        assertFalse("pw" in page(fetch(here)).finalUrl)
        web.takeRequest()
        assertNull(web.takeRequest().getHeader("Authorization"))
    }

    @Test fun failuresHaveTheirCodes() {
        web.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "7"))
        val limited = fetch(here) as WebFetchResult.Failure
        assertEquals("http_error", limited.code)
        assertTrue("429" in limited.message)
        assertEquals(7L, limited.retryAfterSeconds)
        web.enqueue(text("%PDF", "application/pdf"))
        assertEquals("unsupported_content", fetch(here).code())
        listOf("ftp://a.example/", "a.example", "https://u:p@a.example/").forEach { assertEquals("invalid_url", fetch(it).code()) }
        assertEquals("unreachable", fetch("http://127.0.0.1:${ServerSocket(0).use { it.localPort }}/").code())
        web.enqueue(MockResponse().setResponseCode(204))
        assertEquals("no_text", fetch(here).code())
        val port = ServerSocket(0).use { it.localPort }
        val dead = NetProxy { "http://127.0.0.1:$port" }.client()
        assertTrue("proxy" in (fetch("http://news.example.test/", dead) as WebFetchResult.Failure).message)
    }

    @Test fun theBeginningOfAHugePageIsReadAndMarked() {
        val limit = 3 * 1024 * 1024
        web.enqueue(text("x".repeat(limit)))
        page(fetch(here)).let { assertEquals(limit, it.text.length); assertFalse(it.cut) }
        web.enqueue(MockResponse().setHeader("Content-Type", "text/plain").setChunkedBody("x".repeat(limit + 1), 8_192))
        page(fetch(here)).let { assertEquals(limit, it.text.length); assertTrue(it.cut) }
        web.enqueue(text("x" + "ü".repeat(limit)))
        assertTrue("no broken letter at the end", page(fetch(here)).text.endsWith("ü"))
        web.enqueue(text("<p>x" + "ü".repeat(limit), "text/html"))
        assertTrue(page(fetch(here)).text.endsWith("ü"))
    }

    @Test fun textIsDecodedByMarkHeaderAndPage() {
        fun read(type: String, bytes: ByteArray): String {
            web.enqueue(MockResponse().setHeader("Content-Type", type).setBody(Buffer().write(bytes)))
            return page(fetch(here)).text
        }
        assertEquals("ü", read("text/plain", "\uFEFFü".toByteArray()))
        assertEquals("ü", read("text/plain; charset=utf-8", "\uFEFFü".toByteArray(Charsets.UTF_16LE)))
        assertEquals("ü", read("text/plain; charset=iso-8859-1", "ü".toByteArray(Charsets.ISO_8859_1)))
        assertEquals("ü", read("text/html; charset=nonsense", "<p>ü".toByteArray()))
        assertEquals("ü", read("text/html", "<meta charset=iso-8859-1><p>ü".toByteArray(Charsets.ISO_8859_1)))
        assertEquals("  if x:", read("text/html", "<pre>  if x:</pre>".toByteArray()))
        assertEquals("""{"a":1}""", read("application/ld+json", """ {"a":1} """.toByteArray()))
    }

    @Test fun aSlowPageIsGivenUpAndOneThatIsAllTagsEnds() {
        web.enqueue(text("x".repeat(5_000)).throttleBody(1, 100, TimeUnit.MILLISECONDS))
        val started = System.nanoTime()
        assertEquals("unreachable", fetch(here, seconds = 1).code())
        web.enqueue(text("<button>".repeat(200_000), "text/html"))
        assertTrue(fetch(here, seconds = 1).code() in listOf("unreachable", "no_text"))
        assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started) < 10)
    }

    @Test fun cancellingReturnsAtOnce() = runBlocking {
        web.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val job = async(Dispatchers.Default) { DirectFetch(http).fetch(here) }
        web.takeRequest(5, TimeUnit.SECONDS)
        withTimeout(2_000) { job.cancelAndJoin() }
        assertTrue(job.isCancelled)
    }

    @Test fun ollamaReadsThePageButNeverALocalOne() = runBlocking {
        web.enqueue(text("""{"title":"T","content":" text ","links":["https://a.example/"," https://a.example/ ","","javascript:1"]}""", "application/json"))
        val ollama = OllamaFetch(" key ", http, web.url("/api/web_fetch"))
        assertEquals(WebPage("https://b.example/", "https://b.example/", "T", "text", listOf("https://a.example/")), page(ollama.fetch("https://b.example")))
        val sent = web.takeRequest()
        assertEquals("Bearer key", sent.getHeader("Authorization"))
        assertEquals("""{"url":"https://b.example/"}""", sent.body.readUtf8())
        web.enqueue(text("""{"content":" "}""", "application/json"))
        assertEquals("no_text", ollama.fetch("https://b.example").code())
        for (host in listOf("192.168.1.2", "127.1", "nas", "0x7f.1", "[::ffff:7f00:1]")) assertEquals("invalid_url", ollama.fetch("http://$host/").code())
        assertEquals(2, web.requestCount)
    }

    private class Fixed(val answer: () -> WebFetchResult) : WebFetch {
        val asked = mutableListOf<String>()
        override suspend fun fetch(url: String): WebFetchResult { asked += url; return answer() }
    }

    @Test fun theOtherReaderHelpsOutAndLocalAddressesAreNotGivenAway() = runBlocking {
        val good = WebFetchResult.Success(WebPage("u", "u", "", "service"))
        val direct = Fixed { WebFetchResult.Failure("http_error", "direct") }
        assertEquals(good, FallbackFetch(Fixed { good }, direct).fetch("https://a.example/"))
        assertEquals(0, direct.asked.size)
        for (service in listOf(Fixed { WebFetchResult.Failure("rate_limited", "x") }, Fixed { error("broken") })) {
            assertEquals("http_error", FallbackFetch(service, direct).fetch("https://a.example/").code())
        }
        val service = Fixed { good }
        for (host in listOf("192.168.1.10", "10.1", "0.0.0.0", "0x7f.0.0.1", "nas", "100.64.0.1", "box.lan")) FallbackFetch(service, direct).fetch("http://$host/")
        FallbackFetch(service, direct).fetch("nonsense")
        assertEquals(emptyList<String>(), service.asked)
    }

    private companion object {
        const val PUBLIC = "203.0.113.7"
    }
}
