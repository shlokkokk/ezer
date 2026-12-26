package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.GroupStrategy
import com.shlok.ezer.core.model.MemberKey
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelNeed
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.net.ProxyFailure

object FailoverPolicy {
    const val RATE_LIMIT_MIN_COOLDOWN_MS = 5_000L
    const val RATE_LIMIT_MAX_COOLDOWN_MS = 30 * 60_000L
    const val ACCOUNT_COOLDOWN_MS = 5 * 60_000L
    const val BASE_COOLDOWN_MS = 30_000L
    const val MAX_COOLDOWN_MS = 10 * 60_000L

    /**
     * Note (Q28): HTTP 429 is NOT retryable in [ModelErrors.transient],
     * but IS failover-eligible here (`status >= 500 || status == 429`).
     */
    fun canFailover(error: Throwable): Boolean = when (error) {
        is ModelError.RateLimited,
        is ModelError.Auth,
        is ModelError.IllegalHeader,
        is ModelError.QuotaExceeded,
        is ModelError.ModelNotFound,
        is ModelError.ModelNotAvailable,
        is ModelError.ToolsUnsupported,
        is ModelError.Network,
        is ModelError.StreamCut,
        is ModelError.ChatGptLimitReached,
        is ModelError.ChatGptNotEligible,
        is ModelError.SignInExpired,
        is ModelError.AccountPlanNotAllowed,
        is ModelError.GroupUnavailable,
        is ModelError.GroupExhausted -> true
        is ModelError.Server -> error.status >= 500 || error.status == 429
        is ModelError.Proxy -> error.failure == ProxyFailure.Unreachable
        is ModelError.BadResponse -> error.inStream
        is ModelError.TaskLimitReached,
        is ModelError.ProactiveBudgetExceeded,
        is ModelError.ContextTooLong,
        is ModelError.ContentRefused,
        is ModelError.ReasoningEffortRejected,
        is ModelError.ServiceTierRejected,
        is ModelError.ChainFailed -> false
        else -> false
    }

    fun cooldownMs(error: Throwable, consecutiveFailures: Int): Long {
        if (!canFailover(error)) return 0L
        return when (error) {
            is ModelError.RateLimited -> {
                val hint = error.retryAfterMs ?: RATE_LIMIT_MIN_COOLDOWN_MS
                hint.coerceIn(RATE_LIMIT_MIN_COOLDOWN_MS, RATE_LIMIT_MAX_COOLDOWN_MS)
            }
            is ModelError.Auth,
            is ModelError.IllegalHeader,
            is ModelError.QuotaExceeded,
            is ModelError.ChatGptLimitReached,
            is ModelError.ChatGptNotEligible,
            is ModelError.SignInExpired,
            is ModelError.AccountPlanNotAllowed -> ACCOUNT_COOLDOWN_MS
            else -> {
                val exp = (consecutiveFailures - 1).coerceIn(0, 10)
                minOf(MAX_COOLDOWN_MS, BASE_COOLDOWN_MS shl exp)
            }
        }
    }
}

data class MemberHealth(
    val consecutiveFailures: Int = 0,
    val calls: Long = 0,
    val failures: Long = 0,
    val cooldownUntilMs: Long = 0,
    val ewmaLatencyMs: Double = 0.0,
    val latencySamples: Int = 0,
    val lastError: String? = null,
) {
    fun score(): Double =
        if (latencySamples == 0) Double.MAX_VALUE else ewmaLatencyMs * (1.0 + 2.0 * consecutiveFailures)

    fun coolingRemainingMs(nowMs: Long): Long = (cooldownUntilMs - nowMs).coerceAtLeast(0L)
}

class ModelHealthRegistry(
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val state = HashMap<MemberKey, MemberHealth>()

    @Synchronized
    fun get(key: MemberKey): MemberHealth = state[key] ?: MemberHealth()

    @Synchronized
    fun isCooling(key: MemberKey): Boolean = coolingRemainingMs(key) > 0L

    @Synchronized
    fun coolingRemainingMs(key: MemberKey): Long = get(key).coolingRemainingMs(clock())

    @Synchronized
    fun recordSuccess(key: MemberKey, latencyMs: Long) {
        val old = get(key)
        val sample = latencyMs.coerceAtLeast(0L).toDouble()
        val ewma = if (old.latencySamples == 0) sample else old.ewmaLatencyMs * 0.7 + sample * 0.3
        state[key] = old.copy(
            consecutiveFailures = 0,
            calls = old.calls + 1,
            cooldownUntilMs = 0L,
            ewmaLatencyMs = ewma,
            latencySamples = old.latencySamples + 1,
            lastError = null,
        )
    }

    @Synchronized
    fun recordFailure(key: MemberKey, error: Throwable) {
        val old = get(key)
        val nextFailures = old.consecutiveFailures + 1
        val cooldown = FailoverPolicy.cooldownMs(error, nextFailures)
        val until = if (cooldown > 0L) maxOf(old.cooldownUntilMs, clock() + cooldown) else old.cooldownUntilMs
        state[key] = old.copy(
            consecutiveFailures = nextFailures,
            calls = old.calls + 1,
            failures = old.failures + 1,
            cooldownUntilMs = until,
            lastError = error.message ?: error::class.simpleName,
        )
    }
}

/**
 * Access-ordered LRU cache mapping thread/session keys to preferred [MemberKey].
 */
