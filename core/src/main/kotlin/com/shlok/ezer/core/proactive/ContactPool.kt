package com.shlok.ezer.core.proactive

import java.time.ZoneId
import kotlin.math.exp
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class ContactType(val wire: String) {
    @SerialName("person") Person("person"),
    @SerialName("group") Group("group");

    companion object {
        fun ofWire(s: String?): ContactType? = entries.firstOrNull { it.wire == s }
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
        fun ofWire(s: String?): ContactRelation? = entries.firstOrNull { it.wire == s }
    }
}

@Serializable
data class ObservedContact(
    val id: String,
    val packageName: String,
    val name: String,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val typeVotes: Map<ContactType, List<Long>> = emptyMap(),
    val relationVotes: Map<ContactRelation, List<Long>> = emptyMap(),
    val days: List<Long> = emptyList(),
    val topics: List<String> = emptyList(),
    val userRelation: ContactRelation? = null,
) {
    
    val sensitive: Boolean get() = userRelation == ContactRelation.Partner || ContactRelation.Partner in relationVotes

    
    val type: ContactType
        get() = typeVotes.entries.maxWithOrNull(compareBy({ it.value.size }, { it.value.lastOrNull() ?: Long.MIN_VALUE }))?.key
            ?: ContactType.Person

    
    val relation: ContactRelation
        get() {
            userRelation?.let { return it }
            val total = relationVotes.values.sumOf { it.size }
            val top = relationVotes.entries.maxByOrNull { it.value.size } ?: return ContactRelation.Unknown
            return if (top.value.size >= LearnTuning.RELATION_MIN_DAYS && top.value.size * 2 > total) top.key else ContactRelation.Unknown
        }

    
    val userSet: Boolean get() = userRelation != null

    
    val established: Boolean get() = days.size >= LearnTuning.CONTACT_ESTABLISHED_DAYS

    
    val strength: Double get() = days.size.toDouble()

    
    fun retention(nowMs: Long): Double {
        val dtDays = (nowMs - lastSeenMs).coerceAtLeast(0L).toDouble() / LearnTuning.DAY_MS
        return exp(-dtDays / (LearnTuning.STABILITY_DAYS * (1 + strength)))
    }

    fun score(nowMs: Long): Double = strength * retention(nowMs)
}

@Serializable
data class ContactPoolData(
    val version: Int = 1,
    val contacts: List<ObservedContact> = emptyList(),
    val blocked: List<String> = emptyList(),
)

data class ContactSignal(val events: List<Int>, val type: ContactType, val relation: ContactRelation)

enum class ContactDrop {
    
    OverLimit,
    
    Malformed,
    
    UnknownId,
    
    NoIds,
    
    Off,
    
    NoIdentity,
    
    Blocked,
}

class ContactPool(data: ContactPoolData = ContactPoolData()) {
    private val contacts = LinkedHashMap<String, ObservedContact>().apply { data.contacts.forEach { put(it.id, it) } }
    private val blocked = LinkedHashSet(data.blocked)

    fun data(): ContactPoolData = ContactPoolData(contacts = contacts.values.toList(), blocked = blocked.toList())

    fun all(): List<ObservedContact> = contacts.values.toList()

    operator fun get(id: String): ObservedContact? = contacts[id]

    val blockedCount: Int get() = blocked.size

