package com.shlok.ezer.core.engine.search

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object WebAddresses {
    /** The address of a page to read. */
    fun page(raw: String): HttpUrl? =
        raw.trim().toHttpUrlOrNull()?.takeIf { it.encodedUsername.isEmpty() && it.encodedPassword.isEmpty() }

    /** The base address of a search service. */
    fun endpoint(raw: String): HttpUrl? = page(raw)?.takeIf { it.encodedQuery == null && it.encodedFragment == null }

    /** [raw] as it is when it can be the source of an answer: absolute, http or https, and short enough to be opened later. */
    internal fun source(raw: String): String? = raw.trim().takeIf { text ->
        text.length <= MAX_SOURCE && WEB.any { text.startsWith(it, ignoreCase = true) } && text.toHttpUrlOrNull() != null
    }

    private const val MAX_SOURCE = 4_000
    private val WEB = listOf("http://", "https://")
}