class StickyTable(private val limit: Int = DEFAULT_LIMIT) {
    private val map = object : LinkedHashMap<String, MemberKey>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MemberKey>?): Boolean =
            size > limit
    }

    @Synchronized
    fun get(sessionKey: String): MemberKey? = map[sessionKey]

    @Synchronized
    fun put(sessionKey: String, member: MemberKey) {
        if (limit <= 0) return
        map[sessionKey] = member
    }

    @Synchronized
    fun remove(sessionKey: String) {
        map.remove(sessionKey)
    }

    @Synchronized
    fun size(): Int = map.size

    companion object {
        const val DEFAULT_LIMIT = 512
    }
}

data class PoolMember(
    val key: MemberKey,
    val model: ChatModel,
    val priority: Int = 0,
    val weight: Int = 1,
    val costRank: Int? = null,
    val providerName: String = "",
) {
    val label: String get() = if (providerName.isEmpty()) key.model else "$providerName | ${key.model}"
}

class GroupPool(
    val members: List<PoolMember>,
    val strategy: GroupStrategy = GroupStrategy.Failover,
    val health: ModelHealthRegistry = ModelHealthRegistry(),
    val sticky: StickyTable = StickyTable(),
    private val random: () -> Double = Math::random,
) {
    private val currentWeights = IntArray(members.size)

    fun owns(model: ChatModel): Boolean = members.any { it.model === model }

    fun eligible(need: ModelNeed = ModelNeed()): List<PoolMember> = members.filter { m ->
        val caps = m.model.capabilities
        (!need.toolCalls || caps.toolCalls) &&
            (!need.vision || caps.vision) &&
            (need.images <= caps.maxImages)
    }

    @Synchronized
    fun order(
        sessionKey: String? = null,
        need: ModelNeed = ModelNeed(),
        skipCoolingThresholdMs: Long = 5_000L,
    ): List<PoolMember> {
        val eligible = eligible(need)
        if (eligible.isEmpty()) return emptyList()

        val ranked = when (strategy) {
            GroupStrategy.LeastLatency -> {
                if (eligible.size > 1 && random() < EXPLORE_RATE) {
                    val pick = (random() * eligible.size).toInt().coerceIn(0, eligible.lastIndex)
                    listOf(eligible[pick]) + eligible.filterIndexed { i, _ -> i != pick }
                } else {
                    eligible.sortedBy { health.get(it.key).score() }
                }
            }
            GroupStrategy.Weighted -> smoothWeightedOrder(eligible)
            GroupStrategy.CostFirst -> eligible.sortedWith(
                compareBy<PoolMember> { it.costRank ?: Int.MAX_VALUE }
                    .thenBy { it.priority }
                    .thenBy { members.indexOf(it) },
            )
            GroupStrategy.Failover -> eligible.sortedWith(
                compareBy<PoolMember> { it.priority }
                    .thenBy { members.indexOf(it) },
            )
        }

        val withSticky = if (sessionKey != null) {
            val preferred = sticky.get(sessionKey)
            if (preferred != null && !health.isCooling(preferred)) {
                val found = ranked.firstOrNull { it.key == preferred }
                if (found != null) listOf(found) + ranked.filter { it.key != preferred } else ranked
            } else {
                ranked
            }
        } else {
            ranked
        }

        val warm = withSticky.filter { health.coolingRemainingMs(it.key) <= skipCoolingThresholdMs }
        val cooling = withSticky.filter { health.coolingRemainingMs(it.key) > skipCoolingThresholdMs }
        return warm + cooling
    }

    private fun smoothWeightedOrder(eligible: List<PoolMember>): List<PoolMember> {
        val indices = eligible.map { members.indexOf(it) }
        val totalWeight = eligible.sumOf { it.weight.coerceAtLeast(1) }
        var bestIdx = -1
        var bestWeight = Int.MIN_VALUE
        for (idx in indices) {
            val w = members[idx].weight.coerceAtLeast(1)
            currentWeights[idx] += w
            if (currentWeights[idx] > bestWeight) {
                bestWeight = currentWeights[idx]
                bestIdx = idx
            }
        }
        if (bestIdx >= 0) {
            currentWeights[bestIdx] -= totalWeight
        }
        val first = if (bestIdx >= 0) members[bestIdx] else eligible.first()
        return listOf(first) + eligible.filter { it !== first }
    }

    companion object {
        const val EXPLORE_RATE = 0.10
    }
}

object ForeignPrivate {
    fun belongsTo(target: ChatModel, producer: ChatModel?): Boolean {
        if (producer == null) return true
        return target === producer
    }

    fun belongsToPool(pool: GroupPool?, target: ChatModel, producer: ChatModel?): Boolean {
        if (producer == null) return true
        if (target === producer) return true
        return pool != null && pool.owns(producer) && pool.owns(target)
    }

    /**
     * Strips provider-private [Part.Thinking] and [Part.ToolCall.opaque] data
     * when replaying history to a different model/provider.
     */
    fun stripForeignPrivate(messages: List<Message>): List<Message> =
        messages.map { msg ->
            var changed = false
            val filtered = ArrayList<Part>(msg.parts.size)
            for (p in msg.parts) {
                when (p) {
                    is Part.Thinking -> changed = true
                    is Part.ToolCall -> if (p.opaque != null) {
                        changed = true
                        filtered += p.copy(opaque = null)
                    } else {
                        filtered += p
                    }
                    else -> filtered += p
                }
            }
            if (!changed) msg else msg.copy(parts = filtered)
        }
}
