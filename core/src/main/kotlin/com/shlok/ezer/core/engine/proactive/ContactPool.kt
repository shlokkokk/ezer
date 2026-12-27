package com.shlok.ezer.core.engine.proactive

import java.time.ZoneId
import kotlin.math.exp
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class ContactDrop {
    OverLimit,
    Malformed,
    UnknownId,
    NoIds,
    Off,
    NoIdentity,
    Blocked,
}

@Serializable
enum class ContactType(val wire: String) {
    @SerialName("person") Person("person"),
    @SerialName("group") Group("group");

    companion object {
        fun ofWire(s: String?): ContactType? =
            entries.firstOrNull { it.wire.equals(s?.trim(), ignoreCase = true) }
    }
}

@Serializable
enum class ContactRelation(val wire: String) {
    @SerialName("family") Family("family"),
    @SerialName("partner") Partner("partner"),
    @SerialName("friend") Friend("friend"),
    @SerialName("colleague") Colleague("colleague"),
    @SerialName("classmate") Classmate("classmate"),
    @SerialName("other") Other("other"),
    @SerialName("unknown") Unknown("unknown");

    companion object {
        fun ofWire(s: String?): ContactRelation? =
            entries.firstOrNull { it.wire.equals(s?.trim(), ignoreCase = true) }
    }
}

@Serializable
data class ObservedContact(
    val id: String,
    val packageName: String,
    val name: String? = null,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val typeVotes: Map<ContactType, List<Long>> = emptyMap(),
    val relationVotes: Map<ContactRelation, List<Long>> = emptyMap(),
    val days: List<Long> = emptyList(),
    val topics: List<String> = emptyList(),
    val userRelation: ContactRelation? = null,
) {
    val sensitive: Boolean get() = relation == ContactRelation.Partner
    val userSet: Boolean get() = userRelation != null
    val established: Boolean get() = days.size >= LearnTuning.CONTACT_ESTABLISHED_DAYS
    val strength: Double get() = days.size.toDouble()

    val type: ContactType
        get() {
            val person = typeVotes[ContactType.Person]?.size ?: 0
            val group = typeVotes[ContactType.Group]?.size ?: 0
            return if (group > person) ContactType.Group else ContactType.Person
        }

    val relation: ContactRelation
        get() {
            if (userRelation != null) return userRelation
            val counts = relationVotes
                .filterKeys { it != ContactRelation.Unknown }
                .mapValues { it.value.distinct().size }
            if (counts.isEmpty()) return ContactRelation.Unknown
            val total = counts.values.sum()
            val best = counts.maxByOrNull { it.value } ?: return ContactRelation.Unknown
            return if (best.value >= LearnTuning.RELATION_MIN_DAYS && best.value * 2 > total) {
                best.key
            } else {
                ContactRelation.Unknown
            }
        }

    fun retention(nowMs: Long): Double {
        val dtDays = ((nowMs - lastSeenMs).coerceAtLeast(0L)).toDouble() / LearnTuning.DAY_MS.toDouble()
        val stability = LearnTuning.STABILITY_DAYS * (1.0 + strength)
        return exp(-dtDays / stability)
    }

    fun score(nowMs: Long): Double = strength * retention(nowMs)
}

@Serializable
data class ContactPoolData(
    val version: Int = 1,
    val contacts: List<ObservedContact> = emptyList(),
    val blocked: List<String> = emptyList(),
)

data class ContactSignal(
    val events: List<Int>,
    val type: ContactType,
    val relation: ContactRelation,
)

class ContactPool(data: ContactPoolData = ContactPoolData()) {
    data class Applied(
        val accepted: Int,
        val dropped: Map<ContactDrop, Int>,
        val changed: Boolean,
    )

    private val contacts = LinkedHashMap<String, ObservedContact>()
    private val blocked = LinkedHashSet<String>()

    val blockedCount: Int get() = blocked.size

    init {
        for (c in data.contacts) {
            contacts[c.id] = c
        }
        blocked.addAll(data.blocked.takeLast(LearnTuning.CONTACT_BLOCKED_CAP))
    }

    fun data(): ContactPoolData = ContactPoolData(
        version = 1,
        contacts = contacts.values.toList(),
        blocked = blocked.toList(),
    )

    fun all(): List<ObservedContact> = contacts.values.toList()

    fun get(id: String): ObservedContact? = contacts[id]

