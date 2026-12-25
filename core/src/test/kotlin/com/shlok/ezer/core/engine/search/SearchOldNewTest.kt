package com.shlok.ezer.core.engine.search

import com.shlok.ezer.core.search.WebFetchResult
import com.shlok.ezer.core.search.WebSearch
import com.shlok.ezer.core.search.WebSearchHit
import com.shlok.ezer.core.search.WebSearchResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.ServerSocketFactory
import javax.net.SocketFactory
import kotlin.random.Random
import com.shlok.ezer.core.search.DeepSeekSearch as OldDeepSeek
import com.shlok.ezer.core.search.DirectFetch as OldDirect
import com.shlok.ezer.core.search.ExaSearch as OldExa
import com.shlok.ezer.core.search.GoogleGroundingSearch as OldGoogle
import com.shlok.ezer.core.search.JinaSearch as OldJina
import com.shlok.ezer.core.search.OllamaFetch as OldOllamaFetch
import com.shlok.ezer.core.search.OllamaSearch as OldOllama
import com.shlok.ezer.core.search.SearxngSearch as OldSearxng
import com.shlok.ezer.core.search.WebFetch as OldFetchAddresses
import com.shlok.ezer.core.search.YouSearch as OldYou

/** The same answers and pages through the part in use and this one. Only the differences that are wanted may show. */
class SearchOldNewTest {
    private lateinit var server: MockWebServer
    /** Small packets go out at once on both sides. Otherwise each of the thousands of requests waits 40 ms for the other side. */
    private val http = OkHttpClient.Builder().socketFactory(object : SocketFactory() {
        override fun createSocket(): Socket = Socket().apply { tcpNoDelay = true }
        override fun createSocket(host: String, port: Int) = error("not used")
        override fun createSocket(host: InetAddress, port: Int) = error("not used")
        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int) = error("not used")
        override fun createSocket(host: InetAddress, port: Int, localHost: InetAddress, localPort: Int) = error("not used")
    }).build()
    private val serverSockets = object : ServerSocketFactory() {
        override fun createServerSocket(): ServerSocket = object : ServerSocket() {
            override fun accept(): Socket = super.accept().apply { tcpNoDelay = true }
        }
        override fun createServerSocket(port: Int) = error("not used")
        override fun createServerSocket(port: Int, backlog: Int) = error("not used")
        override fun createServerSocket(port: Int, backlog: Int, address: InetAddress) = error("not used")
    }
    private val random = Random(20261225)
    private fun <T> List<T>.any1(): T = this[random.nextInt(size)]

    @Before fun setUp() { server = MockWebServer().also { it.serverSocketFactory = serverSockets; it.start() } }
    @After fun tearDown() { server.shutdown() }

    private class Pair2(val list: String, val old: WebSearch, val new: WebSearch)

    private fun services(): List<Pair2> {
        val u = server.url("/x")
        return listOf(
            Pair2("web", OldYou("k", http, u, u), YouSearch("k", http, u, u)), Pair2("web", OldYou(null, http, u, u), YouSearch(null, http, u, u)),
            Pair2("data", OldJina("k", http, u), JinaSearch("k", http, u)), Pair2("results", OldExa("k", http, u), ExaSearch("k", http, u)),
            Pair2("results", OldDeepSeek("k", http, u), DeepSeekSearch("k", http, u)), Pair2("results", OldOllama("k", http, u), OllamaSearch("k", http, u)),
            Pair2("results", OldSearxng(u, http), SearxngSearch(u, http)),
        )
    }

    private fun google(headers: Map<String, String> = emptyMap()) = Pair2(
        "", OldGoogle.forGemini("${server.url("/")}", "k", "gemini", http, headers), GoogleGroundingSearch.forGemini("${server.url("/")}", "k", "gemini", http, headers),
    )

    /** What goes over the wire, and what comes back without the free text of a failure. */
    private fun ask(search: WebSearch, query: String, count: Int, answer: MockResponse): Pair<Any?, Any> {
        server.enqueue(answer.clone())
        val result = runBlocking { search.search(query, count) }
        val r = server.takeRequest(5, TimeUnit.SECONDS)!!
        val headers = r.headers.names().map { it.lowercase() }.sorted().associateWith { r.getHeader(it) } - "content-length"
        val body = r.body.readUtf8().let { if (it.isEmpty()) null else Json.parseToJsonElement(it) }
        return listOf(r.requestLine, headers, body) to if (result is WebSearchResult.Failure) result.code to result.retryAfterSeconds else result
    }

    private fun same(pair: Pair2, answer: MockResponse, about: String, query: String = listOf("q", "a&b=c#d", "ü 😀", "+").any1(), count: Int = random.nextInt(-1, 13)) {
        val old = ask(pair.old, query, count, answer)
        val new = ask(pair.new, query, count, answer)
        assertEquals("request of ${pair.new.javaClass.simpleName}", old.first, new.first)
        assertEquals("${pair.new.javaClass.simpleName} $count $about", old.second, new.second)
    }

    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setBody(body)

    private fun item(): String {
        val texts = listOf("\"a\"", "\" b \"", "\"\"", "5", "true", "null", "\"${"😀x".repeat(400)}\"", "{}")
        val fields = listOf("description", "content", "snippet", "summary", "text").filter { random.nextBoolean() }.map { "\"$it\":${texts.any1()}" } +
            listOf("snippets", "highlights").filter { random.nextBoolean() }.map { "\"$it\":${listOf("[]", "[\"h1\",\"h2\"]", "[\"x\"]", "null").any1()}" }
        return (listOf("\"title\":${texts.dropLast(2).any1()}", "\"url\":\"https://a.example/${random.nextInt(50)}\"") + fields).joinToString(",", "{", "}")
    }

    @Test fun answersOfServicesAreReadTheSame() {
        for (pair in services()) repeat(60) {
            val items = List(random.nextInt(14)) { item() }.joinToString()
            val body = if (pair.list == "web") """{"results":{"web":[$items]}}""" else """{"${pair.list}":[$items]}"""
            same(pair, json(body), body)
        }
        // Wanted: You.com counts after dropping bad items, so the bad ones come with room to spare here.
        for (pair in services()) for (bad in listOf("{}", "7", "null", "[]", "{\"url\":\"\"}", "{\"url\":null}")) {
            val items = "$bad,${item()}"
            same(pair, json(if (pair.list == "web") """{"results":{"web":[$items]}}""" else """{"${pair.list}":[$items]}"""), items, count = 5)
        }
    }

    @Test fun troubleOfServicesIsNamedTheSame() {
        val bodies = listOf("", "null", "[]", "{}", "<html>", "{\"results\":null}", "{\"results\":{}}", "{\"results\":[]}", "{\"data\":null}", "{\"results\":{\"web\":null}}",
            "{\"results\":{\"web\":{}}}", "{\"status\":42206}", "{\"message\":\"No Search results\"}")
        for (pair in services() + google()) {
            for (body in bodies) same(pair, json(body), body)
            for (status in listOf(400, 401, 402, 403, 404, 422, 429, 500, 502, 503)) for (body in listOf("", "{\"status\":42206}", "{\"message\":\"no search results.\"}")) {
                same(pair, json(body, status), "$status $body")
            }
            // Wanted: the services other than Google now also read a date and a decimal number.
            for (wait in listOf("7", "0", "-3", "soon")) same(pair, json("{}", 429).setHeader("Retry-After", wait), "wait $wait")
        }
    }

    @Test fun answersOfGoogleAreReadTheSame() {
        val words = listOf("One.", "Größe 😀.", "Two is longer.", "Three")
        repeat(500) {
            val answer = List(random.nextInt(1, 4)) { words.any1() }.joinToString(" ")
            val parts = answer.chunked(5).joinToString { "{\"text\":${JsonPrimitive(it)}}" } + if (random.nextBoolean()) ",{\"thought\":true,\"text\":\"hidden\"}" else ""
            val chunks = List(random.nextInt(4)) {
                listOf("""{"web":{"uri":"https://a.example/${random.nextInt(3)}","title":"t$it"}}""", """{"web":{"url":"https://b.example/$it"}}""", """{"web":{"title":"x"}}""", "{}", "5").any1()
            }
            val supports = List(random.nextInt(4)) {
                val segment = if (random.nextBoolean()) "\"text\":${JsonPrimitive(words.any1())}" else "\"startIndex\":${random.nextInt(4)},\"endIndex\":${random.nextInt(40)}"
                """{"groundingChunkIndices":[${random.nextInt(-1, 5)},${random.nextInt(4)}],"segment":{$segment}}"""
            }
            val finish = listOf("STOP", "SAFETY", "SPII").any1()
            val body = """{"candidates":[{"finishReason":"$finish","content":{"parts":[${if (random.nextInt(8) == 0) "" else parts}]},
                "groundingMetadata":{"groundingChunks":[${chunks.joinToString()}],"groundingSupports":[${supports.joinToString()}]}}]}"""
            same(google(mapOf("X-S" to "1")), json(body), body)
        }
        for (body in listOf("""{"candidates":[]}""", """{"candidates":{}}""", """{"candidates":[{}]}""", """{"promptFeedback":{"blockReason":"X"}}""", """{"promptFeedback":{"blockReason":""},"candidates":[]}""")) {
            same(google(), json(body), body)
        }
    }

    private val long = "A sentence of the page that is long enough. ".repeat(6)

    /** Wanted: a block inside a list item or a table cell stays there, so those have only words here. */
    private fun html(depth: Int = 0): String {
        val inner = { if (depth > 3) "deep" else List(random.nextInt(1, 4)) { html(depth + 1) }.joinToString(listOf("", " ", "\n").any1()) }
        return listOf(
            { listOf("word", "two  words", "a &amp; b", "x\u00A0y", "ü").any1() }, { "<p>${inner()}</p>" }, { "<div>${inner()}</div>" }, { "<h2>Title ${random.nextInt(9)}</h2>" },
            { "<ul><li>one</li><li>${listOf("two", "<b>two</b> words", "<a href=/l>two</a>").any1()}</li></ul>" }, { "<b>bold</b>" }, { "line<br>line" }, { "<nav>menu <a href=/m>m</a></nav>" }, { "<span>${inner()}</span>" },
            { "<a href='/p${random.nextInt(9)}'>link</a>" }, { "<pre>  code\n\tcode  x</pre>" }, { "<script>var x</script>" }, { "<footer>foot</footer>" }, { "<blockquote>${inner()}</blockquote>" },
            { "<table><tr><th>h</th><th>k</th></tr><tr><td>a</td><td><b>b</b> c</td></tr></table>" }, { "<section>${inner()}</section>" }, { "<div hidden>secret</div>" }, { "<button>press</button>" },
        ).any1()()
    }

    private fun read(page: MockResponse): Pair<Any?, Any?> {
        val url = "${server.url("/dir/page")}"
        repeat(2) { server.enqueue(page.clone()) }
        val old = runBlocking { OldDirect(http).fetch(url) }
        val new = runBlocking { DirectFetch(http).fetch(url) }
        val sent = List(2) { server.takeRequest(5, TimeUnit.SECONDS)!!.headers }
        assertEquals(sent[0], sent[1])
        return shown(old) to shown(new)
    }

    private fun shown(r: WebFetchResult): Any? = when (r) {
        is WebFetchResult.Failure -> r.code
        // Wanted: table rows follow each other without an empty line.
        is WebFetchResult.Success -> r.page.copy(text = r.page.text.replace(Regex("(?<=h \\| k)\n+"), "\n"))
    }

    @Test fun pagesAreReadTheSame() {
        val problems = List(400) {
            val body = List(random.nextInt(1, 6)) { html() }.joinToString("\n")
            val page = listOf("<html><head><title> T $it </title></head><body>$body<p>$long</p></body></html>", "<body><nav>x</nav><main>$long$body</main></body>",
                "<body><p>outside</p><article>$long$body</article></body>").any1()
            val (old, new) = read(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(page))
            if (old == new) null else "$page\n--- old\n$old\n--- new\n$new"
        }.filterNotNull()
        assertTrue("${problems.size} differences\n" + problems.sortedBy { it.length }.take(6).joinToString("\n=======\n"), problems.isEmpty())
    }

    @Test fun otherAnswersOfPagesAreTheSame() {
        for (type in listOf("text/plain", "text/css", "application/json", "application/rss+xml", "application/xml", "application/pdf", "image/png", "application/xhtml+xml", "text/html")) {
            for (body in listOf("", " text ", long, "{\"a\":1}")) {
                val (old, new) = read(MockResponse().setHeader("Content-Type", type).setBody(body))
                assertEquals("$type $body", old, new)
            }
        }
        for (status in listOf(201, 204, 400, 403, 404, 429, 500)) {
            val (old, new) = read(MockResponse().setResponseCode(status))
            assertEquals("$status", old, new)
        }
    }

    @Test fun ollamaReadsPagesTheSame() = runBlocking {
        for (body in listOf("""{"title":"T","content":" c ","links":["https://a.example/"," https://a.example/",""]}""", """{"content":""}""", "{}", "[]", """{"content":"c"}""", """{"content":"c","links":null}""")) {
            for (status in listOf(200, 401, 429, 500)) {
                repeat(2) { server.enqueue(json(body, status)) }
                assertEquals(body, shown(OldOllamaFetch("k", http, server.url("/")).fetch("https://b.example/x")), shown(OllamaFetch("k", http, server.url("/")).fetch("https://b.example/x")))
            }
        }
    }

    @Test fun addressesAreCheckedTheSame() {
        val texts = List(500) {
            listOf("", " ").any1() + listOf("http", "https", "HTTPS", "ftp", "").any1() + listOf("://", ":", "").any1() + listOf("", "u@", "u:p@", "@").any1() +
                listOf("a.example", "10.0.0.1:8080", "nas", "[::1]", "", "b ad").any1() + listOf("", "/", "/s/search", "?", "?q=1", "#", "#x").any1()
        }
        for (t in texts) {
            assertEquals(t, OldFetchAddresses.parseUrl(t), WebAddresses.page(t))
            assertEquals(t, WebSearch.parseEndpoint(t), WebAddresses.endpoint(t))
        }
        assertEquals(WebSearchHit("t", "https://a.example", "s"), hit("t", "https://a.example", "s"))
        assertTrue("https://a.example".toHttpUrlOrNull() != null)
    }
}
