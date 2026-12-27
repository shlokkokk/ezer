package com.shlok.ezer.core.engine.proactive

import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneId
import kotlin.math.exp
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class TopicKind(val wire: String) {
    @SerialName("interest") Interest("interest"),
    @SerialName("follow") Follow("follow"),
    @SerialName("shopping") Shopping("shopping"),
    @SerialName("service") Service("service"),
    @SerialName("routine") Routine("routine");

    companion object {
        fun ofWire(s: String?): TopicKind? =
            entries.firstOrNull { it.wire.equals(s?.trim(), ignoreCase = true) }
    }
}

@Serializable
data class ObservedTopic(
    val id: String,
    val kind: TopicKind,
    val label: String,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val evidence: Map<String, List<Long>> = emptyMap(),
    val opened: Int = 0,
    val dismissed: Int = 0,
    val sensitive: Boolean = false,
) {
    val evidenceCount: Int get() = evidence.values.sumOf { it.size }
    val days: Int get() = evidence.values.flatten().toSet().size
    val apps: Int get() = evidence.size
    val established: Boolean get() = days >= LearnTuning.ESTABLISHED_DAYS
    val strength: Double
        get() = (days + LearnTuning.OPENED_BONUS * opened - LearnTuning.DISMISSED_PENALTY * dismissed).coerceAtLeast(0.0)

    fun retention(nowMs: Long): Double {
        val dtDays = ((nowMs - lastSeenMs).coerceAtLeast(0L)).toDouble() / LearnTuning.DAY_MS.toDouble()
        val stability = LearnTuning.STABILITY_DAYS * (1.0 + strength)
        return exp(-dtDays / stability)
    }

    fun score(nowMs: Long): Double = strength * retention(nowMs)
}

@Serializable
data class TopicPoolData(
    val version: Int = 1,
    val topics: List<ObservedTopic> = emptyList(),
    val blocked: List<String> = emptyList(),
    val merged: Map<String, String> = emptyMap(),
)

data class LearnSignal(
    val events: List<Int>,
    val topicId: String? = null,
    val newKind: TopicKind? = null,
    val newLabel: String? = null,
    val sensitive: Boolean = false,
)

