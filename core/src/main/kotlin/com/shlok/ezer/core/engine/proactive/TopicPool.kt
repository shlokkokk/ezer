package com.shlok.ezer.core.engine.proactive

import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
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
        fun ofWire(s: String?): TopicKind? = entries.find { it.wire == s }
    }
}

/** Something that keeps coming up in notifications. [evidence] is the days it was seen on, for each app. */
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
    /** The same day in two apps counts twice here and once in [days]. */
    val evidenceCount: Int get() = evidence.values.sumOf(List<Long>::size)
    val days: Int get() = evidence.values.flatMapTo(HashSet()) { it }.size
    val apps: Int get() = evidence.size
    val established: Boolean get() = days >= LearnTuning.ESTABLISHED_DAYS

    val strength: Double
        get() = maxOf(0.0, evidenceCount + LearnTuning.OPENED_BONUS * opened - LearnTuning.DISMISSED_PENALTY * dismissed)

    /** How much of it is still remembered, from 1 down to 0. The stronger a topic, the slower it fades. */
    fun retention(nowMs: Long): Double {
        val quietDays = maxOf(0L, nowMs - lastSeenMs).toDouble() / LearnTuning.DAY_MS
        return exp(-quietDays / (LearnTuning.STABILITY_DAYS * (1 + strength)))
    }

    fun score(nowMs: Long): Double = strength * retention(nowMs)
}

/** [blocked] and the keys of [merged] are fingerprints, so the words of a deleted topic are not kept anywhere. */
@Serializable
data class TopicPoolData(
    val version: Int = 1,
    val topics: List<ObservedTopic> = emptyList(),
    val blocked: List<String> = emptyList(),
    val merged: Map<String, String> = emptyMap(),
)

/** What the model found in the [events] of a batch: a topic it was shown, or a new one with a kind and a label. */
data class LearnSignal(
    val events: List<Int>,
    val topicId: String? = null,
    val newKind: TopicKind? = null,
    val newLabel: String? = null,
    val sensitive: Boolean = false,
)

/** The topics Ezer has learned. Not safe for several threads; the caller keeps it on one. */
class TopicPool(data: TopicPoolData = TopicPoolData(), private val newId: () -> String = ::randomId) {
    private val topics = data.topics.associateByTo(LinkedHashMap()) { it.id }
    private val blocked = data.blocked.toCollection(LinkedHashSet())

    /** Fingerprint of a label the user merged away, to the topic it went into. */
    private val aliases = LinkedHashMap(data.merged)

    /** Topics merged since the start, for an answer of the model that still names the old id. */
    private val moved = HashMap<String, String>()

    fun data(): TopicPoolData =
        TopicPoolData(topics = topics.values.toList(), blocked = blocked.toList(), merged = aliases.filterValues(topics::containsKey))

    val blockedCount: Int get() = blocked.size

    fun all(): List<ObservedTopic> = topics.values.toList()

    operator fun get(id: String): ObservedTopic? = topics[id]

    /** The strongest topics now. With [packageName], up to two thirds of the places go to topics that app has shown before. */
    fun strongest(
        nowMs: Long, limit: Int = LearnTuning.EXISTING_MAX, includeSensitive: Boolean = false, packageName: String? = null,
    ): List<ObservedTopic> {
        val ranked = topics.values.filter { includeSensitive || !it.sensitive }.sortedByDescending { it.score(nowMs) }
        if (packageName == null) return ranked.take(limit)
        val (ofApp, others) = ranked.partition { packageName in it.evidence }
        val first = ofApp.take(limit * 2 / 3)
        val rest = if (first.size == ofApp.size) others else (ranked - first.toSet())
        return first + rest.take(limit - first.size)
    }

    /** [byEvent]: the topics each event of the batch ended up in. [missing]: signals that could not be used. */
    data class Applied(val byEvent: Map<Int, Set<String>>, val applied: Int, val missing: Int, val blocked: Int = 0)

