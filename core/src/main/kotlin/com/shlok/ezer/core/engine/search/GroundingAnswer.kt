package com.shlok.ezer.core.engine.search

import com.shlok.ezer.core.engine.net.scalar
import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.search.WebSearchHit
import com.shlok.ezer.core.search.WebSearchResult
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl

/** Reads the answer of a Gemini model that searched with Google. */
internal object GroundingAnswer {
    private class Source(val title: String, val url: String) {
        val sentences = LinkedHashSet<String>()
    }

    fun read(root: JsonObject, query: String, count: Int): WebSearchResult {
        if ((root["promptFeedback"] as? JsonObject)?.text("blockReason").orEmpty().isNotEmpty()) return refused()
        val candidates = root["candidates"] as? JsonArray ?: return Trouble.badAnswer().ofSearch()
        val candidate = candidates.firstOrNull() as? JsonObject ?: return WebSearchResult.Success(emptyList())
        val parts = (candidate["content"] as? JsonObject)?.objects("parts").orEmpty()
        val answer = parts.filterNot { it.scalar("thought") == "true" }.joinToString("") { it.str("text").orEmpty() }
        val sources = sources(candidate["groundingMetadata"] as? JsonObject, answer, parts)
        val hits = sources.mapIndexedNotNull { i, s -> hit(s.title, s.url, snippet(s, answer.trim(), first = i == 0)) }
        return when {
            hits.isNotEmpty() -> WebSearchResult.Success(hits.take(count))
            answer.isNotBlank() -> WebSearchResult.Success(listOfNotNull(answerOnly(query, answer)))
            candidate.text("finishReason") in REFUSALS -> refused()
            else -> WebSearchResult.Success(emptyList())
        }
    }

    /** In the order Google lists them, each address once. */
    private fun sources(grounding: JsonObject?, answer: String, parts: List<JsonObject>): List<Source> {
        val byUrl = LinkedHashMap<String, Source>()
        // The sentences point to a place in this list, so a chunk without a usable address keeps its place.
        val chunks = (grounding?.get("groundingChunks") as? JsonArray).orEmpty().map { chunk ->
            val web = (chunk as? JsonObject)?.get("web") as? JsonObject
            web?.firstText("uri", "url")?.let(WebAddresses::source)?.let { url -> byUrl.getOrPut(url) { Source(web.text("title").ifEmpty { url }, url) } }
        }
        for (support in grounding?.objects("groundingSupports").orEmpty()) {
            val sentence = (support["segment"] as? JsonObject)?.let { sentence(it, answer, parts) }.orEmpty().ifEmpty { null } ?: continue
            (support["groundingChunkIndices"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.intOrNull?.let(chunks::getOrNull) }
                .forEach { it.sentences += sentence }
        }
        return byUrl.values.toList()
    }

    /** The positions count UTF-8 bytes, in one part when that is named, else in the whole answer. */
    private fun sentence(segment: JsonObject, answer: String, parts: List<JsonObject>): String {
        segment.text("text").let { if (it.isNotEmpty()) return it }
        val part = segment.scalar("partIndex")?.toIntOrNull()
        val bytes = (if (part == null) answer else parts.getOrNull(part)?.str("text").orEmpty()).toByteArray()
        val start = (segment.scalar("startIndex") ?: "0").toIntOrNull() ?: return ""
        val end = segment.scalar("endIndex")?.toIntOrNull() ?: return ""
        return if (start in 0 until end && end <= bytes.size) String(bytes, start, end - start, Charsets.UTF_8).trim() else ""
    }

    private fun snippet(source: Source, answer: String, first: Boolean): String {
        val own = source.sentences.joinToString(" ")
        return when {
            own.isEmpty() || (first && answer.startsWith(own)) -> answer
            first && answer !in own -> "$own\n$answer"
            else -> own
        }
    }

    private fun answerOnly(query: String, answer: String): WebSearchHit? = hit(
        "Google Search: $query",
        "https://www.google.com/search".toHttpUrl().newBuilder().addQueryParameter("q", query).build().toString(),
        answer,
    )

    private fun refused() = Trouble("content_refused", "Google refused to answer this search.").ofSearch()

    private val REFUSALS = setOf("SAFETY", "RECITATION", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII")
}
