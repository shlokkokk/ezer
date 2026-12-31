package com.shlok.ezer.core.engine.general

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.put

internal class Page(val rows: List<JsonObject>, val next: Int?)

/** As many as fit, and always at least one, so that reading on never stands still. */
internal fun page(all: List<JsonObject>, from: Int, chars: Int, length: (JsonObject) -> Int): Page {
    var used = 0
    val rows = all.drop(from).withIndex().takeWhile { (i, row) -> used += length(row); i == 0 || used <= chars }.map { it.value }
    return Page(rows, (from + rows.size).takeIf { rows.isNotEmpty() && it < all.size })
}

internal fun JsonObjectBuilder.page(name: String, all: List<JsonObject>, from: Int, chars: Int, length: (JsonObject) -> Int) {
    val page = page(all, from, chars, length)
    put(name, JsonArray(page.rows))
    page.next?.let { put("nextOffset", it) }
}
