package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.engine.tool.ArgProblem
import com.shlok.ezer.core.engine.tool.EngineTool
import com.shlok.ezer.core.engine.tool.RunningCall
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.search.WebFetch
import com.shlok.ezer.core.search.WebFetchResult
import com.shlok.ezer.core.search.WebPage
import com.shlok.ezer.core.search.WebSearch
import com.shlok.ezer.core.search.WebSearchHit
import com.shlok.ezer.core.search.WebSearchResult
import com.shlok.ezer.core.tool.ToolExecution
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SeveralLookupsTest {
    private val asked = ArrayList<String>()
    private var stopped = 0
    private val search = object : WebSearch {
        override suspend fun search(query: String, count: Int): WebSearchResult {
            asked += "$query/$count"
            try { delay(if (query == "slow") 3_000 else 1_000) } catch (e: Exception) { stopped++; throw e }
            return when {
                query == "broken" -> error("no route")
                query == "late" -> withTimeout(10) { delay(20); error("never") }
                "bad" in query -> WebSearchResult.Failure("rate_limited", "Too many: $query", 30)
                query == "none" -> WebSearchResult.Success(emptyList())
                else -> WebSearchResult.Success(listOf(WebSearchHit("About $query", "https://$query.example/", "text")))
            }
        }
    }
    private val fetch = object : WebFetch {
        override suspend fun fetch(url: String): WebFetchResult {
            asked += url
            delay(1_000)
            return if ("bad" in url) WebFetchResult.Failure("http_error", "HTTP 404") else WebFetchResult.Success(WebPage(url, url, "Title of $url", "x".repeat(40_000), emptyList()))
        }
    }

    private suspend fun EngineTool.ask(json: String): ToolExecution = run(ToolArgs(name, sheet, ToolArgs.parse(json)), RunningCall("c", 1, Part.ToolCall("c", name, json)))
    private fun JsonObject.parts(name: String) = getValue(name).jsonArray.map { it.jsonObject }
    private fun JsonObject.word(name: String) = getValue(name).jsonPrimitive.content

    @Test fun `searches run at the same time and keep their order`() = runTest {
        val r = WebSearchTool(search).ask("""{"query":"slow","count":3,"more":["lamp","desk"]}""")
        assertEquals(3_000, currentTime)
        assertEquals(listOf("slow/3", "lamp/3", "desk/3"), asked)
        assertEquals(listOf("slow", "lamp", "desk"), r.content.parts("searches").map { it.word("query") })
        assertTrue(r.content.parts("searches").all { "About ${it.word("query")}" in it.getValue("results").toString() })
        assertEquals(listOf("slow", "lamp", "desk"), r.observations.map { it.place!!.name.substringAfter("//").substringBefore(".") })
    }

    @Test fun `one that fails costs only its own answer`() = runTest {
        val r = WebSearchTool(search).ask("""{"query":"bad","more":["lamp","broken","late","none"]}""")
        assertEquals(JsonPrimitive(true), r.content["ok"])
        val parts = r.content.parts("searches").associateBy { it.word("query") }
        assertEquals(listOf("false", "true", "false", "false", "true"), parts.values.map { it.word("ok") })
        assertEquals("rate_limited", parts.getValue("bad").word("error"))
        assertEquals("30", parts.getValue("bad").word("retryAfterSeconds"))
        assertEquals("no route", parts.getValue("broken").word("message"))
    }

    @Test fun `when all fail the call fails`() = runTest {
        val r = WebSearchTool(search).ask("""{"query":"bad","more":["bad too"]}""")
        assertEquals(JsonPrimitive(false), r.content["ok"])
        assertEquals("Too many: bad", r.content.word("message"))
        assertTrue("fallback" in r.content)
    }

    @Test fun `the same thing twice is asked once and looks like a single search`() = runTest {
        val r = WebSearchTool(search).ask("""{"query":" lamp ","more":["lamp"]}""")
        assertEquals(listOf("lamp/5"), asked)
        assertTrue("results" in r.content)
        WebSearchTool(search).ask("""{"query":"desk","more":[]}""")
        WebSearchTool(search).ask("""{"query":"chair","more":null}""")
        assertEquals(listOf("lamp/5", "desk/5", "chair/5"), asked)
    }

    @Test fun `too many or empty ones are refused before anything is sent`() = runTest {
        for (more in listOf("""["a","b","c","d","e"]""", """["a"," "]""", """"a"""", """[1]""", """["${"q".repeat(501)}"]"""))
            assertThrows(more, ArgProblem::class.java) { kotlinx.coroutines.runBlocking { WebSearchTool(search).ask("""{"query":"x","more":$more}""") } }
        assertTrue(asked.isEmpty())
    }

    @Test fun `stopping the task stops all of them`() = runTest {
        val job = launch { WebSearchTool(search).ask("""{"query":"slow","more":["lamp","desk"]}""") }
        runCurrent()
        job.cancel()
        runCurrent()
        assertEquals(3, stopped)
        assertEquals(0, currentTime)
    }

    @Test fun `pages are read at the same time and share the room`() = runTest {
        val r = WebFetchTool(fetch).ask("""{"url":"https://a.example/","offset":100,"maxChars":30000,"more":["https://b.example/","https://bad.example/","nothing"]}""")
        assertEquals(1_000, currentTime)
        val pages = r.content.parts("pages")
        assertEquals(listOf("https://a.example/", "https://b.example/", "https://bad.example/", "nothing"), pages.map { it.word("asked") })
        assertEquals(listOf("true", "true", "false", "false"), pages.map { it.word("ok") })
        assertEquals("100", pages[0].word("offset"))
        assertFalse("offset" in pages[1])
        assertEquals("7500", pages[1].word("nextOffset"))
        assertTrue(r.content.toString().length < 30_000)
        assertEquals(2, r.observations.size)
    }

    @Test fun `a single page is answered as before`() = runTest {
        val r = WebFetchTool(fetch).ask("""{"url":"https://a.example/"}""")
        assertTrue("text" in r.content && "pages" !in r.content)
        assertEquals("12000", r.content.word("nextOffset"))
    }
}