    fun apply(
        events: List<LearnEvent>,
        signals: List<ContactSignal>,
        topicsByEvent: Map<Int, Set<String>>,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        allowSensitive: Boolean = false,
        strategy: ContactIdStrategy = LearnTuning.CONTACT_ID,
    ): Applied {
        val dropped = LinkedHashMap<ContactDrop, Int>()
        fun drop(why: ContactDrop) {
            dropped[why] = (dropped[why] ?: 0) + 1
        }
        var accepted = 0
        var changed = false

        for (sig in signals) {
            if (sig.relation == ContactRelation.Partner && !allowSensitive) {
                drop(ContactDrop.Off)
                continue
            }
            val cited = sig.events.mapNotNull { idx -> events.getOrNull(idx)?.let { idx to it } }
            if (cited.isEmpty()) {
                drop(ContactDrop.NoIds)
                continue
            }
            val firstEvent = cited.first().second
            if (firstEvent.titleIsSpeaker) {
                drop(ContactDrop.NoIdentity)
                continue
            }
            val identity = ContactIdentity.of(firstEvent.packageName, firstEvent.key, firstEvent.title, strategy)
            if (identity == null) {
                drop(ContactDrop.NoIdentity)
                continue
            }
            val legacyId = ContactIdentity.of(
                firstEvent.packageName,
                firstEvent.key,
                firstEvent.title,
                ContactIdStrategy.KeyAndTitle,
            )?.id
            if (identity.id in blocked || (legacyId != null && legacyId in blocked)) {
                if (legacyId != null && legacyId in blocked && identity.id !in blocked) {
                    addBlocked(identity.id)
                    changed = true
                }
                drop(ContactDrop.Blocked)
                continue
            }

            val dayList = cited.map { TopicPool.dayOf(it.second.seenAtMs, zone) }
            val citedTopics = cited.flatMap { topicsByEvent[it.first].orEmpty() }.distinct()
            val knownType = knownType(cited.map { it.second }) ?: sig.type
            val existing = contacts[identity.id]
            val updated = if (existing != null) {
                existing.copy(
                    name = existing.name ?: identity.name,
                    lastSeenMs = maxOf(existing.lastSeenMs, nowMs),
                    typeVotes = vote(existing.typeVotes, knownType, dayList),
                    relationVotes = if (sig.relation != ContactRelation.Unknown) {
                        vote(existing.relationVotes, sig.relation, dayList)
                    } else {
                        existing.relationVotes
                    },
                    days = addDays(existing.days, dayList),
                    topics = (existing.topics + citedTopics).distinct().takeLast(LearnTuning.CONTACT_TOPICS),
                )
            } else {
                ObservedContact(
                    id = identity.id,
                    packageName = firstEvent.packageName,
                    name = identity.name,
                    firstSeenMs = nowMs,
                    lastSeenMs = nowMs,
                    typeVotes = vote(emptyMap(), knownType, dayList),
                    relationVotes = if (sig.relation != ContactRelation.Unknown) {
                        vote(emptyMap(), sig.relation, dayList)
                    } else {
                        emptyMap()
                    },
                    days = addDays(emptyList(), dayList),
                    topics = citedTopics.takeLast(LearnTuning.CONTACT_TOPICS),
                )
            }
            contacts[updated.id] = updated
            accepted++
            changed = true
        }
        return Applied(accepted, dropped, changed)
    }

    fun maintain(nowMs: Long, liveTopics: Set<String>? = null): Boolean {
        var changed = false
        val it = contacts.entries.iterator()
        while (it.hasNext()) {
            val (_, c) = it.next()
            if (!c.userSet && c.retention(nowMs) < LearnTuning.FORGET_BELOW) {
                it.remove()
                changed = true
            } else if (liveTopics != null && c.topics.any { it !in liveTopics }) {
                contacts[c.id] = c.copy(topics = c.topics.filter { it in liveTopics })
                changed = true
            }
        }
        if (contacts.size > LearnTuning.CONTACT_CAP) {
            val evictable = contacts.values.filter { !it.userSet }.sortedBy { it.score(nowMs) }
            val need = contacts.size - LearnTuning.CONTACT_CAP
            for (i in 0 until minOf(need, evictable.size)) {
                contacts.remove(evictable[i].id)
                changed = true
            }
        }
        return changed
    }

    fun remapTopic(from: String, into: String): Boolean {
        var changed = false
        for ((id, c) in contacts.entries.toList()) {
            if (from in c.topics) {
                val next = c.topics.map { if (it == from) into else it }.distinct().takeLast(LearnTuning.CONTACT_TOPICS)
                contacts[id] = c.copy(topics = next)
                changed = true
            }
        }
        return changed
    }