    /**
     * Takes in what the model found in one batch of one app. However often a topic is named in the batch, it counts once, on the day of the
     * newest event it was found in.
     */
    fun apply(
        packageName: String, events: List<LearnEvent>, signals: List<LearnSignal>, nowMs: Long, zone: ZoneId, allowSensitive: Boolean = false,
    ): Applied {
        val found = LinkedHashMap<String, MutableSet<Int>>()
        val sensitive = HashSet<String>()
        var applied = 0
        var missing = 0
        var refused = 0
        for (signal in signals) {
            val about = signal.events.filter(events.indices::contains)
            if (about.isEmpty()) continue
            val place = if (signal.sensitive && !allowSensitive) Place.Missing else placeFor(signal, nowMs)
            when {
                place is Place.Blocked -> refused++
                place is Place.Topic && (allowSensitive || !topics.getValue(place.id).sensitive) -> {
                    found.getOrPut(place.id, ::LinkedHashSet) += about
                    if (signal.sensitive) sensitive += place.id
                    applied++
                }
                else -> missing++
            }
        }
        val byEvent = HashMap<Int, MutableSet<String>>()
        for ((id, about) in found) {
            val seen = minOf(nowMs, about.maxOf { events[it].postedAtMs })
            topics.computeIfPresent(id) { _, t ->
                t.copy(
                    evidence = addDays(t.evidence, packageName, listOf(dayOf(seen, zone))),
                    lastSeenMs = maxOf(t.lastSeenMs, seen),
                    opened = t.opened + about.count { events[it].outcome == LearnOutcome.Opened },
                    dismissed = t.dismissed + about.count { events[it].outcome == LearnOutcome.Dismissed },
                    sensitive = t.sensitive || id in sensitive,
                )
            }
            for (i in about) byEvent.getOrPut(i, ::HashSet) += id
        }
        maintain(nowMs)
        return Applied(byEvent.mapValues { (_, ids) -> ids.filterTo(HashSet(), topics::containsKey) }, applied, missing, refused)
    }

    private sealed interface Place {
        class Topic(val id: String) : Place
        data object Blocked : Place
        data object Missing : Place
    }

    private fun placeFor(signal: LearnSignal, nowMs: Long): Place {
        if (signal.topicId != null) {
            val id = moved[signal.topicId] ?: signal.topicId
            return if (id in topics) Place.Topic(id) else Place.Missing
        }
        val kind = signal.newKind ?: return Place.Missing
        val label = signal.newLabel ?: return Place.Missing
        if (LearnText.sensitive(label)) return Place.Missing
        val name = normalize(label)
        topics.values.find { it.kind == kind && normalize(it.label) == name }?.let { return Place.Topic(it.id) }
        val print = fingerprint(label)
        aliases[print]?.takeIf(topics::containsKey)?.let { return Place.Topic(it) }
        if (print in blocked) return Place.Blocked
        val id = generateSequence(newId).first { it !in topics }
        topics[id] = ObservedTopic(id, kind, label, firstSeenMs = nowMs, lastSeenMs = nowMs, sensitive = signal.sensitive)
        return Place.Topic(id)
    }

    /** Counts what the user did with a notification for the topics it was put in. */
    fun addOutcome(ids: Set<String>, outcome: LearnOutcome, allowSensitive: Boolean = false): Boolean {
        val opened = if (outcome == LearnOutcome.Opened) 1 else 0
        val dismissed = if (outcome == LearnOutcome.Dismissed) 1 else 0
        if (opened + dismissed == 0) return false
        val counted = ids.mapNotNull(topics::get).filter { allowSensitive || !it.sensitive }
        for (t in counted) topics[t.id] = t.copy(opened = t.opened + opened, dismissed = t.dismissed + dismissed)
        return counted.isNotEmpty()
    }

    /** Lets go of faded topics, and of the weakest ones when there are too many. Returns their ids. */
    fun maintain(nowMs: Long): Set<String> {
        val gone = topics.values.filter { it.retention(nowMs) < LearnTuning.FORGET_BELOW }.mapTo(HashSet(), ObservedTopic::id)
        val over = topics.size - gone.size - LearnTuning.POOL_CAP
        if (over > 0) topics.values.filter { it.id !in gone }.sortedBy { it.score(nowMs) }.take(over).mapTo(gone, ObservedTopic::id)
        topics.keys -= gone
        return gone
    }

    /** Deletes a topic for good: neither its label nor one that was merged into it is learned again. */
    fun delete(id: String): Boolean {
        val topic = topics.remove(id) ?: return false
        val names = aliases.filterValues { it == id }.keys + fingerprint(topic.label)
        aliases -= names
        blocked -= names
        blocked += names
        blocked.dropOldest(LearnTuning.TOPIC_BLOCKED_CAP)
        return true
    }