    data class Applied(val accepted: Int, val dropped: Map<ContactDrop, Int>, val changed: Boolean)

    
    fun apply(
        events: List<LearnEvent>,
        signals: List<ContactSignal>,
        topicsByEvent: Map<Int, Set<String>>,
        nowMs: Long,
        zone: ZoneId,
        allowSensitive: Boolean = false,
        strategy: ContactIdStrategy = LearnTuning.CONTACT_ID,
    ): Applied {
        val ids = events.map { if (it.titleIsSpeaker) null else ContactIdentity.of(it.packageName, it.key, it.title, strategy) }
        var carried = false
        if (strategy != ContactIdStrategy.KeyAndTitle) events.forEachIndexed { i, e ->
            val now = ids[i]?.id ?: return@forEachIndexed
            if (now in blocked) return@forEachIndexed
            if (now in contacts) return@forEachIndexed
            val before = ContactIdentity.of(e.packageName, e.key, e.title, ContactIdStrategy.KeyAndTitle)?.id
            if (before != null && before in blocked) { blocked.remove(before); block(now); carried = true }
        }
        fun nameOf(id: String): String? = events.indices.filter { ids[it]?.id == id }.sortedBy { events[it].postedAtMs }
            .mapNotNull { ids[it]?.name }.lastOrNull()
        val dropped = LinkedHashMap<ContactDrop, Int>()
        fun drop(d: ContactDrop) { dropped[d] = (dropped[d] ?: 0) + 1 }
        class Cite {
            val cited = LinkedHashSet<Int>()
            val types = LinkedHashSet<ContactType>()
            val relations = LinkedHashSet<ContactRelation>()
        }
        val cites = LinkedHashMap<String, Cite>()
        var accepted = 0
        for (s in signals) {
            val cited = s.events.distinct().filter { it in events.indices }
            val relation = if (!allowSensitive && s.relation == ContactRelation.Partner) ContactRelation.Unknown else s.relation
            var used = false
            for ((id, idx) in cited.groupBy { ids[it]?.id }) {
                if (id == null) { drop(ContactDrop.NoIdentity); continue }
                if (id in blocked) { drop(ContactDrop.Blocked); continue }
                if (id !in contacts && nameOf(id) == null) { drop(ContactDrop.NoIdentity); continue }
                val c = cites.getOrPut(id) { Cite() }
                c.cited += idx
                c.types += knownType(idx.map { events[it].group }) ?: s.type
                c.relations += relation
                used = true
            }
            if (used) accepted++
        }
        var changed = false
        for ((id, cite) in cites) {
            val name = nameOf(id)
            val first = cite.cited.minOf { events[it].postedAtMs }.coerceAtMost(nowMs)
            val seen = cite.cited.maxOf { events[it].postedAtMs }.coerceAtMost(nowMs)
            val day = listOf(TopicPool.dayOf(seen, zone))
            val c = contacts[id] ?: ObservedContact(id, events[cite.cited.first()].packageName, name!!, firstSeenMs = first, lastSeenMs = seen)
            contacts[id] = c.copy(
                name = name ?: c.name,
                firstSeenMs = minOf(c.firstSeenMs, first),
                lastSeenMs = maxOf(c.lastSeenMs, seen),
                days = addDays(c.days, day),
                typeVotes = cite.types.fold(c.typeVotes) { votes, type -> vote(votes, type, day) },
                relationVotes = cite.relations.fold(c.relationVotes) { votes, relation -> vote(votes, relation, day) },
            )
            changed = true
        }
        for ((i, topicIds) in topicsByEvent) {
            val id = ids.getOrNull(i)?.id ?: continue
            val c = contacts[id] ?: continue
            val next = (c.topics - topicIds + topicIds).takeLast(LearnTuning.CONTACT_TOPICS)
            if (next != c.topics) { contacts[id] = c.copy(topics = next); changed = true }
        }
        return Applied(accepted, dropped, changed || carried)
    }

    
    fun maintain(nowMs: Long, liveTopics: Set<String>?): Boolean {
        var changed = liveTopics != null && forgetTopicsWhere { it !in liveTopics }
        val auto = contacts.values.filter { it.userRelation == null }
        auto.filter { it.retention(nowMs) < LearnTuning.FORGET_BELOW }.forEach { contacts.remove(it.id); changed = true }
        if (contacts.size > LearnTuning.CONTACT_CAP) {
            contacts.values.filter { it.userRelation == null }.sortedBy { it.score(nowMs) }
                .take(contacts.size - LearnTuning.CONTACT_CAP).forEach { contacts.remove(it.id); changed = true }
        }
        return changed
    }

    
    fun remapTopic(from: String, into: String): Boolean {
        var changed = false
        for (c in contacts.values.toList()) {
            if (from !in c.topics) continue
            contacts[c.id] = c.copy(topics = c.topics.map { if (it == from) into else it }.distinct())
            changed = true
        }
        return changed
    }

    
    fun forgetTopics(ids: Set<String>): Boolean = ids.isNotEmpty() && forgetTopicsWhere { it in ids }

