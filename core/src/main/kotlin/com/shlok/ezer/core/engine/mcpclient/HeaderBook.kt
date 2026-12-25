package com.shlok.ezer.core.engine.mcpclient

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Request

/** The server answered 401: it did not act on the request. */
internal class McpLoginRefusedException(message: String) : Exception(message)

/** The headers of the caller. [source] is asked before every request, so that a renewed login is used. */
internal class HeaderBook(
    private val fixed: Map<String, String> = emptyMap(),
    private val source: (suspend () -> Map<String, String>)? = null,
    private val renew: (suspend () -> Map<String, String>)? = null,
) {
    private val renewing = Mutex()

    @Volatile var last: Map<String, String> = fixed
        private set

    suspend fun current(): Map<String, String> = with(source)

    /** Other headers after [refused] got a 401, or null when there are none. Another request may have renewed the login meanwhile. */
    suspend fun after(refused: Map<String, String>): Map<String, String>? = renewing.withLock {
        with(source).takeIf { it != refused } ?: renew?.let { with(it) }?.takeIf { it != refused }
    }

    private suspend fun with(from: (suspend () -> Map<String, String>)?): Map<String, String> =
        (if (from == null) fixed else fixed + from()).also { last = it }

    companion object {
        /** Belong to the protocol. A header of the caller with such a name is left out. */
        private val OWN = setOf("accept", "content-type", "content-length", "mcp-session-id", "mcp-protocol-version")

        fun Request.Builder.callerHeaders(headers: Map<String, String>): Request.Builder = apply {
            headers.forEach { (name, value) ->
                if (name.lowercase() in OWN) return@forEach
                try {
                    header(name, value)
                } catch (e: IllegalArgumentException) {
                    // The original text shows the value, and that may be a key.
                    throw McpClientException("header ${name.take(60)} contains a character that is not allowed")
                }
            }
        }
    }
}
