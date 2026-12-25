package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.KeyLedger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Several keys for one service, handed out in turn. A busy key rests for a while, a wrong one until the user acts. */
class KeyPool(private val clock: () -> Long = System::currentTimeMillis, private val defaultCooldownMs: Long = DEFAULT_COOLDOWN_MS) {
    enum class KeyStatus { Active, RateLimited, Exhausted }

    private class Entry(val key: String) {
        var status = KeyStatus.Active
        var freeAt = 0L
    }

    private class Service(var entries: List<Entry>) {
        /** Where the search for the next key starts. */
        var turn = 0
    }

    private val lock = Any()
    private val services = HashMap<String, Service>()
    private val wrong = MutableStateFlow<Map<String, Set<String>>>(emptyMap())

    /** The keys a service refused as wrong. */
    val rejected: StateFlow<Map<String, Set<String>>> = wrong.asStateFlow()

    fun parseKeys(raw: String?): List<String> = KeyText.list(raw)

    fun register(providerId: String, rawKeys: String) = register(providerId, parseKeys(rawKeys))

    /** Keys that stay keep their state, a new one starts fresh. */
    fun register(providerId: String, keys: List<String>): Unit = synchronized(lock) {
        val old = services[providerId]
        val wanted = keys.distinct()
        if (old?.entries?.map { it.key } == wanted) return
        if (wanted.isEmpty()) {
            services.remove(providerId)
        } else {
            val known = old?.entries.orEmpty().associateBy { it.key }
            services[providerId] = Service(wanted.map { known[it] ?: Entry(it) })
        }
        publish(providerId)
    }

    fun getActiveKey(providerId: String): String? = synchronized(lock) {
        val service = services[providerId] ?: return null
        val now = clock()
        for (step in service.entries.indices) {
            val at = (service.turn + step) % service.entries.size
            val entry = service.entries[at]
            if (entry.status == KeyStatus.RateLimited && now >= entry.freeAt) entry.status = KeyStatus.Active
            if (entry.status == KeyStatus.Active) {
                service.turn = at + 1
                return entry.key
            }
        }
        null
    }

    /** A shorter wait never shortens a longer one that already runs. */
    fun markRateLimited(providerId: String, key: String, retryAfterMs: Long? = null) = change(providerId, key) {
        if (status == KeyStatus.Exhausted) return@change
        val until = clock() + (retryAfterMs ?: defaultCooldownMs).coerceAtLeast(MIN_COOLDOWN_MS)
        freeAt = if (status == KeyStatus.RateLimited) maxOf(freeAt, until) else until
        status = KeyStatus.RateLimited
    }

    fun markExhausted(providerId: String, key: String) = change(providerId, key) { status = KeyStatus.Exhausted }

    fun markRejected(providerId: String, key: String, status: Int, retryAfterMs: Long? = null) =
        if (status in 401..403) markExhausted(providerId, key) else markRateLimited(providerId, key, retryAfterMs)

    fun recordSuccess(providerId: String, key: String) = change(providerId, key) {
        // A resting key is not handed out, so this request began before the service said that the key is busy.
        if (status != KeyStatus.RateLimited || clock() >= freeAt) status = KeyStatus.Active
    }

    fun statusOf(providerId: String, key: String): KeyStatus? =
        synchronized(lock) { services[providerId]?.entries?.firstOrNull { it.key == key }?.status }

    fun ledger(providerId: String): KeyLedger = object : KeyLedger {
        override fun rejected(key: String, retryAfterMs: Long?, status: Int) = markRejected(providerId, key, status, retryAfterMs)
        override fun accepted(key: String) = recordSuccess(providerId, key)
    }

    fun keyCount(providerId: String): Int = synchronized(lock) { services[providerId]?.entries?.size ?: 0 }

    /** Forgets every state of one service, or of all. */
    fun reset(providerId: String? = null): Unit = synchronized(lock) {
        for (id in if (providerId == null) services.keys.toList() else listOf(providerId)) wake(id) { true }
    }

    /** The user wants the wrong keys to be tried again. */
    fun reactivate(providerId: String): Unit = synchronized(lock) { wake(providerId) { it.status == KeyStatus.Exhausted } }

    private fun wake(providerId: String, which: (Entry) -> Boolean) {
        services[providerId]?.entries?.filter(which)?.forEach { it.status = KeyStatus.Active }
        publish(providerId)
    }

    private fun change(providerId: String, key: String, action: Entry.() -> Unit): Unit = synchronized(lock) {
        services[providerId]?.entries?.firstOrNull { it.key == key }?.action() ?: return
        publish(providerId)
    }

    private fun publish(providerId: String) {
        val bad = services[providerId]?.entries.orEmpty().filter { it.status == KeyStatus.Exhausted }.mapTo(LinkedHashSet()) { it.key }
        wrong.value = if (bad.isEmpty()) wrong.value - providerId else wrong.value + (providerId to bad)
    }

    companion object {
        const val DEFAULT_COOLDOWN_MS = 60_000L
        const val MIN_COOLDOWN_MS = 2_000L
        val shared by lazy { KeyPool() }
    }
}
