package com.shlok.ezer.core.engine.mcp

import com.shlok.ezer.core.engine.remote.ExternalDesk
import com.shlok.ezer.core.engine.remote.HttpRequest

/** Which AI is talking. The keys are saved on the phone with its chats: never change how they are built. */
internal class ClientNames(private val capacity: Int = 256) {
    private class Known(val owner: String, val name: String)

    // Older clients say their name once, and the next request may come over another connection.
    private val byConnection = object : LinkedHashMap<String, Known>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Known>) = size > capacity
    }

    @Synchronized fun remember(req: HttpRequest, name: String) { byConnection[req.connection] = Known(ownerOf(req), name) }

    @Synchronized private fun lastOn(connection: String): String? = byConnection[connection]?.name

    /** [identity] is the id of a token or a sign-in, or the name of a shared token's slot. */
    @Synchronized fun forget(identity: String) { byConnection.values.removeAll { it.owner.substringAfter(':') == identity } }

    /** A sign-in decides. A name in a message is only a claim. */
    fun caller(req: HttpRequest, said: String?): ExternalDesk.Caller {
        req.accessClient?.let { return ExternalDesk.Caller("oauth:${it.id}", oneLine(it.name).trim().ifEmpty { "AI" }) }
        val name = said ?: lastOn(req.connection) ?: return ExternalDesk.Caller("mcp", "AI")
        return ExternalDesk.Caller("mcp:$name", name)
    }

    companion object {
        private const val MAX_NAME = 64

        fun clean(raw: String): String? {
            val cut = raw.take(MAX_NAME).let { if (raw.length > MAX_NAME && it.last().isHighSurrogate()) it.dropLast(1) else it }
            return oneLine(cut).trim().ifEmpty { null }
        }

        /** The name stands in front of messages in the chat. With a line break it could pretend to be someone else's line. */
        fun oneLine(text: String): String = text.replace(BREAKS, " ")

        // Control characters, line separators and marks that turn the text direction. Joiners inside emoji stay.
        private val BREAKS = Regex("[\\p{Cc}\\u2028\\u2029\\u202A-\\u202E\\u2066-\\u2069]+")
    }
}

/**
 * Who a request belongs to. One access token never touches uploads or running calls of another.
 * Apps that share a token are the same owner, and only [HttpRequest.connection] tells them apart.
 */
internal fun ownerOf(req: HttpRequest): String =
    req.accessClient?.let { "oauth:${it.id}" } ?: req.accessGrant?.let { "grant:$it" } ?: "token:${req.accessOwner.orEmpty()}"

/** Request ids are only unique within one app on one device. */
internal fun callOwnerOf(req: HttpRequest): String = "${ownerOf(req)}|${req.connection}"
