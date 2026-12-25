package com.shlok.ezer.core.engine.search

import com.shlok.ezer.core.engine.net.NetProxy
import com.shlok.ezer.core.search.WebSearch
import com.shlok.ezer.core.search.WebSearchHit
import com.shlok.ezer.core.search.WebSearchProvider
import com.shlok.ezer.core.search.WebSearchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import okio.GzipSink
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.TimeUnit

class SearchServicesTest {
    private lateinit var server: MockWebServer
    private val http = OkHttpClient()

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    private class Service(val name: String, val list: String, val make: (OkHttpClient, HttpUrl, Int) -> WebSearch) {
        fun body(items: String) = if (list == "web") """{"results":{"web":[$items]}}""" else """{"$list":[$items]}"""
    }

    private val keyed = listOf(
        Service("you", "web") { c, u, t -> YouSearch(KEY, c, u, u, t) },
        Service("jina", "data") { c, u, t -> JinaSearch(KEY, c, u, t) },
        Service("exa", "results") { c, u, t -> ExaSearch(KEY, c, u, t) },
        Service("deepseek", "results") { c, u, t -> DeepSeekSearch(KEY, c, u, t) },
        Service("ollama", "results") { c, u, t -> OllamaSearch(KEY, c, u, t) },
        Service("google", "-") { c, u, t -> GoogleGroundingSearch.forGemini("$u", KEY, "gemini", c, timeoutSec = t) },
    )
    private val plain = listOf(
        Service("you free", "web") { c, u, t -> YouSearch(" ", c, u, u, t) },
        Service("searxng", "results") { c, u, t -> SearxngSearch(u, c, t) },
    )
    private val all = keyed + plain

    private fun Service.search(count: Int = 5, client: OkHttpClient = http, seconds: Int = 20, query: String = "q"): WebSearchResult = runBlocking {
        withTimeout(30_000) { make(client, server.url("/"), seconds).search(query, count) }
    }

    private fun WebSearchResult.code() = (this as? WebSearchResult.Failure)?.also { assertFalse(it.message, KEY in it.message || "secret body" in it.message) }?.code
    private fun answer(code: Int, body: String = "secret body $KEY") = MockResponse().setResponseCode(code).setBody(body)
    private fun hits(r: WebSearchResult) = (r as WebSearchResult.Success).hits

    @Test fun everyStatusHasItsCodeAndCostsOneRequest() {
        val codes = mapOf(
            400 to "service_unavailable", 401 to "authentication_failed", 402 to "quota_exhausted", 403 to "authentication_failed",
            422 to "service_unavailable", 429 to "rate_limited", 500 to "service_unavailable", 503 to "service_unavailable",
        )
        for (service in all) for ((status, code) in codes) {
            val before = server.requestCount
            server.enqueue(answer(status))
            val expected = if (service.name == "searxng" && status == 403) "json_disabled" else code
            assertEquals("${service.name} $status", expected, service.search().code())
            assertEquals(1, server.requestCount - before)
        }
    }

