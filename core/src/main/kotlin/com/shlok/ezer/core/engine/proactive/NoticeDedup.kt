package com.shlok.ezer.core.engine.proactive

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * Knows which notifications and chat messages were taken in before. Android hands over everything on the screen again each time the listener
 * starts. What is kept, also on the phone, are fingerprints and never words.
 */
class NoticeDedup(private val capacity: Int = DEFAULT_CAPACITY) {
    /** Something new came in. For a chat: which messages. */
    class Admitted(val newMessages: List<NoticeMessage>)

    /** [prints]: the messages of the last post. Null after a start from data that did not have them; the times decide then. */
    private class Seen(val postedAtMs: Long, val lastMessageAtMs: Long, val prints: Set<Long>? = null)

    /** The one used last is at the end. */
    private val seen = object : LinkedHashMap<String, Seen>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Seen>): Boolean = size > capacity
    }

    fun accept(record: NoticeRecord): Boolean = admit(record) != null

    /** Null when nothing in it is new. */
    @Synchronized fun admit(record: NoticeRecord): Admitted? {
        val id = idOf(record.key)
        val before = seen[id]
        val posted = record.postedAtMs
        if (!record.conversation || record.messages.isEmpty()) {
            if (before != null && before.postedAtMs == posted) return null
            seen[id] = Seen(posted, before?.lastMessageAtMs ?: NEVER, before?.prints)
            return Admitted(emptyList())
        }
        // A last time from the future means the clock was set back since.
        val last = before?.lastMessageAtMs?.takeIf { it < 1 || trusted(it, posted) } ?: NEVER
        val new = record.messages.filter { m ->
            when {
                before == null -> true
                before.prints != null -> print(m) !in before.prints
                else -> trusted(m.atMs, posted) && m.atMs > last
            }
        }
        val fresh = before == null || new.isNotEmpty()
        seen[id] = Seen(
            postedAtMs = if (fresh) posted else before!!.postedAtMs,
            lastMessageAtMs = record.messages.map(NoticeMessage::atMs).filter { trusted(it, posted) }.fold(last, ::maxOf),
            prints = record.messages.mapTo(LinkedHashSet(), ::print),
        )
        return if (fresh) Admitted(new) else null
    }

    @Synchronized fun clear() = seen.clear()

    @Synchronized fun size(): Int = seen.size

    /**
     * For saving. The message prints of the latest chats go along, so that two messages with the same time are still told apart after a
     * restart. Versions that do not know them read the first three values.
     */
    @Synchronized fun encode(): String {
        val withoutPrints = seen.size - CHATS_WITH_PRINTS
        val rows = seen.entries.mapIndexed { i, (id, s) ->
            val prints = s.prints?.takeIf { i >= withoutPrints && it.size <= PRINTS_MAX }?.let { p -> JsonArray(p.map(::JsonPrimitive)) }
            JsonArray(listOfNotNull(JsonPrimitive(id), JsonPrimitive(s.postedAtMs), JsonPrimitive(s.lastMessageAtMs), prints))
        }
        return JsonObject(mapOf("v" to JsonPrimitive(FORMAT), "seen" to JsonArray(rows))).toString()
    }

    companion object {
        const val DEFAULT_CAPACITY = 500
        const val FORMAT = 2
        const val ID_HEX = 16
        const val CLOCK_SKEW_MS = 2 * 60_000L
        private const val NEVER = Long.MIN_VALUE
        private const val CHATS_WITH_PRINTS = 100
        private const val PRINTS_MAX = 50
        private val ID = Regex("[0-9a-f]{16}")

        private fun sha256(s: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())

        /** A fingerprint for a file. The words cannot be read back from it. */
        fun idOf(key: String): String = sha256(key).take(ID_HEX / 2).joinToString("") { "%02x".format(Locale.ROOT, it) }

        private fun print(m: NoticeMessage): Long = ByteBuffer.wrap(sha256("${m.sender.orEmpty()}\u0000${m.text}\u0000${m.atMs}")).long

        /** Apps fill in the time of a message themselves. Zero, or one from the future, is not a time. */
        fun trusted(atMs: Long, postedAtMs: Long): Boolean = atMs in 1..postedAtMs + CLOCK_SKEW_MS

        /** Damaged data counts as none. */
        fun decode(text: String?, capacity: Int = DEFAULT_CAPACITY): NoticeDedup {
            val dedup = NoticeDedup(capacity)
            if (!text.isNullOrBlank()) runCatching { rows(text) }.onSuccess(dedup.seen::putAll)
            return dedup
        }

        private fun rows(text: String): Map<String, Seen> {
            val root = Json.parseToJsonElement(text).jsonObject
            require(root.getValue("v").jsonPrimitive.int == FORMAT)
            return root.getValue("seen").jsonArray.map(JsonElement::jsonArray).associate { row ->
                val id = row[0].jsonPrimitive
                require(id.isString && ID.matches(id.content))
                id.content to Seen(
                    row[1].jsonPrimitive.long, row[2].jsonPrimitive.long, row.getOrNull(3)?.jsonArray?.mapTo(LinkedHashSet()) { it.jsonPrimitive.long },
                )
            }
        }
    }
}
