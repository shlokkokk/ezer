package com.shlok.ezer.core.engine.agent.model

import com.shlok.ezer.core.model.MemberKey

/** How a model has done lately. */
data class MemberHealth(
    val consecutiveFailures: Int = 0,
    val calls: Long = 0,
    val failures: Long = 0,
    val cooldownUntilMs: Long = 0,
    /** A mean in which the latest calls count most. */
    val ewmaLatencyMs: Double = 0.0,
    val latencySamples: Int = 0,
    val lastError: String? = null,
) {
    /** Lower is better. One that was never timed comes last. */
    fun score(): Double = if (latencySamples > 0) ewmaLatencyMs * (1 + 2 * consecutiveFailures) else Double.MAX_VALUE

    internal fun succeeded(latencyMs: Long) = copy(
        consecutiveFailures = 0, cooldownUntilMs = 0, calls = calls + 1, latencySamples = latencySamples + 1,
        ewmaLatencyMs = if (latencySamples == 0) latencyMs.toDouble() else ewmaLatencyMs + (latencyMs - ewmaLatencyMs) * NEWEST,
    )

    /** Only an error that another model would not have counts against this one. */
    internal fun failed(error: Throwable, now: Long): MemberHealth {
        val noted = copy(calls = calls + 1, failures = failures + 1, lastError = error::class.simpleName)
        if (!FailoverPolicy.canFailover(error)) return noted
        val inRow = consecutiveFailures + 1
        return noted.copy(consecutiveFailures = inRow, cooldownUntilMs = now + FailoverPolicy.cooldownMs(error, inRow))
    }

    private companion object { const val NEWEST = 0.3 }
}

/** Known for all models of all groups while the app lives. */
class ModelHealthRegistry(private val now: () -> Long = System::currentTimeMillis) {
    private val states = HashMap<MemberKey, MemberHealth>()

    fun snapshot(key: MemberKey): MemberHealth = synchronized(states) { states[key] } ?: MemberHealth()
    fun available(key: MemberKey): Boolean = snapshot(key).cooldownUntilMs <= now()
    fun noteSuccess(key: MemberKey, latencyMs: Long) = change(key) { it.succeeded(latencyMs) }
    fun noteFailure(key: MemberKey, error: Throwable) = change(key) { it.failed(error, now()) }

    /** After the user changed something about a provider, old trouble says nothing. */
    fun clearProvider(providerId: String) { synchronized(states) { states.keys.removeAll { it.providerId == providerId } } }
    fun reset() = synchronized(states) { states.clear() }

    private fun change(key: MemberKey, how: (MemberHealth) -> MemberHealth) {
        synchronized(states) { states[key] = how(states[key] ?: MemberHealth()) }
    }
}

/** Which model of a group a conversation last had an answer from. */
class StickyTable(private val limit: Int = 512) {
    private val last = object : LinkedHashMap<String, MemberKey>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, MemberKey>) = size > limit
    }

    fun get(key: String): MemberKey? = synchronized(last) { last[key] }
    fun put(key: String, value: MemberKey) { synchronized(last) { last[key] = value } }
    fun remove(key: String) { synchronized(last) { last.remove(key) } }
}

/** Where each group with weights is in its round. */
class GroupWeights {
    private val groups = HashMap<String, MutableMap<MemberKey, Int>>()
    fun forGroup(groupId: String): MutableMap<MemberKey, Int> = synchronized(groups) { groups.getOrPut(groupId) { HashMap() } }
}