    @Test fun aPaidSearchIsNeverSentTwice() {
        for (service in keyed) for (reply in listOf(answer(408), answer(503).setHeader("Retry-After", "0"), MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))) {
            val before = server.requestCount
            server.enqueue(reply)
            assertTrue(service.name, service.search() is WebSearchResult.Failure)
            assertEquals(service.name, 1, server.requestCount - before)
        }
    }

    @Test fun theWaitIsReadFromEveryUsualForm() {
        val date = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("GMT") }.format(java.util.Date(System.currentTimeMillis() + 60_000))
        fun wait(header: String?): Long? {
            server.enqueue(answer(429).apply { header?.let { setHeader("Retry-After", it) } })
            return (all[1].search() as WebSearchResult.Failure).retryAfterSeconds
        }
        assertEquals(listOf(7L, 6L, 0L, null, null, null), listOf("7", "5.5", "-3", "soon", "NaN", null).map(::wait))
        assertTrue(wait(date)!! in 50..60)
    }

    @Test fun brokenAnswersAreNeitherHitsNorAnException() {
        for (service in all) for (body in listOf("", "null", "[]", "<html>", "{\"results\":", "{\"results\":5,\"data\":null}", "[".repeat(400_000), "{\"a\":".repeat(100_000))) {
            server.enqueue(answer(200, body))
            assertEquals("${service.name} ${body.take(20)}", "invalid_response", service.search().code())
        }
    }

    @Test fun badItemsAreDroppedBeforeCounting() {
        val items = """7, null, {"title":"no address"}, {"title":"x","url":"javascript:alert(1)"}, {"url":"/relative"}, {"url":" "},
            {"title":5,"url":" https://a.example/ "}, {"title":"b","url":"https://b.example/"}, {"title":"c","url":"https://c.example/"}"""
        for (service in all.filter { it.list != "-" }) {
            server.enqueue(answer(200, service.body(items)))
            assertEquals(service.name, listOf(WebSearchHit("5", "https://a.example/", ""), WebSearchHit("b", "https://b.example/", "")), hits(service.search(2)))
        }
    }

    @Test fun theCountIsKeptBetweenOneAndTen() {
        val many = List(20) { """{"title":"$it","url":"https://a.example/$it"}""" }.joinToString()
        for ((asked, got) in mapOf(-1 to 1, 0 to 1, 1 to 1, 10 to 10, 500 to 10)) for (service in all.filter { it.list != "-" }) {
            server.enqueue(answer(200, service.body(many)))
            assertEquals(got, hits(service.search(asked)).size)
        }
    }

    @Test fun nothingFoundIsAnAnswerAndNotAFailure() {
        for (service in all.filter { it.list != "-" }) {
            server.enqueue(answer(200, service.body("")))
            assertEquals(emptyList<WebSearchHit>(), hits(service.search()))
        }
        for (body in listOf("""{"results":{}}""", """{"results":{"web":null}}""")) {
            server.enqueue(answer(200, body))
            assertEquals(0, hits(keyed[0].search()).size)
        }
        for (body in listOf("""{"results":[]}""", """{"results":{"web":{}}}""")) {
            server.enqueue(answer(200, body))
            assertEquals("invalid_response", keyed[0].search().code())
        }
    }

    @Test fun jinaSaysNothingFoundWithAnError() {
        for (body in listOf("""{"status":42206}""", """{"message":"no search results for x"}""")) {
            server.enqueue(answer(422, body))
            assertEquals(0, hits(keyed[1].search()).size)
        }
    }

    @Test fun theAnswerIsLimitedInLettersAndReadingStopsThere() {
        val frame = """{"results":[]}"""
        fun padded(size: Int) = frame + " ".repeat(size - frame.length)
        server.enqueue(answer(200, padded(1_000_000)))
        assertEquals(0, hits(plain[1].search()).size)
        val tooLarge = listOf(
            answer(200, padded(1_000_001)),
            MockResponse().setHeader("Content-Encoding", "gzip").setBody(Buffer().also { b -> GzipSink(b).buffer().use { it.writeUtf8(padded(5_000_000)) } }),
            // The line stays open: more is promised than ever comes.
            answer(200, padded(1_100_000)).setHeader("Content-Length", "9000000").setSocketPolicy(SocketPolicy.KEEP_OPEN),
        )
        for (reply in tooLarge) {
            server.enqueue(reply)
            assertEquals("The search service response is too large.", (plain[1].search() as WebSearchResult.Failure).message)
        }
    }

    @Test fun utf16WithAMarkIsReadAndCountedInLetters() {
        val text = "\uFEFF" + """{"results":[{"title":"ü😀","url":"https://a.example/"}]}""" + " ".repeat(700_000)
        server.enqueue(MockResponse().setBody(Buffer().write(text.toByteArray(Charsets.UTF_16BE))))
        assertEquals("ü😀", hits(plain[1].search()).single().title)
    }

    @Test fun longTextsAreCutBetweenWholeLetters() {
        fun snippet(content: String): String {
            server.enqueue(answer(200, """{"results":[{"title":"${"t".repeat(900)}","url":"https://a.example/","content":"$content"}]}"""))
            return hits(plain[1].search()).single().also { assertEquals(301, it.title.length) }.snippet
        }
        assertEquals("😀".repeat(600), snippet("😀".repeat(600)))
        assertEquals("😀".repeat(600) + "…", snippet("😀".repeat(601)))
    }

    @Test fun aServiceThatOnlyTricklesIsStopped() {
        for (service in listOf(plain[1], keyed[5])) {
            server.enqueue(answer(200, " ".repeat(5_000)).throttleBody(1, 100, TimeUnit.MILLISECONDS))
            val started = System.nanoTime()
            assertEquals("offline", service.search(seconds = 1).code())
            assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started) < 8)
        }
    }

    @Test fun everySearchHasATotalLimit() {
        val limits = mutableListOf<Long>()
        val client = http.newBuilder().addInterceptor { limits += TimeUnit.NANOSECONDS.toSeconds(it.call().timeout().timeoutNanos()); it.proceed(it.request()) }.build()
        repeat(2) { server.enqueue(answer(200, "{}")) }
        runBlocking {
            SearxngSearch(server.url("/"), client).search("q", 1)
            GoogleGroundingSearch.forGemini("${server.url("/")}", KEY, "gemini", client).search("q", 1)
        }
        assertEquals(listOf(60L, 120L), limits)
    }

    @Test fun cancellingIsNoFailureAndReturnsAtOnce() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val search = async(Dispatchers.Default) { SearxngSearch(server.url("/"), http).search("q", 1) }
        server.takeRequest(5, TimeUnit.SECONDS)
        withTimeout(2_000) { search.cancelAndJoin() }
        assertTrue(runCatching { search.await() }.exceptionOrNull() is CancellationException)
    }

    @Test fun anUnusableKeyNeverLeavesThePhone() = runBlocking {
        val url = server.url("/")
        for (key in listOf("", "  ", "a\nb", "schlüssel", "a\u200Bb")) {
            val made = listOf(JinaSearch(key, http, url), ExaSearch(key, http, url), DeepSeekSearch(key, http, url), OllamaSearch(key, http, url),
                GoogleGroundingSearch.forGemini("$url", key, "m", http)) + if (key.isBlank()) emptyList() else listOf(YouSearch(key, http, url, url))
            made.forEach { assertEquals("authentication_failed", it.search("q", 1).code()) }
        }
        assertEquals(0, server.requestCount)
    }

    @Test fun aRedirectToAnotherHostGetsNoKey() {
        val other = MockWebServer().also { it.start() }
        val away = other.url("/taken").newBuilder().host("127.0.0.1").build()
        val start = server.url("/").newBuilder().host("localhost").build()
        for (service in keyed) for (status in listOf(301, 302, 307, 308)) {
            server.enqueue(answer(status).setHeader("Location", "$away"))
            other.enqueue(answer(200, "{}"))
            runBlocking { service.make(http, start, 20).search("q", 1) }
            val taken = other.takeRequest(5, TimeUnit.SECONDS) ?: continue
            assertFalse("${service.name} $status", KEY in taken.headers.toString() || KEY in taken.path!!)
        }
        other.shutdown()
    }

    @Test fun searchesTakeTheProxyAndADeadOneIsNamed() {
        val url = "http://search.example.test/".toHttpUrl()
        val net = NetProxy { "http://127.0.0.1:${server.port}" }.client()
        server.enqueue(answer(200, """{"results":[]}"""))
        assertEquals(0, hits(runBlocking { SearxngSearch(url, net).search("q", 1) }).size)
        assertEquals("GET http://search.example.test/search?q=q&format=json HTTP/1.1", server.takeRequest().requestLine)

        server.enqueue(answer(407))
        val login = runBlocking { ExaSearch(KEY, net, url).search("q", 1) } as WebSearchResult.Failure
        assertEquals("offline", login.code)
        assertTrue(login.message, "proxy" in login.message)

        val port = ServerSocket(0).use { it.localPort }
        val dead = NetProxy { "http://127.0.0.1:$port" }.client()
        val gone = runBlocking { SearxngSearch(url, dead).search("q", 1) } as WebSearchResult.Failure
        assertEquals("offline", gone.code)
        assertTrue(gone.message, "proxy cannot be reached" in gone.message)
    }

    @Test fun aPaidSearchStillAnswersAProxyThatAsksForTheLogin() {
        val net = NetProxy { "http://u:p@127.0.0.1:${server.port}" }.client()
        server.enqueue(answer(407).setHeader("Proxy-Authenticate", "Basic realm=\"p\""))
        server.enqueue(answer(200, """{"results":[]}"""))
        assertEquals(0, hits(runBlocking { ExaSearch(KEY, net, "http://search.example.test/".toHttpUrl()).search("q", 1) }).size)
    }

    @Test fun eachServiceIsAskedInItsOwnWay() {
        fun sent(service: Service, query: String = "a&b=c#d ü😀"): Triple<String, String, String> {
            server.enqueue(answer(200, "{}"))
            service.search(3, query = query)
            return server.takeRequest().let { r ->
                assertEquals("application/json", r.getHeader("Accept"))
                assertEquals("Ezer (+https://github.com/shlokkokk/Ezer)", r.getHeader("User-Agent"))
                Triple(r.requestLine, (r.getHeader("X-API-Key") ?: r.getHeader("Authorization")).orEmpty(), r.body.readUtf8())
            }
        }
        val q = "a&b=c#d ü😀"
        fun json(text: String) = Json.parseToJsonElement(text).jsonObject
        val bodies = mapOf(
            "you" to """{"query":"$q","count":3}""", "jina" to """{"q":"$q","num":3}""",
            "exa" to """{"query":"$q","numResults":3,"contents":{"highlights":true}}""",
            "deepseek" to """{"query":"$q","count":3,"need_content":false}""", "ollama" to """{"query":"$q","max_results":3}""",
        )
        for (service in keyed.filter { it.name in bodies }) {
            val (line, key, body) = sent(service)
            assertEquals("POST / HTTP/1.1", line)
            assertEquals(if (service.name == "you") KEY else "Bearer $KEY", key)
            assertEquals(json(bodies.getValue(service.name)), json(body))
        }
        for (service in plain) {
            val (line, key) = sent(service)
            assertEquals("", key)
            val url = server.url(line.split(' ')[1])
            assertEquals(q, url.queryParameter(if (service.name == "searxng") "q" else "query"))
        }
    }

    @Test fun snippetsComeFromTheirFields() {
        fun snippet(service: Service, fields: String): String {
            server.enqueue(answer(200, service.body("""{"url":"https://a.example/",$fields}""")))
            return hits(service.search()).single().snippet
        }
        val (you, jina, exa, deepseek, ollama) = keyed
        assertEquals("d", snippet(you, """"description":"d","snippets":["s"]"""))
        assertEquals("s", snippet(you, """"description":"","snippets":["s","t"]"""))
        assertEquals("c", snippet(jina, """"content":"c""""))
        assertEquals("a … b", snippet(exa, """"highlights":["a"," ","b"],"summary":"s""""))
        assertEquals("s", snippet(exa, """"highlights":[],"summary":"s","text":"t""""))
        assertEquals("s", snippet(deepseek, """"snippet":" ","summary":"s""""))
        assertEquals("c", snippet(ollama, """"content":"c""""))
    }

    @Test fun theSearxngPageIsFoundFromEveryBase() {
        for ((base, page) in mapOf("/" to "/search", "/search" to "/search", "/search/" to "/search/", "/searx" to "/searx/search", "/searx/" to "/searx/search")) {
            server.enqueue(answer(200, "{}"))
            runBlocking { SearxngSearch(server.url(base), http).search("q", 1) }
            assertEquals("$page?q=q&format=json", server.takeRequest().path)
        }
        server.enqueue(answer(403))
        assertTrue("search.formats" in (plain[1].search() as WebSearchResult.Failure).message)
    }

    @Test fun addressesWithALoginAreRefusedAndEndpointsHaveNoQuery() {
        listOf("ftp://a/", "a.example", "", "https://u:p@a.example/", "https://u@a.example/").forEach {
            assertNull(it, WebAddresses.page(it))
            assertNull(it, WebAddresses.endpoint(it))
        }
        listOf("https://a.example/?", "https://a.example/?q=1", "https://a.example/#x").forEach {
            assertNull(it, WebAddresses.endpoint(it))
            assertEquals("a.example", WebAddresses.page(" $it ")!!.host)
        }
        listOf("https://api.exa.ai/search", "https://s.jina.ai/").forEach { assertEquals(it, "${WebAddresses.endpoint(it)}") }
    }

    @Test fun theSavedWordsOfTheProvidersStay() = assertEquals(
        listOf("google", "you", "jina", "exa", "deepseek", "searxng", "ollama"), WebSearchProvider.entries.map { it.wire },
    )

    private companion object {
        const val KEY = "key-1234"
    }
}
