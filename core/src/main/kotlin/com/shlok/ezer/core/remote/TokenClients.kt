package com.shlok.ezer.core.remote

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class TokenClientInfo(
    val id: String, val name: String, val via: RemoteTransport, val firstAt: Long, val lastAt: Long,
    val kind: TokenKind = TokenKind.Own, val source: String? = null,
)

enum class TokenKind {
    
    Own,
    
    Shared,
    
    Usb,
}

class TokenClients(
    private val load: () -> String? = { null },
    private val save: (String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) {
    @Serializable private data class Entry(
        val name: String = "", val via: String? = null, val firstAt: Long? = null, val lastAt: Long? = null,
        val id: String = "", val kind: String = "", val source: String? = null, val hash: String? = null, val createdAt: Long = 0,
    )
    @Serializable private data class Stored(val clients: List<Entry> = emptyList())

    private val map = LinkedHashMap<String, Entry>()
    private var lastSaved = 0L
    private val mutable = MutableStateFlow<List<TokenClientInfo>>(emptyList())
    
    val clients: StateFlow<List<TokenClientInfo>> = mutable.asStateFlow()

    init {
        runCatching { load()?.let { json.decodeFromString<Stored>(it) } }.getOrNull()?.clients?.forEach { e ->
            val kind = e.kind.ifEmpty { if (e.via == RemoteTransport.Usb.name) TokenKind.Usb.name else TokenKind.Shared.name }
            val id = e.id.ifEmpty { keyOf(kind, e.name) }
            map[id] = e.copy(id = id, kind = kind)
        }
        publish()
    }

    
    fun newToken(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))

    
    @Synchronized fun issue(token: String, source: String) {
        val now = clock()
        prune(now)
        val id = "t" + newToken().take(12)
        map[id] = Entry(id = id, kind = TokenKind.Own.name, source = source, hash = hash(token), createdAt = now)
        persist(now)
    }

    
    @Synchronized fun grantFor(token: String): String? {
        val now = clock()
        val h = hash(token)
        var found: String? = null
        for (e in map.values) if (e.hash != null && RemoteAccess.same(e.hash, h) && !expired(e, now)) found = e.id
        return found
    }

    
    @Synchronized fun seen(rawName: String?, via: RemoteTransport, grant: String? = null, usb: Boolean = false) {
        val name = normalize(rawName)
        val now = clock()
        val id = grant ?: if (name.isEmpty()) return else keyOf(if (usb) TokenKind.Usb.name else TokenKind.Shared.name, name)
        val old = map[id]
        if (grant != null && old == null) return
        val kind = old?.kind ?: if (usb) TokenKind.Usb.name else TokenKind.Shared.name
        val next = (old ?: Entry(id = id, kind = kind)).let {
            it.copy(name = name.ifEmpty { it.name }, via = via.name, firstAt = it.firstAt ?: now, lastAt = now)
        }
        map[id] = next
        if (old?.lastAt == null || old.via != via.name || old.name != next.name || now - lastSaved > SAVE_EVERY_MS) persist(now) else publish()
    }

    
    @Synchronized fun remove(id: String): Boolean {
        if (map.remove(id) == null) return false
        persist(clock()); return true
    }

    
    @Synchronized fun clearShared() {
        if (map.entries.removeAll { it.value.kind == TokenKind.Shared.name }) persist(clock())
    }

    private fun expired(e: Entry, now: Long) = e.lastAt == null && now - e.createdAt > UNUSED_MS

    private fun prune(now: Long) {
        map.entries.removeAll { expired(it.value, now) }
        val unused = map.values.filter { it.hash != null && it.lastAt == null }.sortedBy { it.createdAt }
        unused.take((unused.size - MAX_UNUSED + 1).coerceAtLeast(0)).forEach { map.remove(it.id) }
    }

    private fun persist(now: Long) {
        lastSaved = now
        runCatching { save(json.encodeToString(Stored.serializer(), Stored(map.values.toList()))) }
        publish()
    }

    private fun publish() {
        mutable.value = map.values.filter { it.lastAt != null }.sortedByDescending { it.lastAt }.map {
            TokenClientInfo(it.id, it.name, runCatching { RemoteTransport.valueOf(it.via!!) }.getOrDefault(RemoteTransport.Network),
                it.firstAt ?: it.lastAt!!, it.lastAt!!, runCatching { TokenKind.valueOf(it.kind) }.getOrDefault(TokenKind.Shared), it.source)
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private const val SAVE_EVERY_MS = 10 * 60_000L
        
        const val UNUSED_MS = 7 * 24 * 60 * 60_000L
        private const val MAX_UNUSED = 50

        
        const val FROM_MESSAGE = "message"
        const val FROM_HEADER = "header"
        const val FROM_CONFIG = "config"
        const val FROM_CLI = "cli"

        private fun keyOf(kind: String, name: String) = "${kind.lowercase()}:$name"

        private fun hash(token: String): String =
            Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8)))

        
        fun normalize(raw: String?): String = raw?.trim()?.substringBefore('/')?.trim()?.take(64).orEmpty()
    }
}