class TopicPool(
    data: TopicPoolData = TopicPoolData(),
    private val newId: () -> String = ::randomId,
) {
    data class Applied(
        val byEvent: Map<Int, Set<String>>,
        val applied: Int = 0,
        val missing: Int = 0,
        val blocked: Int = 0,
    )

    private val topics = LinkedHashMap<String, ObservedTopic>()
    private val blocked = LinkedHashSet<String>()
    private val merged = LinkedHashMap<String, String>()
    private val moved = HashMap<String, String>()

    val blockedCount: Int get() = blocked.size

    init {
        for (t in data.topics) {
            topics[t.id] = t
        }
        blocked.addAll(data.blocked.takeLast(LearnTuning.TOPIC_BLOCKED_CAP))
        merged.putAll(data.merged)
    }

    fun data(): TopicPoolData = TopicPoolData(
        version = if (merged.isNotEmpty()) 2 else 1,
        topics = topics.values.toList(),
        blocked = blocked.toList(),
        merged = merged.toMap(),
    )

    fun all(): List<ObservedTopic> = topics.values.toList()

    operator fun get(id: String): ObservedTopic? = topics[id]

    fun strongest(
        nowMs: Long,
        limit: Int,
        allowSensitive: Boolean = false,
        packageName: String? = null,
    ): List<ObservedTopic> {
        if (limit <= 0) return emptyList()
        val eligible = topics.values
            .filter { allowSensitive || !it.sensitive }
            .sortedByDescending { it.score(nowMs) }
        if (packageName.isNullOrBlank()) return eligible.take(limit)

        val appCap = ((limit.toLong() * 2L) / 3L).toInt()
        val fromApp = eligible.filter { packageName in it.evidence }.take(appCap)
        val picked = LinkedHashMap<String, ObservedTopic>()
        for (t in fromApp) picked[t.id] = t
        for (t in eligible) {
            if (picked.size >= limit) break
            picked.putIfAbsent(t.id, t)
        }
        return picked.values.toList()
    }

    fun apply(
        packageName: String,
        events: List<LearnEvent>,
        signals: List<LearnSignal>,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        allowSensitive: Boolean = false,
    ): Applied {
        val byEvent = LinkedHashMap<Int, MutableSet<String>>()
        var appliedCount = 0
        var missingCount = 0
        var blockedCountLocal = 0

        for (sig in signals) {
            if (sig.sensitive && !allowSensitive) continue
            val cited = sig.events.mapNotNull { events.getOrNull(it) }
            if (cited.isEmpty()) continue
            val days = cited.map { dayOf(it.seenAtMs, zone) }
            val openedDelta = cited.count { it.outcome == LearnOutcome.Opened }
            val dismissedDelta = cited.count { it.outcome == LearnOutcome.Dismissed }

            val targetId = sig.topicId?.let { resolveMoved(it) }
            val updated = if (targetId != null) {
                val existing = topics[targetId]
                if (existing == null) {
                    missingCount++
                    null
                } else {
                    existing.copy(
                        lastSeenMs = maxOf(existing.lastSeenMs, nowMs),
                        evidence = addDays(existing.evidence, packageName, days),
                        opened = existing.opened + openedDelta,
                        dismissed = existing.dismissed + dismissedDelta,
                        sensitive = existing.sensitive || sig.sensitive,
                    )
                }
            } else {
                val label = sig.newLabel?.trim().orEmpty()
                val kind = sig.newKind
                if (label.isEmpty() || kind == null) {
                    missingCount++
                    null
                } else if (LearnText.sensitive(label)) {
                    null
                } else {
                    val fp = fingerprint(label)
                    if (fp in blocked) {
                        blockedCountLocal++
                        null
                    } else {
                        val mergedTarget = merged[fp]?.let { topics[resolveMoved(it)] }
                        val byLabel = mergedTarget ?: topics.values.firstOrNull { fingerprint(it.label) == fp }
                        if (byLabel != null) {
                            byLabel.copy(
                                lastSeenMs = maxOf(byLabel.lastSeenMs, nowMs),
                                evidence = addDays(byLabel.evidence, packageName, days),
                                opened = byLabel.opened + openedDelta,
                                dismissed = byLabel.dismissed + dismissedDelta,
                                sensitive = byLabel.sensitive || sig.sensitive,
                            )
                        } else {
                            ObservedTopic(
                                id = newId(),
                                kind = kind,
                                label = label,
                                firstSeenMs = nowMs,
                                lastSeenMs = nowMs,
                                evidence = addDays(emptyMap(), packageName, days),
                                opened = openedDelta,
                                dismissed = dismissedDelta,
                                sensitive = sig.sensitive,
                            )
                        }
                    }
                }
            }

            if (updated != null) {
                topics[updated.id] = updated
                appliedCount++
                for (evIdx in sig.events) {
                    if (evIdx in events.indices) {
                        byEvent.getOrPut(evIdx) { LinkedHashSet() }.add(updated.id)
                    }
                }
            }
        }
        return Applied(byEvent, appliedCount, missingCount, blockedCountLocal)
    }

    fun addOutcome(ids: Set<String>, outcome: LearnOutcome, allowSensitive: Boolean = false): Boolean {
        if (ids.isEmpty() || outcome == LearnOutcome.None) return false
        var changed = false
        for (rawId in ids) {
            val id = resolveMoved(rawId)
            val t = topics[id] ?: continue
            if (t.sensitive && !allowSensitive) continue
            topics[id] = when (outcome) {
                LearnOutcome.Opened -> t.copy(opened = t.opened + 1)
                LearnOutcome.Dismissed -> t.copy(dismissed = t.dismissed + 1)
                LearnOutcome.None -> t
            }
            changed = true
        }
        return changed
    }

    fun maintain(nowMs: Long): Set<String> {
        val removed = LinkedHashSet<String>()
        val it = topics.entries.iterator()
        while (it.hasNext()) {
            val (id, t) = it.next()
            if (t.retention(nowMs) < LearnTuning.FORGET_BELOW) {
                removed.add(id)
                it.remove()
            }
        }
        if (topics.size > LearnTuning.POOL_CAP) {
            val byLowest = topics.values.sortedBy { it.score(nowMs) }
            val drop = topics.size - LearnTuning.POOL_CAP
            for (i in 0 until drop) {
                val id = byLowest[i].id
                topics.remove(id)
                removed.add(id)
            }
        }
        if (removed.isNotEmpty()) {
            merged.entries.removeAll { it.value in removed }
        }
        return removed
    }

    fun delete(id: String): Boolean {
        val t = topics.remove(id) ?: return false
        val fp = fingerprint(t.label)
        addBlocked(fp)
        merged.remove(fp)
        val aliases = merged.filterValues { it == id }.keys.toList()
        for (alias in aliases) {
            addBlocked(alias)
            merged.remove(alias)
        }
        return true
    }

    fun merge(fromId: String, intoId: String): Boolean {
        if (fromId == intoId) return false
        val from = topics[fromId] ?: return false
        val into = topics[intoId] ?: return false
        var combinedEvidence = into.evidence
        for ((pkg, days) in from.evidence) {
            combinedEvidence = addDays(combinedEvidence, pkg, days)
        }
        val combined = into.copy(
            firstSeenMs = minOf(into.firstSeenMs, from.firstSeenMs),
            lastSeenMs = maxOf(into.lastSeenMs, from.lastSeenMs),
            evidence = combinedEvidence,
            opened = into.opened + from.opened,
            dismissed = into.dismissed + from.dismissed,
            sensitive = into.sensitive || from.sensitive,
        )
        topics[intoId] = combined
        topics.remove(fromId)
        moved[fromId] = intoId

        val fromFp = fingerprint(from.label)
        blocked.remove(fromFp)
        if (fromFp != fingerprint(into.label)) {
            merged[fromFp] = intoId
        }
        for ((alias, target) in merged.entries.toList()) {
            if (target == fromId) {
                merged[alias] = intoId
            }
        }
        while (merged.size > LearnTuning.TOPIC_MERGED_CAP) {
            val oldest = merged.entries.iterator().next().key
            merged.remove(oldest)
        }
        return true
    }

    fun allowAgain(): Boolean {
        if (blocked.isEmpty()) return false
        blocked.clear()
        return true
    }

    fun clear() {
        topics.clear()
        blocked.clear()
        merged.clear()
        moved.clear()
    }

    fun deleteSensitive(): Set<String> {
        val removed = LinkedHashSet<String>()
        val it = topics.entries.iterator()
        while (it.hasNext()) {
            val (id, t) = it.next()
            if (t.sensitive) {
                removed.add(id)
                it.remove()
            }
        }
        merged.entries.removeAll { it.value in removed }
        return removed
    }

    fun clearApp(packageName: String): Set<String> {
        val removed = LinkedHashSet<String>()
        val it = topics.entries.iterator()
        while (it.hasNext()) {
            val (id, t) = it.next()
            if (packageName !in t.evidence) continue
            val remaining = t.evidence - packageName
            if (remaining.isEmpty()) {
                removed.add(id)
                it.remove()
            } else {
                topics[id] = t.copy(evidence = remaining)
            }
        }
        merged.entries.removeAll { it.value in removed }
        return removed
    }

    private fun resolveMoved(id: String): String {
        var cur = id
        val seen = HashSet<String>()
        while (cur in moved && seen.add(cur)) {
            cur = moved.getValue(cur)
        }
        return cur
    }

    private fun addBlocked(fp: String) {
        blocked.remove(fp)
        blocked.add(fp)
        while (blocked.size > LearnTuning.TOPIC_BLOCKED_CAP) {
            val oldest = blocked.iterator().next()
            blocked.remove(oldest)
        }
    }

    companion object {
        private val SPACES = Regex("\\s+")
        private const val HEX = "0123456789abcdef"
        private val RNG = SecureRandom()

        fun randomId(): String {
            val bytes = ByteArray(6)
            RNG.nextBytes(bytes)
            val sb = StringBuilder(13).append('k')
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
            }
            return sb.toString()
        }

        fun normalize(label: String): String = SPACES.replace(label.trim().lowercase(), " ")

        fun fingerprint(label: String): String = normalize(label)

        fun dayOf(ms: Long, zone: ZoneId): Long = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toEpochDay()

        internal fun addDays(
            current: Map<String, List<Long>>,
            packageName: String,
            newDays: List<Long>,
        ): Map<String, List<Long>> {
            val out = LinkedHashMap<String, List<Long>>(current)
            val existing = out[packageName].orEmpty()
            val mergedDays = (existing + newDays).distinct().sorted().takeLast(LearnTuning.DAYS_PER_APP)
            out[packageName] = mergedDays
            if (out.size > LearnTuning.APPS_PER_TOPIC) {
                val byOldest = out.entries.sortedBy { it.value.maxOrNull() ?: Long.MIN_VALUE }
                val excess = out.size - LearnTuning.APPS_PER_TOPIC
                for (i in 0 until excess) {
                    out.remove(byOldest[i].key)
                }
            }
            return out
        }

        fun mergeCandidates(
            topic: ObservedTopic,
            pool: List<ObservedTopic>,
            nowMs: Long,
        ): List<ObservedTopic> {
            val basePairs = pairsOf(topic.label)
            if (basePairs.isEmpty()) return emptyList()
            return pool.filter { other ->
                if (other.id == topic.id) return@filter false
                val op = pairsOf(other.label)
                if (op.isEmpty()) return@filter false
                val overlap = basePairs.count { it in op }
                val denom = minOf(basePairs.size, op.size)
                overlap * 2 >= denom
            }.sortedWith(
                compareByDescending<ObservedTopic> { other ->
                    val op = pairsOf(other.label)
                    basePairs.count { it in op }
                }.thenByDescending { it.score(nowMs) },
            )
        }

        internal fun pairsOf(label: String): Set<String> {
            val n = normalize(label).replace(" ", "")
            if (n.length < 2) return if (n.isEmpty()) emptySet() else setOf(n)
            val set = LinkedHashSet<String>()
            for (i in 0 until n.length - 1) {
                set.add(n.substring(i, i + 2))
            }
            return set
        }
    }
}
