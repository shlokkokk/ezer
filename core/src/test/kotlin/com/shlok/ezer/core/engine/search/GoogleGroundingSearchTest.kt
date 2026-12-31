package com.shlok.ezer.core.engine.search

import com.shlok.ezer.core.model.KeyLedger
import com.shlok.ezer.core.search.WebSearchHit
import com.shlok.ezer.core.search.WebSearchResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GoogleGroundingSearchTest {
    private lateinit var server: MockWebServer
    private val http = OkHttpClient()

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    private fun search(
        base: String = "${server.url("/")}", key: String = "k1", model: String = "gemini", headers: Map<String, String> = emptyMap(),
        keys: (() -> String?)? = null, ledger: KeyLedger? = null, query: String = "q", count: Int = 5,
    ): WebSearchResult = runBlocking { GoogleGroundingSearch.forGemini(base, key, model, http, headers, keys, ledger).search(query, count) }

    private fun WebSearchResult.code() = (this as? WebSearchResult.Failure)?.code
    private fun hits(r: WebSearchResult) = (r as WebSearchResult.Success).hits
    private fun answer(body: String, status: Int = 200) = server.enqueue(MockResponse().setResponseCode(status).setBody(body))
    private fun grounded(parts: String, chunks: String = "", supports: String = "", more: String = "") =
        answer("""{"candidates":[{"content":{"parts":[$parts]},"groundingMetadata":{"groundingChunks":[$chunks],"groundingSupports":[$supports]}$more}]}""")

    private fun text(t: String) = """{"text":${JsonPrimitive(t)}}"""
    private fun chunk(url: String, title: String = "T") = """{"web":{"uri":"$url","title":"$title"}}"""

    private class Book : KeyLedger {
        val lines = mutableListOf<String>()
        override fun rejected(key: String, retryAfterMs: Long?, status: Int) { lines += "$key $status $retryAfterMs" }
        override fun accepted(key: String) { lines += "$key ok" }
    }

    @Test fun theModelIsFoundFromEveryUsualSpelling() {
        for ((base, model) in listOf("" to "gemini", "/" to " models/gemini ", "/v1beta/" to "gemini", "/v1beta" to "gemini")) {
            answer("""{"candidates":[]}""")
            search(server.url("/").toString().trimEnd('/') + base, model = model)
            assertEquals("/v1beta/models/gemini:generateContent", server.takeRequest().path)
        }
    }

    @Test fun aModelNameCannotLeadSomewhereElse() {
        for (model in listOf("", " ", "a/../b", "..", "m?x=1", "m#x", "m%2f", "a b", "/m", "a\\b")) assertEquals(model, "invalid_config", search(model = model).code())
        assertEquals("invalid_config", search(base = "nonsense").code())
        assertEquals(0, server.requestCount)
    }

    @Test fun ownHeadersAreSentAndBadOnesAreAFailure() {
        answer("{}")
        search(headers = mapOf("user-agent" to "Mine", "X-Session" to "s", "Accept" to "text/x"))
        val sent = server.takeRequest()
        assertEquals(listOf("Mine", "s", "application/json", "k1"), listOf("User-Agent", "X-Session", "Accept", "x-goog-api-key").map(sent::getHeader))
        assertEquals("invalid_config", search(headers = mapOf("bad name" to "x")).code())
        assertEquals("authentication_failed", search(headers = mapOf("X-A" to "a\nb")).code())
        assertEquals(1, server.requestCount)
    }

    @Test fun aBlankQueryAsksNobody() {
        assertEquals(0, hits(search(query = "  ")).size)
        assertEquals(0, server.requestCount)
    }

    @Test fun sentencesGoToTheirSourcesByTextOrBytePosition() {
        // "Größe" is 7 bytes long, and the answer begins with a line break that counts too.
        grounded(
            """{"thought":true,"text":"hidden"},${text("\nGröße 😀. Zwei.")}""",
            """${chunk("https://a.example/", "A")},{"web":{"title":"no address"}},${chunk("https://c.example/", "")}""",
            """{"groundingChunkIndices":[0,9,-1],"segment":{"startIndex":1,"endIndex":14}},
               {"groundingChunkIndices":[2,2],"segment":{"text":"Zwei."}},
               {"groundingChunkIndices":[2],"segment":{"startIndex":15,"endIndex":999}},
               {"groundingChunkIndices":[2],"segment":{"startIndex":9,"endIndex":3}}""",
        )
        assertEquals(
            listOf(WebSearchHit("A", "https://a.example/", "Größe 😀. Zwei."), WebSearchHit("https://c.example/", "https://c.example/", "Zwei.")),
            hits(search()),
        )
    }

    @Test fun aPositionInANamedPartCountsFromThatPart() {
        grounded(
            "${text("One.")},${text("Two is here.")}", "${chunk("https://a.example/")},${chunk("https://b.example/")}",
            """{"groundingChunkIndices":[1],"segment":{"partIndex":1,"startIndex":0,"endIndex":3}}""",
        )
        assertEquals("Two", hits(search())[1].snippet)
    }

    @Test fun theSameSourceIsOneHitWithAllItsSentences() {
        grounded(
            text("X. One. Two."), "${chunk("https://a.example/", "First")},${chunk("https://b.example/")},${chunk("https://a.example/", "Second")}",
            """{"groundingChunkIndices":[0,2],"segment":{"text":"One."}},{"groundingChunkIndices":[2],"segment":{"text":"Two."}}""",
        )
        val hits = hits(search())
        assertEquals(listOf("https://a.example/", "https://b.example/"), hits.map { it.url })
        assertEquals("First", hits[0].title)
        assertEquals("One. Two.\nX. One. Two.", hits[0].snippet)
        assertEquals("a source without a sentence has the answer", "X. One. Two.", hits[1].snippet)
    }

    @Test fun anAnswerWithoutSourcesPointsToTheGooglePage() {
        grounded(text(" The answer. "))
        assertEquals(listOf(WebSearchHit("Google Search: a&b", "https://www.google.com/search?q=a%26b", "The answer.")), hits(search(query = "a&b")))
    }

    @Test fun refusalsAreNamedAndEmptyAnswersAreNoFailure() {
        for (reason in listOf("SAFETY", "RECITATION", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII")) {
            grounded("", more = ""","finishReason":"$reason"""")
            assertEquals("content_refused", search().code())
        }
        answer("""{"promptFeedback":{"blockReason":"SAFETY"},"candidates":[]}""")
        assertEquals("content_refused", search().code())
        answer("""{"candidates":[]}""")
        assertEquals(0, hits(search()).size)
        grounded("""{"thought":true,"text":"only thoughts"}""", more = ""","finishReason":"STOP"""")
        assertEquals(0, hits(search()).size)
    }

    private val invalidKey = """{"error":{"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT"}}"""

    @Test fun aRefusedKeyGivesWayToTheNextOne() {
        val book = Book()
        val keys = listOf("k1", "k2", "k3", "k4").iterator()
        answer(invalidKey, 400)
        answer("{}", 401)
        answer("""{"error":{"message":"retry in 12.5s","status":"RESOURCE_EXHAUSTED"}}""", 429)
        answer("""{"candidates":[]}""")
        assertEquals(0, hits(search(keys = keys::next, ledger = book)).size)
        assertEquals(listOf("k1 401 null", "k2 401 null", "k3 429 12500", "k4 ok"), book.lines)
        assertEquals(listOf("k1", "k2", "k3", "k4"), List(4) { server.takeRequest().getHeader("x-goog-api-key") })
    }

    @Test fun eachKeyIsSentAtMostOnce() {
        for (after in listOf<List<String?>>(listOf("k1"), listOf(null), listOf(" "), listOf("k2", "k1"), listOf("k2", "k2"))) {
            val keys = (listOf("k1") + after).iterator()
            repeat(4) { answer("""{"error":{"message":"retry in 12.5s"}}""", 429) }
            val before = server.requestCount
            val failure = search(key = "fixed", keys = { if (keys.hasNext()) keys.next() else after.last() }, ledger = Book()) as WebSearchResult.Failure
            assertEquals("rate_limited", failure.code)
            assertEquals(13L, failure.retryAfterSeconds)
            assertEquals("$after", if ("k2" in after) 2 else 1, server.requestCount - before)
            server.shutdown()
            setUp()
        }
    }

    @Test fun withoutASupplierOrALedgerTheFixedKeyIsTriedOnce() {
        answer(invalidKey, 400)
        assertEquals("authentication_failed", search(keys = { " " }).code())
        assertEquals("k1", server.takeRequest().getHeader("x-goog-api-key"))
        assertEquals(1, server.requestCount)
    }

    @Test fun aKeyWithoutThisModelIsNotReportedAsBad() {
        val book = Book()
        val keys = listOf("k1", "k2").iterator()
        answer("""{"error":{"message":"You do not have access to the model","status":"PERMISSION_DENIED"}}""", 403)
        answer("""{"candidates":[]}""")
        search(keys = keys::next, ledger = book)
        assertEquals(listOf("k2 ok"), book.lines)
    }

    @Test fun aHugeErrorPageDoesNotStopTheKeyChangeAndAServerErrorDoes() {
        val book = Book()
        val keys = listOf("k1", "k2").iterator()
        answer("x".repeat(3_000_000), 401)
        answer("{}", 500)
        assertEquals("service_unavailable", search(keys = keys::next, ledger = book).code())
        assertEquals(listOf("k1 401 null"), book.lines)
        assertEquals(2, server.requestCount)
    }

    @Test fun aSupplierThatBreaksIsAFailureAndNoException() {
        val result = search(keys = { error("k1 store is broken") }, ledger = Book())
        assertTrue(result is WebSearchResult.Failure)
        assertFalse("k1" in (result as WebSearchResult.Failure).message)
    }
}
