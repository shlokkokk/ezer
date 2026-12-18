package com.shlok.ezer.core.proactive

import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

class NoticeDedup(private val capacity: Int = DEFAULT_CAPACITY) {
    
    private data class Seen(val postedAtMs: Long, val lastMessageAtMs: Long, val sigs: Set<Long>? = null)

    
    class Admitted(val newMessages: List<NoticeMessage>)

    private val seen = object : LinkedHashMap<String, Seen>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Seen>) = size > capacity
    }

    
    fun accept(record: NoticeRecord): Boolean = admit(record) != null

    
    @Synchronized fun admit(record: NoticeRecord): Admitted? {
        val id = idOf(record.key)
        val before = seen[id]
        if (!record.conversation || record.messages.isEmpty()) {
            val fresh = before == null || record.postedAtMs != before.postedAtMs
            if (fresh) seen[id] = Seen(record.postedAtMs, before?.lastMessageAtMs ?: Long.MIN_VALUE, before?.sigs)
            return if (fresh) Admitted(emptyList()) else null
        }
        val mark = before?.lastMessageAtMs?.takeIf { trusted(it, record.postedAtMs) || it < 1 } ?: Long.MIN_VALUE
        val sigs = record.messages.map(::fingerprint)
        val known = before?.sigs
        val new = when {
            before == null -> record.messages
            known != null -> record.messages.filterIndexed { i, _ -> sigs[i] !in known }
            else -> record.messages.filter { trusted(it.atMs, record.postedAtMs) && it.atMs > mark }
        }
        val newest = record.messages.filter { trusted(it.atMs, record.postedAtMs) }.maxOfOrNull { it.atMs }
        val fresh = before == null || new.isNotEmpty()
        seen[id] = Seen(if (fresh) record.postedAtMs else before!!.postedAtMs, maxOf(newest ?: Long.MIN_VALUE, mark), sigs.toSet())
        return if (fresh) Admitted(new) else null
    }

    @Synchronized fun clear() = seen.clear()

    @Synchronized fun size(): Int = seen.size

    
    @Synchronized fun encode(): String = JsonObject(mapOf(
        "v" to JsonPrimitive(FORMAT),
        "seen" to JsonArray(seen.map { (id, v) ->
            JsonArray(listOf(JsonPrimitive(id), JsonPrimitive(v.postedAtMs), JsonPrimitive(v.lastMessageAtMs)))
        }),
    )).toString()

    companion object {
        const val DEFAULT_CAPACITY = 500
        
        const val FORMAT = 2
        const val ID_HEX = 16
        private const val HEX = "0123456789abcdef"

        
        fun idOf(key: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            return buildString(ID_HEX) {
                for (i in 0 until ID_HEX / 2) {
                    val b = digest[i].toInt() and 0xff
                    append(HEX[b ushr 4]); append(HEX[b and 0x0f])
                }
            }
        }

        private fun isId(s: String) = s.length == ID_HEX && s.all { it in HEX }

        
        const val CLOCK_SKEW_MS = 2 * 60_000L

        
        fun trusted(atMs: Long, postedAtMs: Long): Boolean = atMs in 1..postedAtMs + CLOCK_SKEW_MS

        
        private fun fingerprint(m: NoticeMessage): Long {
            val d = MessageDigest.getInstance("SHA-256").digest((m.sender.orEmpty() + "\u0000" + m.text + "\u0000" + m.atMs).toByteArray(Charsets.UTF_8))
            var out = 0L
            for (i in 0 until 8) out = (out shl 8) or (d[i].toLong() and 0xff)
            return out
        }

        
        fun decode(text: String?, capacity: Int = DEFAULT_CAPACITY): NoticeDedup {
            val d = NoticeDedup(capacity)
            if (text.isNullOrBlank()) return d
            runCatching {
                val o = Json.parseToJsonElement(text).jsonObject
                require(o.getValue("v").jsonPrimitive.int == FORMAT)
                val entries = o.getValue("seen").jsonArray.map { e ->
                    val a = e.jsonArray
                    val id = a[0].jsonPrimitive.content
                    require(a[0].jsonPrimitive.isString && isId(id))
                    id to Seen(a[1].jsonPrimitive.long, a[2].jsonPrimitive.long)
                }
                entries.forEach { (k, v) -> d.seen[k] = v }
            }.onFailure { d.seen.clear() }
            return d
        }
    }
}