    private fun forgetTopicsWhere(gone: (String) -> Boolean): Boolean {
        var changed = false
        for (c in contacts.values.toList()) {
            if (c.topics.none(gone)) continue
            contacts[c.id] = c.copy(topics = c.topics.filterNot(gone))
            changed = true
        }
        return changed
    }

    
    fun setRelation(id: String, relation: ContactRelation?): Boolean {
        val c = contacts[id] ?: return false
        if (c.userRelation == relation) return false
        contacts[id] = c.copy(userRelation = relation)
        return true
    }

    
    fun delete(id: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Boolean {
        val c = contacts.remove(id) ?: return false
        block(id)
        if (fromAnOlderStrategy(id)) ContactIdentity.ofStored(c.packageName, c.name, strategy)?.let(::block)
        return true
    }

    
    fun forget(id: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Boolean {
        if (delete(id, strategy)) return true
        if (id in blocked) return false
        block(id)
        return true
    }

    private fun block(id: String) {
        blocked.remove(id)
        blocked += id
        while (blocked.size > LearnTuning.CONTACT_BLOCKED_CAP) blocked.remove(blocked.first())
    }

    
    fun adoptIdentities(strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Boolean {
        if (strategy != ContactIdStrategy.Title || contacts.keys.none(::fromAnOlderStrategy)) return false
        val out = LinkedHashMap<String, ObservedContact>()
        for (c in contacts.values) {
            val id = if (fromAnOlderStrategy(c.id)) ContactIdentity.ofStored(c.packageName, c.name, strategy) ?: c.id else c.id
            if (id in blocked) continue
            val moved = if (id == c.id) c else c.copy(id = id)
            out[id] = out[id]?.let { merge(it, moved) } ?: moved
        }
        contacts.clear()
        contacts.putAll(out)
        return true
    }

    
    fun allowAgain(): Boolean {
        if (blocked.isEmpty()) return false
        blocked.clear()
        return true
    }

    
    fun clear(): Boolean {
        if (contacts.isEmpty()) return false
        contacts.clear()
        return true
    }

    
    fun clearApp(packageName: String): Boolean = contacts.values.removeAll { it.packageName == packageName }

    
    fun deleteSensitive(): Boolean {
        var changed = false
        for (c in contacts.values.toList()) {
            if (ContactRelation.Partner !in c.relationVotes) continue
            contacts[c.id] = c.copy(relationVotes = c.relationVotes - ContactRelation.Partner)
            changed = true
        }
        return changed
    }

    companion object {
        
        private fun knownType(groups: List<Boolean?>): ContactType? = when {
            groups.isEmpty() || groups.any { it == null } -> null
            groups.all { it == true } -> ContactType.Group
            groups.none { it == true } -> ContactType.Person
            else -> null
        }

        private fun fromAnOlderStrategy(id: String): Boolean {
            val prefix = ContactIdStrategy.KeyAndTitle.prefix
            return id.length == prefix.length + NoticeDedup.ID_HEX && id.startsWith(prefix) &&
                id.drop(prefix.length).all { it in '0'..'9' || it in 'a'..'f' }
        }

        
        private fun merge(a: ObservedContact, b: ObservedContact): ObservedContact {
            val (older, newer) = if (b.lastSeenMs >= a.lastSeenMs) a to b else b to a
            fun <K> votes(x: Map<K, List<Long>>, y: Map<K, List<Long>>): Map<K, List<Long>> =
                (x.keys + y.keys).associateWith { addDays(x[it].orEmpty(), y[it].orEmpty()) }
            return a.copy(
                name = newer.name,
                firstSeenMs = minOf(a.firstSeenMs, b.firstSeenMs),
                lastSeenMs = maxOf(a.lastSeenMs, b.lastSeenMs),
                typeVotes = votes(a.typeVotes, b.typeVotes),
                relationVotes = votes(a.relationVotes, b.relationVotes),
                days = addDays(a.days, b.days),
                topics = (older.topics - newer.topics.toSet() + newer.topics).distinct().takeLast(LearnTuning.CONTACT_TOPICS),
                userRelation = newer.userRelation ?: older.userRelation,
            )
        }

        private fun addDays(old: List<Long>, days: List<Long>): List<Long> =
            (old + days).toSortedSet().toList().takeLast(LearnTuning.CONTACT_DAYS)

        
        private fun <T> vote(votes: Map<T, List<Long>>, value: T, days: List<Long>): Map<T, List<Long>> {
            val out = LinkedHashMap(votes)
            out[value] = addDays(votes[value].orEmpty(), days)
            return out
        }
    }
}
