package com.shlok.ezer.core.engine.remote

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

enum class TokenKind { Own, Shared, Usb }

data class TokenClientInfo(
    val id: String,
    val name: String,
    val via: RemoteTransport,
    val firstAt: Long,
    val lastAt: Long,
    val kind: TokenKind = TokenKind.Own,
    val source: String? = null,
)

class TokenClients(
    private val load: () -> String? = { null },
    private val save: (String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) {
    @Serializable
    internal data class Entry(
        val name: String = "",
        val via: String = RemoteTransport.Network.name,
        val firstAt: Long? = null,
        val lastAt: Long? = null,
        val id: String = "",
        val kind: String = "",
        val source: String? = null,
        val hash: String? = null,
        val createdAt: Long = 0L,
    )

    @Serializable
    internal data class Stored(val clients: List<Entry> = emptyList())

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val entries = LinkedHashMap<String, Entry>()
    private val flow = MutableStateFlow<List<TokenClientInfo>>(emptyList())
    val clients: StateFlow<List<TokenClientInfo>> = flow.asStateFlow()

    init {
        val raw = load()
        if (!raw.isNullOrBlank()) {
            try {
                val parsed = json.decodeFromString<Stored>(raw)
                for (e in parsed.clients) {
                    val norm = migrate(e)
                    entries[norm.id] = norm
                }
            } catch (_: Exception) {
            }
        }
        publish()
    }

    fun newToken(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    @Synchronized
    fun issue(token: String, source: String) {
        val now = clock()
        prune(now)
        val id = "t" + newToken().take(12)
        entries[id] = Entry(
            name = "",
            via = RemoteTransport.Network.name,
            firstAt = null,
            lastAt = null,
            id = id,
            kind = TokenKind.Own.name,
            source = source,
            hash = hash(token),
            createdAt = now,
        )
        persist()
        publish()
    }

    @Synchronized
    fun grantFor(token: String): String? {
        if (token.isEmpty()) return null
        val h = hash(token)
        val now = clock()
        var found: String? = null
        for (e in entries.values) {
            val eh = e.hash ?: continue
            val expiredUnused = e.lastAt == null && now - e.createdAt > UNUSED_MS
            val match = RemoteAccess.same(eh, h)
            if (match && !expiredUnused) {
                found = e.id
            }
        }
        return found
    }

    @Synchronized
    fun seen(rawName: String, via: RemoteTransport, grant: String? = null, usb: Boolean = false) {
        val name = normalize(rawName)
        val now = clock()
        if (grant != null) {
            val e = entries[grant] ?: return
            val changed = e.lastAt == null || e.via != via.name || (name.isNotEmpty() && e.name != name)
            val stale = e.lastAt == null || now - e.lastAt >= THROTTLE_MS
            if (changed || stale) {
                entries[grant] = e.copy(
                    name = name.ifEmpty { e.name },
                    via = via.name,
                    firstAt = e.firstAt ?: now,
                    lastAt = now,
                )
                persist()
                publish()
            }
            return
        }
        val kind = if (usb) TokenKind.Usb else TokenKind.Shared
        val id = "${kind.name.lowercase()}:$name"
        val existing = entries[id]
        if (existing == null) {
            entries[id] = Entry(
                name = name,
                via = via.name,
                firstAt = now,
                lastAt = now,
                id = id,
                kind = kind.name,
                createdAt = now,
            )
            persist()
            publish()
        } else {
            val changed = existing.via != via.name || existing.name != name
            val stale = existing.lastAt == null || now - existing.lastAt >= THROTTLE_MS
            if (changed || stale) {
                entries[id] = existing.copy(
                    name = name,
                    via = via.name,
                    firstAt = existing.firstAt ?: now,
                    lastAt = now,
                )
                persist()
                publish()
            }
        }
    }

    @Synchronized
    fun remove(id: String): Boolean {
        val removed = entries.remove(id) != null
        if (removed) {
            persist()
            publish()
        }
        return removed
    }

    @Synchronized
    fun clearShared() {
        val removed = entries.entries.removeAll { it.value.kind == TokenKind.Shared.name || it.value.kind == TokenKind.Usb.name }
        if (removed) {
            persist()
            publish()
        }
    }

    private fun prune(now: Long) {
        entries.entries.removeAll { (_, e) -> e.kind == TokenKind.Own.name && e.lastAt == null && now - e.createdAt > UNUSED_MS }
        val unused = entries.values.filter { it.kind == TokenKind.Own.name && it.lastAt == null }.sortedBy { it.createdAt }
        if (unused.size >= MAX_UNUSED) {
            val drop = unused.size - MAX_UNUSED + 1
            unused.take(drop).forEach { entries.remove(it.id) }
        }
    }

    private fun migrate(e: Entry): Entry {
        val kind = if (e.kind.isBlank()) {
            if (e.via.equals(RemoteTransport.Usb.name, ignoreCase = true)) TokenKind.Usb.name else TokenKind.Shared.name
        } else {
            e.kind
        }
        val id = if (e.id.isBlank()) "${kind.lowercase()}:${e.name}" else e.id
        return e.copy(id = id, kind = kind)
    }

    private fun persist() {
        save(json.encodeToString(Stored(entries.values.toList())))
    }

    private fun publish() {
        flow.value = entries.values
            .filter { it.lastAt != null }
            .sortedByDescending { it.lastAt ?: 0L }
            .map { e ->
                val via = RemoteTransport.entries.firstOrNull { it.name.equals(e.via, ignoreCase = true) } ?: RemoteTransport.Network
                val kind = TokenKind.entries.firstOrNull { it.name.equals(e.kind, ignoreCase = true) } ?: TokenKind.Own
                TokenClientInfo(
                    id = e.id,
                    name = e.name,
                    via = via,
                    firstAt = e.firstAt ?: e.createdAt,
                    lastAt = e.lastAt ?: e.createdAt,
                    kind = kind,
                    source = e.source,
                )
            }
    }

    companion object {
        const val UNUSED_MS = 7L * 24L * 3_600_000L
        const val FROM_MESSAGE = "message"
        const val FROM_HEADER = "header"
        const val FROM_CONFIG = "config"
        const val FROM_CLI = "cli"
        private const val MAX_UNUSED = 50
        private const val MAX_NAME_LEN = 64
        private const val THROTTLE_MS = 10 * 60_000L

        fun normalize(raw: String?): String =
            raw?.trim()?.substringBefore('/')?.trim()?.take(MAX_NAME_LEN).orEmpty()

        private fun hash(s: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(StandardCharsets.UTF_8))
            return Base64.getEncoder().encodeToString(digest)
        }
    }
}
