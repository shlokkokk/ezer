package com.shlok.ezer.core.engine.proactive

import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

class NoticeDedup(private val capacity: Int = DEFAULT_CAPACITY) {
    class Admitted(val newMessages: List<NoticeMessage>)

    private data class Seen(
        val postedAtMs: Long,
        val lastMessageAtMs: Long,
        val sigs: Set<Long> = emptySet(),
    )

    private val seen = object : LinkedHashMap<String, Seen>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Seen>?): Boolean =
            size > capacity
    }

    fun accept(record: NoticeRecord): Boolean = admit(record) != null

    @Synchronized
    fun admit(record: NoticeRecord): Admitted? {
        val id = idOf(record.key)
        val before = seen[id]
        if (record.messages.isEmpty()) {
            if (before != null && before.postedAtMs == record.postedAtMs) {
                return null
            }
            seen[id] = Seen(
                postedAtMs = record.postedAtMs,
                lastMessageAtMs = maxOf(before?.lastMessageAtMs ?: 0L, 0L),
                sigs = before?.sigs ?: emptySet(),
            )
            return Admitted(emptyList())
        }

        val allSigs = LinkedHashSet<Long>(before?.sigs ?: emptySet())
        val newMsgs = ArrayList<NoticeMessage>()
        var maxTrusted = before?.lastMessageAtMs ?: 0L

        for (m in record.messages) {
            val sig = fingerprint(m)
            val isTrusted = trusted(m.atMs, record.postedAtMs)
            val isNew = when {
                before == null -> true
                before.sigs.isNotEmpty() -> sig !in before.sigs
                else -> isTrusted && m.atMs > before.lastMessageAtMs
            }
            if (isNew) {
                newMsgs.add(m)
            }
            allSigs.add(sig)
            if (isTrusted && m.atMs > maxTrusted) {
                maxTrusted = m.atMs
            }
        }

        if (before != null && newMsgs.isEmpty()) {
            return null
        }

        val cappedSigs = if (allSigs.size <= SIGS_PER_KEY_CAP) {
            allSigs
        } else {
            val list = allSigs.toList()
            LinkedHashSet(list.subList(list.size - SIGS_PER_KEY_CAP, list.size))
        }
        seen[id] = Seen(
            postedAtMs = record.postedAtMs,
            lastMessageAtMs = maxTrusted,
            sigs = cappedSigs,
        )
        return Admitted(newMsgs)
    }

    @Synchronized
    fun clear() {
        seen.clear()
    }

    @Synchronized
    fun size(): Int = seen.size

    @Synchronized
    fun encode(): String {
        val obj = buildJsonObject {
            put("v", FORMAT)
            put(
                "seen",
                buildJsonArray {
                    for ((id, s) in seen) {
                        add(
                            buildJsonArray {
                                add(JsonPrimitive(id))
                                add(JsonPrimitive(s.postedAtMs))
                                add(JsonPrimitive(s.lastMessageAtMs))
                                if (s.sigs.isNotEmpty()) {
                                    add(
                                        buildJsonArray {
                                            for (sig in s.sigs.toList().takeLast(SIGS_PER_KEY_CAP)) {
                                                add(JsonPrimitive(sig))
                                            }
                                        },
                                    )
                                }
                            },
                        )
                    }
                },
            )
        }
        return obj.toString()
    }

    companion object {
        const val DEFAULT_CAPACITY = 500
        const val FORMAT = 2
        const val ID_HEX = 16
        const val CLOCK_SKEW_MS = 2L * 60_000L
        private const val SIGS_PER_KEY_CAP = 32
        private val HEX_RE = Regex("^[0-9a-f]{16}$")

        fun idOf(key: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(ID_HEX)
            for (i in 0 until ID_HEX / 2) {
                val b = digest[i].toInt() and 0xFF
                sb.append(HEX_CHARS[b ushr 4])
                sb.append(HEX_CHARS[b and 0x0F])
            }
            return sb.toString()
        }

        private const val HEX_CHARS = "0123456789abcdef"

        fun trusted(atMs: Long, postedAtMs: Long): Boolean =
            atMs in 1L..(postedAtMs + CLOCK_SKEW_MS)

        internal fun fingerprint(m: NoticeMessage): Long {
            val md = MessageDigest.getInstance("SHA-256")
            md.update(m.sender.orEmpty().toByteArray(Charsets.UTF_8))
            md.update(0)
            md.update(m.text.toByteArray(Charsets.UTF_8))
            md.update(0)
            md.update(ByteBuffer.allocate(8).putLong(m.atMs).array())
            return ByteBuffer.wrap(md.digest()).long
        }

        fun decode(text: String, capacity: Int = DEFAULT_CAPACITY): NoticeDedup {
            val out = NoticeDedup(capacity)
            val root = try {
                Json.parseToJsonElement(text).jsonObject
            } catch (_: Exception) {
                return out
            }
            val v = root["v"]?.jsonPrimitive?.intOrNull ?: return out
            if (v != FORMAT) return out
            val arr = try {
                root["seen"]?.jsonArray ?: return out
            } catch (_: Exception) {
                return out
            }
            val parsed = ArrayList<Pair<String, Seen>>(arr.size)
            for (item in arr) {
                val row = (item as? JsonArray) ?: return out
                if (row.size != 3 && row.size != 4) return out
                val id = (row[0] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return out
                if (!HEX_RE.matches(id)) return out
                val posted = (row[1] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: return out
                val lastMsg = (row[2] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: return out
                val sigs = if (row.size == 4) {
                    val sigArr = (row[3] as? JsonArray) ?: return out
                    val set = LinkedHashSet<Long>(sigArr.size)
                    for (se in sigArr) {
                        val sv = (se as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: return out
                        set.add(sv)
                    }
                    if (set.size > SIGS_PER_KEY_CAP) {
                        val list = set.toList()
                        LinkedHashSet(list.subList(list.size - SIGS_PER_KEY_CAP, list.size))
                    } else {
                        set
                    }
                } else {
                    emptySet()
                }
                parsed.add(id to Seen(posted, lastMsg, sigs))
            }
            for ((id, s) in parsed) {
                out.seen[id] = s
            }
            return out
        }
    }
}