    fun forgetTopics(ids: Set<String>): Boolean {
        if (ids.isEmpty()) return false
        var changed = false
        for ((id, c) in contacts.entries.toList()) {
            if (c.topics.any { it in ids }) {
                contacts[id] = c.copy(topics = c.topics - ids)
                changed = true
            }
        }
        return changed
    }

    fun setRelation(id: String, relation: ContactRelation?): Boolean {
        val c = contacts[id] ?: return false
        contacts[id] = c.copy(userRelation = relation)
        return true
    }

    fun delete(id: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Boolean {
        val c = contacts.remove(id) ?: return false
        val canonical = c.name?.let { ContactIdentity.ofStored(c.packageName, it, strategy) }
        addBlocked(canonical ?: id)
        return true
    }

    fun forget(id: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Boolean {
        val removed = delete(id, strategy)
        if (!removed) {
            addBlocked(id)
            return true
        }
        return true
    }

    fun adoptIdentities(strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Boolean {
        if (strategy != ContactIdStrategy.Title) return false
        val legacy = contacts.values.filter { fromAnOlderStrategy(it.id) }
        if (legacy.isEmpty()) return false
        var changed = false
        for (old in legacy) {
            val name = old.name ?: continue
            val newId = ContactIdentity.ofStored(old.packageName, name, strategy) ?: continue
            if (newId == old.id) continue
            contacts.remove(old.id)
            if (newId in blocked || old.id in blocked) {
                changed = true
                continue
            }
            val existing = contacts[newId]
            contacts[newId] = if (existing != null) merge(existing, old.copy(id = newId)) else old.copy(id = newId)
            changed = true
        }
        return changed
    }

    fun allowAgain(): Boolean {
        if (blocked.isEmpty()) return false
        blocked.clear()
        return true
    }

    fun clear(): Boolean {
        val changed = contacts.isNotEmpty() || blocked.isNotEmpty()
        contacts.clear()
        blocked.clear()
        return changed
    }

    fun clearApp(packageName: String): Boolean = contacts.entries.removeAll { it.value.packageName == packageName }

    fun deleteSensitive(): Boolean {
        var changed = false
        for ((id, c) in contacts.entries.toList()) {
            val dropPartnerVote = ContactRelation.Partner in c.relationVotes
            val clearUserPartner = c.userRelation == ContactRelation.Partner
            if (dropPartnerVote || clearUserPartner) {
                contacts[id] = c.copy(
                    relationVotes = c.relationVotes - ContactRelation.Partner,
                    userRelation = if (clearUserPartner) null else c.userRelation,
                )
                changed = true
            }
        }
        return changed
    }

    private fun addBlocked(id: String) {
        blocked.remove(id)
        blocked.add(id)
        while (blocked.size > LearnTuning.CONTACT_BLOCKED_CAP) {
            val oldest = blocked.iterator().next()
            blocked.remove(oldest)
        }
    }

    companion object {
        private fun knownType(events: List<LearnEvent>): ContactType? {
            if (events.any { it.group == true }) return ContactType.Group
            if (events.any { it.group == false }) return ContactType.Person
            return null
        }

        private fun addDays(existing: List<Long>, added: List<Long>): List<Long> =
            (existing + added).distinct().sorted().takeLast(LearnTuning.CONTACT_DAYS)

        private fun <T> vote(
            current: Map<T, List<Long>>,
            key: T,
            days: List<Long>,
        ): Map<T, List<Long>> {
            val out = LinkedHashMap<T, List<Long>>(current)
            out[key] = addDays(out[key].orEmpty(), days)
            return out
        }

        private fun fromAnOlderStrategy(id: String): Boolean =
            id.startsWith(ContactIdStrategy.KeyAndTitle.prefix)

        private fun merge(a: ObservedContact, b: ObservedContact): ObservedContact {
            var tv = a.typeVotes
            for ((k, ds) in b.typeVotes) tv = vote(tv, k, ds)
            var rv = a.relationVotes
            for ((k, ds) in b.relationVotes) rv = vote(rv, k, ds)
            return a.copy(
                name = a.name ?: b.name,
                firstSeenMs = minOf(a.firstSeenMs, b.firstSeenMs),
                lastSeenMs = maxOf(a.lastSeenMs, b.lastSeenMs),
                typeVotes = tv,
                relationVotes = rv,
                days = addDays(a.days, b.days),
                topics = (a.topics + b.topics).distinct().takeLast(LearnTuning.CONTACT_TOPICS),
                userRelation = a.userRelation ?: b.userRelation,
            )
        }
    }
}
