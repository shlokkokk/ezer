package com.shlok.ezer.core.engine.proactive

import java.time.ZoneId
import kotlin.math.exp
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class ContactType(val wire: String) {
    @SerialName("person") Person("person"),
    @SerialName("group") Group("group");

    companion object {
        fun ofWire(s: String?): ContactType? = entries.find { it.wire == s }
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
        fun ofWire(s: String?): ContactRelation? = entries.find { it.wire == s }
    }
}

/**
 * Someone, or a group, that writes to the user in one app. The model votes on what they are, at most once a day for each answer; [userRelation]
 * is what the user said and always wins.
 */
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
    /** One vote is enough: a partner is private even while the votes are not settled. */
    val sensitive: Boolean get() = userRelation == ContactRelation.Partner || ContactRelation.Partner in relationVotes

    /** The answer with the most days, and of two equal ones the latest. */
    val type: ContactType
        get() = typeVotes.maxWithOrNull(compareBy({ (_, on) -> on.size }, { (_, on) -> on.lastOrNull() ?: Long.MIN_VALUE }))?.key
            ?: ContactType.Person

    /** Counts only once it was said on enough days and more often than everything else together, "unknown" included. */
    val relation: ContactRelation
        get() {
            if (userRelation != null) return userRelation
            val (answer, on) = relationVotes.maxByOrNull { (_, on) -> on.size } ?: return ContactRelation.Unknown
            val others = relationVotes.values.sumOf(List<Long>::size) - on.size
            return if (on.size >= LearnTuning.RELATION_MIN_DAYS && on.size > others) answer else ContactRelation.Unknown
        }

    val userSet: Boolean get() = userRelation != null
    val established: Boolean get() = days.size >= LearnTuning.CONTACT_ESTABLISHED_DAYS
    val strength: Double get() = days.size.toDouble()

    fun retention(nowMs: Long): Double {
        val quietDays = maxOf(0L, nowMs - lastSeenMs).toDouble() / LearnTuning.DAY_MS
        return exp(-quietDays / (LearnTuning.STABILITY_DAYS * (1 + strength)))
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

/** Why something the model said about a contact was not used. */
enum class ContactDrop { OverLimit, Malformed, UnknownId, NoIds, Off, NoIdentity, Blocked }

/** The contacts Ezer has seen in notifications. Not safe for several threads; the caller keeps it on one. */
class ContactPool(data: ContactPoolData = ContactPoolData()) {
    private val contacts = data.contacts.associateByTo(LinkedHashMap()) { it.id }
    private val blocked = data.blocked.toCollection(LinkedHashSet())

    fun data(): ContactPoolData = ContactPoolData(contacts = contacts.values.toList(), blocked = blocked.toList())

    fun all(): List<ObservedContact> = contacts.values.toList()

    operator fun get(id: String): ObservedContact? = contacts[id]

    val blockedCount: Int get() = blocked.size

    data class Applied(val accepted: Int, val dropped: Map<ContactDrop, Int>, val changed: Boolean)

    /** What one batch says about one contact, before it is counted. */
    private class Said {
        val events = LinkedHashSet<Int>()
        val types = LinkedHashSet<ContactType>()
        val relations = LinkedHashSet<ContactRelation>()
    }

    /** Takes in what the model found in one batch. [topicsByEvent] links the contacts to the topics of their messages. */
    fun apply(
        events: List<LearnEvent>, signals: List<ContactSignal>, topicsByEvent: Map<Int, Set<String>>, nowMs: Long, zone: ZoneId,
        allowSensitive: Boolean = false, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID,
    ): Applied {
        // A title that names whoever is speaking in a group is not the contact.
        val who = events.map { if (it.titleIsSpeaker) null else ContactIdentity.of(it.packageName, it.key, it.title, strategy) }
        var changed = strategy != ContactIdStrategy.KeyAndTitle && carryBlocks(events, who)
        val dropped = LinkedHashMap<ContactDrop, Int>()
        val names = HashMap<String, String>()
        for (i in events.indices.sortedBy { events[it].postedAtMs }) who[i]?.let { w -> w.name?.let { names[w.id] = it } }

        val said = LinkedHashMap<String, Said>()
        val accepted = signals.count { signal ->
            val private = signal.relation == ContactRelation.Partner && !allowSensitive
            val byContact = signal.events.distinct().filter(events.indices::contains).groupBy { who[it]?.id }
            byContact.count { (id, about) ->
                val reason = when (id) {
                    null -> ContactDrop.NoIdentity
                    in blocked -> ContactDrop.Blocked
                    else -> if (id in contacts || id in names) null else ContactDrop.NoIdentity
                }
                if (id == null || reason != null) {
                    dropped.merge(reason ?: ContactDrop.NoIdentity, 1, Int::plus)
                    return@count false
                }
                val s = said.getOrPut(id, ::Said)
                s.events += about
                s.types += typeFrom(about.map { events[it].group }) ?: signal.type
                s.relations += if (private) ContactRelation.Unknown else signal.relation
                true
            } > 0
        }

        for ((id, s) in said) {
            val times = s.events.map { minOf(nowMs, events[it].postedAtMs) }
            val first = times.min()
            val last = times.max()
            val day = TopicPool.dayOf(last, zone)
            val before = contacts[id]
                ?: ObservedContact(id, events[s.events.first()].packageName, names.getValue(id), firstSeenMs = first, lastSeenMs = last)
            contacts[id] = before.copy(
                name = names[id] ?: before.name,
                firstSeenMs = minOf(before.firstSeenMs, first),
                lastSeenMs = maxOf(before.lastSeenMs, last),
                typeVotes = before.typeVotes.voted(s.types, day),
                relationVotes = before.relationVotes.voted(s.relations, day),
                days = before.days.with(listOf(day)),
            )
            changed = true
        }
        for ((i, topics) in topicsByEvent) {
            val contact = contacts[who.getOrNull(i)?.id] ?: continue
            val linked = (contact.topics - topics + topics).takeLast(LearnTuning.CONTACT_TOPICS)
            if (linked == contact.topics) continue
            contacts[contact.id] = contact.copy(topics = linked)
            changed = true
        }
        return Applied(accepted, dropped, changed)
    }

    /** A contact the user removed under the first rule stays removed under this one. */
    private fun carryBlocks(events: List<LearnEvent>, who: List<ContactIdentity.Identity?>): Boolean {
        var carried = false
        for ((i, e) in events.withIndex()) {
            val id = who[i]?.id ?: continue
            if (id in blocked || id in contacts) continue
            val first = ContactIdentity.of(e.packageName, e.key, e.title, ContactIdStrategy.KeyAndTitle)?.id
            if (first == null || !blocked.remove(first)) continue
            block(id)
            carried = true
        }
        return carried
    }

    /** Lets go of faded contacts and of topics that are gone. [liveTopics] null: the topics are not known now. */
    fun maintain(nowMs: Long, liveTopics: Set<String>?): Boolean {
        var changed = liveTopics != null && dropTopics { it !in liveTopics }
        fun letGo(which: List<ObservedContact>) { if (contacts.keys.removeAll(which.mapTo(HashSet(), ObservedContact::id))) changed = true }
        letGo(contacts.values.filter { !it.userSet && it.retention(nowMs) < LearnTuning.FORGET_BELOW })
        val over = contacts.size - LearnTuning.CONTACT_CAP
        if (over > 0) letGo(contacts.values.filterNot(ObservedContact::userSet).sortedBy { it.score(nowMs) }.take(over))
        return changed
    }

    fun remapTopic(from: String, into: String): Boolean =
        edit { c -> c.takeIf { from in it.topics }?.let { it.copy(topics = it.topics.map { t -> if (t == from) into else t }.distinct()) } }

    fun forgetTopics(ids: Set<String>): Boolean = dropTopics(ids::contains)

    private fun dropTopics(gone: (String) -> Boolean): Boolean =
        edit { c -> c.takeIf { it.topics.any(gone) }?.let { it.copy(topics = it.topics.filterNot(gone)) } }

    /** What the user says about a contact; null goes back to what Ezer thinks. */
    fun setRelation(id: String, relation: ContactRelation?): Boolean {
        val contact = contacts[id]?.takeIf { it.userRelation != relation } ?: return false
        contacts[id] = contact.copy(userRelation = relation)
        return true
    }

    /** Removes a contact for good. */
    fun delete(id: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Boolean {
        val contact = contacts.remove(id) ?: return false
        block(id)
        if (madeByFirstRule(id)) ContactIdentity.ofStored(contact.packageName, contact.name, strategy)?.let(::block)
        return true
    }

    /** The same for a contact that may have faded away since the user saw it on the page. */
    fun forget(id: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Boolean {
        if (id !in contacts && id in blocked) return false
        if (!delete(id, strategy)) block(id)
        return true
    }

    private fun block(id: String) {
        blocked -= id
        blocked += id
        blocked.dropOldest(LearnTuning.CONTACT_BLOCKED_CAP)
    }

    /** Moves contacts saved under the first rule to the current one. Two that turn out to be the same become one. */
    fun adoptIdentities(strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Boolean {
        if (strategy != ContactIdStrategy.Title || contacts.keys.none(::madeByFirstRule)) return false
        val moved = contacts.values.map { c ->
            if (madeByFirstRule(c.id)) c.copy(id = ContactIdentity.ofStored(c.packageName, c.name, strategy) ?: c.id) else c
        }
        contacts.clear()
        for (c in moved) if (c.id !in blocked) contacts.merge(c.id, c, ::joined)
        return true
    }

    /** Contacts removed earlier may be learned again. */
    fun allowAgain(): Boolean = blocked.isNotEmpty().also { blocked.clear() }

    /** Forgets every contact. What the user removed stays blocked. */
    fun clear(): Boolean = contacts.isNotEmpty().also { contacts.clear() }

    fun clearApp(packageName: String): Boolean = contacts.values.removeAll { it.packageName == packageName }

    /** Takes back what Ezer thinks about a partner. What the user said themselves stays. */
    fun deleteSensitive(): Boolean =
        edit { c -> c.takeIf { ContactRelation.Partner in it.relationVotes }?.let { it.copy(relationVotes = it.relationVotes - ContactRelation.Partner) } }

    private inline fun edit(change: (ObservedContact) -> ObservedContact?): Boolean {
        var changed = false
        for (entry in contacts.entries) change(entry.value)?.let { entry.setValue(it); changed = true }
        return changed
    }

    private companion object {
        /** The app itself says whether it is a group, if it says so for all messages and always the same. */
        fun typeFrom(groups: List<Boolean?>): ContactType? = when (groups.distinct().singleOrNull()) {
            true -> ContactType.Group
            false -> ContactType.Person
            null -> null
        }

        private val FIRST_RULE = Regex(ContactIdStrategy.KeyAndTitle.prefix + "[0-9a-f]{16}")

        fun madeByFirstRule(id: String): Boolean = FIRST_RULE.matches(id)

        fun List<Long>.with(days: List<Long>): List<Long> = (this + days).distinct().sorted().takeLast(LearnTuning.CONTACT_DAYS)

        fun <T> Map<T, List<Long>>.voted(answers: Set<T>, day: Long): Map<T, List<Long>> =
            this + answers.associateWith { this[it].orEmpty().with(listOf(day)) }

        fun <T> Map<T, List<Long>>.and(other: Map<T, List<Long>>): Map<T, List<Long>> =
            (keys + other.keys).associateWith { this[it].orEmpty().with(other[it].orEmpty()) }

        fun joined(a: ObservedContact, b: ObservedContact): ObservedContact {
            val (older, newer) = if (a.lastSeenMs > b.lastSeenMs) b to a else a to b
            return a.copy(
                name = newer.name,
                firstSeenMs = minOf(a.firstSeenMs, b.firstSeenMs),
                lastSeenMs = newer.lastSeenMs,
                typeVotes = a.typeVotes.and(b.typeVotes),
                relationVotes = a.relationVotes.and(b.relationVotes),
                days = a.days.with(b.days),
                topics = (older.topics - newer.topics.toSet() + newer.topics).distinct().takeLast(LearnTuning.CONTACT_TOPICS),
                userRelation = newer.userRelation ?: older.userRelation,
            )
        }
    }
}
