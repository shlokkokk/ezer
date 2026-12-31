package com.shlok.ezer.core.engine.search

import com.shlok.ezer.core.engine.net.scalar
import com.shlok.ezer.core.search.WebSearchHit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** One result, or null when it has no address that can be opened. */
internal fun hit(title: String, url: String, snippet: String): WebSearchHit? =
    WebAddresses.source(url)?.let { WebSearchHit(clipped(title.trim(), MAX_TITLE), it, clipped(snippet.trim(), MAX_SNIPPET)) }

/** The usual shape: a list of objects with `title` and `url`. Null when [list] is no list. */
internal fun JsonObject.hits(list: String, snippet: (JsonObject) -> String): List<WebSearchHit>? =
    objects(list)?.mapNotNull { hit(it.text("title"), it.text("url"), snippet(it)) }

internal fun JsonObject.objects(key: String): List<JsonObject>? = (this[key] as? JsonArray)?.filterIsInstance<JsonObject>()

internal fun JsonObject.text(key: String): String = scalar(key)?.trim().orEmpty()

/** The first of [keys] that holds any text. */
internal fun JsonObject.firstText(vararg keys: String): String = keys.firstNotNullOfOrNull { text(it).ifEmpty { null } }.orEmpty()

/** At most [max] code points and then `…`. */
private fun clipped(text: String, max: Int): String =
    if (text.length <= max || text.codePointCount(0, text.length) <= max) text
    else text.substring(0, text.offsetByCodePoints(0, max)) + "…"

private const val MAX_SNIPPET = 600
private const val MAX_TITLE = 300