    /** Puts [fromId] into [intoId]. The label of the first leads to the second from now on. */
    fun merge(fromId: String, intoId: String): Boolean {
        if (fromId == intoId) return false
        val into = topics[intoId] ?: return false
        val from = topics.remove(fromId) ?: return false
        val both = (into.evidence.keys + from.evidence.keys).associateWith { app ->
            (into.evidence[app].orEmpty() + from.evidence[app].orEmpty()).distinct().sorted().takeLast(LearnTuning.DAYS_PER_APP)
        }
        val newest = both.keys.sortedByDescending { both.getValue(it).lastOrNull() ?: Long.MIN_VALUE }.take(LearnTuning.APPS_PER_TOPIC)
        topics[intoId] = into.copy(
            firstSeenMs = minOf(into.firstSeenMs, from.firstSeenMs),
            lastSeenMs = maxOf(into.lastSeenMs, from.lastSeenMs),
            evidence = both.filterKeys(newest::contains),
            opened = into.opened + from.opened,
            dismissed = into.dismissed + from.dismissed,
            sensitive = into.sensitive || from.sensitive,
        )
        aliases.values.removeAll { it != fromId && it !in topics }
        aliases.replaceAll { _, id -> if (id == fromId) intoId else id }
        val print = fingerprint(from.label)
        aliases -= print
        aliases[print] = intoId
        aliases.keys.dropOldest(LearnTuning.TOPIC_MERGED_CAP)
        blocked -= print
        moved.replaceAll { _, id -> if (id == fromId) intoId else id }
        moved[fromId] = intoId
        return true
    }

    /** Topics deleted earlier may be learned again. */
    fun allowAgain(): Boolean = blocked.isNotEmpty().also { blocked.clear() }

    /** Forgets every topic. What the user deleted stays blocked. */
    fun clear() {
        topics.clear()
        aliases.clear()
        moved.clear()
    }

    fun deleteSensitive(): Set<String> {
        val ids = topics.values.filter(ObservedTopic::sensitive).mapTo(LinkedHashSet(), ObservedTopic::id)
        topics.keys -= ids
        return ids
    }

    /** Takes out what one app has shown. Returns the topics that only came from it and are gone now. */
    fun clearApp(packageName: String): Set<String> {
        val gone = HashSet<String>()
        for (t in topics.values.filter { packageName in it.evidence }) {
            val others = t.evidence - packageName
            if (others.isEmpty()) gone += t.id else topics[t.id] = t.copy(evidence = others)
        }
        topics.keys -= gone
        return gone
    }

    companion object {
        /** Every kind of space, also the ones that cannot be seen. */
        private val SPACES = Regex("[\\s\\p{Z}\\u200B\\uFEFF]+")

        fun randomId(): String = "k" + UUID.randomUUID().toString().filter { it != '-' }.substring(0, 12)

        /** Two labels are the same when only case, width or spaces differ. */
        fun normalize(label: String): String = Normalizer.normalize(label, Normalizer.Form.NFKC).lowercase(Locale.ROOT).replace(SPACES, "")

        fun fingerprint(label: String): String = NoticeDedup.idOf("topic:${normalize(label)}")

        fun dayOf(ms: Long, zone: ZoneId): Long = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toEpochDay()

        /** The other topics, the ones with the most similar label first. */
        fun mergeCandidates(of: ObservedTopic, all: List<ObservedTopic>, nowMs: Long): List<ObservedTopic> {
            val pairs = pairsOf(of.label)
            return (all.filter { it.id != of.id }).sortedWith(
                compareByDescending<ObservedTopic> { (pairsOf(it.label) intersect pairs).size }.thenByDescending { it.score(nowMs) },
            )
        }

        private fun pairsOf(label: String): Set<String> = normalize(label).windowedSequence(2).toSet()

        /** Adds days to an app. Too many days: the oldest go. Too many apps: the one that was quiet the longest goes, never [packageName]. */
        internal fun addDays(evidence: Map<String, List<Long>>, packageName: String, days: List<Long>): Map<String, List<Long>> {
            val out = LinkedHashMap(evidence)
            out[packageName] = (evidence[packageName].orEmpty() + days).distinct().sorted().takeLast(LearnTuning.DAYS_PER_APP)
            while (out.size > LearnTuning.APPS_PER_TOPIC) {
                val quietest = out.keys.filter { it != packageName }.minByOrNull { out.getValue(it).lastOrNull() ?: Long.MIN_VALUE } ?: break
                out -= quietest
            }
            return out
        }
    }
}

/** Takes entries off the front until at most [max] are left. */
internal fun MutableSet<String>.dropOldest(max: Int) {
    val over = size - max
    if (over > 0) removeAll(take(over).toSet())
}
