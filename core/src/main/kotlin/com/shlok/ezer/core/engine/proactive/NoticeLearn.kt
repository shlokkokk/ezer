package com.shlok.ezer.core.engine.proactive

import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.engine.model.ModelJson.field
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Why something the model said about a topic was not used. */
enum class LearnDrop {
    OverLimit, Malformed, UnknownId, NoIds, UnknownTopic, BadKind, BadLabel, Sensitive, SensitiveOff, NotApplied, Blocked,
}

sealed interface LearnResult {
    data class Learned(
        val signals: List<LearnSignal>,
        val dropped: Map<LearnDrop, Int>,
        val contacts: List<ContactSignal> = emptyList(),
        val contactDropped: Map<ContactDrop, Int> = emptyMap(),
    ) : LearnResult

    data class Failed(val unreachable: Boolean = false, val unreadable: Boolean = false) : LearnResult
    data object BudgetExhausted : LearnResult
}

data class ExistingTopic(val id: String, val kind: TopicKind, val label: String)

/** Has the model find topics and contacts in a batch of notifications of one app. */
class NoticeLearn(
    private val model: ChatModel,
    private val language: String,
    private val sensitiveAllowed: Boolean = false,
    private val contactsAllowed: Boolean = false,
    private val timeoutMs: Long = LearnTuning.TIMEOUT_MS,
) {
    suspend fun learn(packageName: String, events: List<LearnEvent>, existing: List<ExistingTopic>): LearnResult {
        require(events.size in 1..LearnTuning.BATCH_MAX) { "batch size ${events.size}" }
        require(events.all { it.packageName == packageName }) { "one app per batch" }
        val shown = existing.take(LearnTuning.EXISTING_MAX)
        val input = buildInput(packageName, events, shown, language, sensitiveAllowed, contactsAllowed)
        return when (val asked = model.askOnce(PROMPT, input, timeoutMs)) {
            is Asked.Answer -> parse(asked.text, events.size, shown.map(ExistingTopic::id), sensitiveAllowed, contactsAllowed)
                ?: LearnResult.Failed(unreadable = true)
            Asked.BudgetExhausted -> LearnResult.BudgetExhausted
            is Asked.Failed -> LearnResult.Failed(asked.unreachable)
        }
    }

    companion object {
        const val PROMPT = "notice_learn"
        private const val EVENT = "n"
        private const val TOPIC = "t"

        fun eventId(index: Int): String = CitedLines.id(EVENT, index)

        fun topicRef(index: Int): String = CitedLines.id(TOPIC, index)

        fun buildInput(
            packageName: String, events: List<LearnEvent>, existing: List<ExistingTopic>, language: String,
            sensitiveAllowed: Boolean = false, contactsAllowed: Boolean = false,
        ): String {
            val head = listOf(
                "Language for labels: $language",
                "App package: $packageName",
                "Sensitive topics: ${if (sensitiveAllowed) "allowed" else "not allowed"}",
                "Contacts: ${if (contactsAllowed) "on" else "off"}",
            ).joinToString("\n")
            val topics = if (existing.isEmpty()) "Existing topics: none" else existing.withIndex().joinToString(
                "\n", prefix = "Existing topics (cite one of these ids when it is about the same subject):\n",
            ) { (i, t) -> "[${topicRef(i)}] kind: ${t.kind.wire}, label: ${quoted(NoticeFilter.clean(t.label, LearnTuning.LABEL_MAX))}" }
            val blocks = events.mapIndexed { i, e ->
                listOfNotNull(
                    "[${eventId(i)}] user action: ${e.outcome.name.lowercase(Locale.ROOT)}",
                    chatLine(e.group),
                    quotedLine("title", NoticeFilter.clean(e.title, LearnTuning.TITLE_MAX)),
                    quotedLine("text", NoticeFilter.clean(e.text, LearnTuning.TEXT_MAX)),
                ).joinToString("\n")
            }
            return (listOf(head, topics, "Notifications (oldest first):") + blocks).joinToString("\n\n")
        }

        /** Stops the reading of one item. */
        private class Drop(val why: Enum<*>) : Exception(null, null, false, false)

        /** Reads each item with [read]; what cannot be used is counted by its reason. */
        private inline fun <T, reified D : Enum<D>> each(items: List<JsonElement>, max: Int, tooMany: D, notAnObject: D, read: (JsonObject) -> T): Pair<List<T>, Map<D, Int>> {
            val good = ArrayList<T>()
            val dropped = LinkedHashMap<D, Int>()
            for ((i, item) in items.withIndex()) {
                try {
                    if (i >= max) throw Drop(tooMany)
                    good += read(item as? JsonObject ?: throw Drop(notAnObject))
                } catch (d: Drop) {
                    dropped.merge(d.why as D, 1, Int::plus)
                }
            }
            return good to dropped
        }

        /** Null when there is no list to read. */
        fun parse(
            raw: String, eventCount: Int, topicIds: List<String>, sensitiveAllowed: Boolean = false, contactsAllowed: Boolean = false,
        ): LearnResult.Learned? {
            val (topicItems, contactItems) = itemsOf(raw) ?: return null
            val all = topicItems + contactItems
            if (all.isNotEmpty() && all.none { it is JsonObject }) return null
            val (signals, dropped) = each(topicItems, LearnTuning.SIGNALS_MAX, LearnDrop.OverLimit, LearnDrop.Malformed) {
                topic(it, eventCount, topicIds, sensitiveAllowed)
            }
            if (!contactsAllowed) {
                return LearnResult.Learned(signals, dropped, contactDropped = if (contactItems.isEmpty()) emptyMap() else mapOf(ContactDrop.Off to contactItems.size))
            }
            val (contacts, contactDropped) = each(contactItems, LearnTuning.CONTACTS_MAX, ContactDrop.OverLimit, ContactDrop.Malformed) {
                contact(it, eventCount, sensitiveAllowed)
            }
            return LearnResult.Learned(signals, dropped, contacts, contactDropped)
        }

        private fun topic(o: JsonObject, eventCount: Int, topicIds: List<String>, sensitiveAllowed: Boolean): LearnSignal {
            if (o.has("type") || o.has("relation")) throw Drop(LearnDrop.Malformed)
            val events = events(o, eventCount) ?: throw Drop(LearnDrop.UnknownId)
            if (events.isEmpty()) throw Drop(LearnDrop.NoIds)
            if (o.has("topic") == o.has("new")) throw Drop(LearnDrop.Malformed)
            if (o.has("topic")) {
                val ref = o.string("topic")?.trim()
                val i = topicIds.indices.find { topicRef(it) == ref } ?: throw Drop(LearnDrop.UnknownTopic)
                return LearnSignal(events, topicId = topicIds[i])
            }
            val new = o.field("new") as? JsonObject ?: throw Drop(LearnDrop.Malformed)
            val kind = TopicKind.ofWire(new.word("kind")) ?: throw Drop(LearnDrop.BadKind)
            // Said in either place it counts.
            val flags = listOf(new, o).map { flag(it.field("sensitive")) ?: throw Drop(LearnDrop.Malformed) }
            val sensitive = true in flags
            if (sensitive && !sensitiveAllowed) throw Drop(LearnDrop.SensitiveOff)
            return when (val label = checkLabel(new.string("label").orEmpty())) {
                is LabelCheck.Ok -> LearnSignal(events, newKind = kind, newLabel = label.label, sensitive = sensitive)
                is LabelCheck.Bad -> throw Drop(label.why)
            }
        }

        private fun contact(o: JsonObject, eventCount: Int, sensitiveAllowed: Boolean): ContactSignal {
            val events = events(o, eventCount) ?: throw Drop(ContactDrop.UnknownId)
            if (events.isEmpty()) throw Drop(ContactDrop.NoIds)
            val type = ContactType.ofWire(o.word("type")) ?: throw Drop(ContactDrop.Malformed)
            val relation = ContactRelation.ofWire(o.word("relation")) ?: ContactRelation.Unknown
            return ContactSignal(events, type, if (relation == ContactRelation.Partner && !sensitiveAllowed) ContactRelation.Unknown else relation)
        }

        sealed interface LabelCheck {
            data class Ok(val label: String) : LabelCheck
            data class Bad(val why: LearnDrop) : LabelCheck
        }

        /** The whole label is searched for secrets before it is cut, or the cut could hide one. */
        fun checkLabel(raw: String): LabelCheck {
            val full = NoticeFilter.clean(raw, 1_000)
            if (LearnText.sensitive(full)) return LabelCheck.Bad(LearnDrop.Sensitive)
            val label = NoticeFilter.cap(full, LearnTuning.LABEL_MAX).trim()
            return if (label.isEmpty()) LabelCheck.Bad(LearnDrop.BadLabel) else LabelCheck.Ok(label)
        }

        /** The events an item is about. Null when it names one that was not shown. */
        private fun events(o: JsonObject, count: Int): List<Int>? {
            val named = (o.field("ids") as? JsonArray).orEmpty().map { id ->
                val word = (id as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content?.trim()
                (0 until count).find { eventId(it) == word }
            }
            return if (null in named) null else named.filterNotNull().distinct()
        }

        private fun JsonObject.has(name: String): Boolean = field(name).let { it != null && it !is JsonNull }

        private fun JsonObject.string(name: String): String? = (field(name) as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content

        private fun JsonObject.word(name: String): String? = string(name)?.trim()?.lowercase(Locale.ROOT)

        /** Models write true and "true". Null for anything else, because a private topic must not slip through as a normal one. */
        private fun flag(e: JsonElement?): Boolean? = when (e) {
            null, JsonNull -> false
            is JsonPrimitive -> e.content.trim().lowercase(Locale.ROOT).toBooleanStrictOrNull()
            else -> null
        }

        private fun aboutTopic(e: JsonElement) = e is JsonObject && (e.has("topic") || e.has("new"))

        private fun aboutContact(e: JsonElement) = e is JsonObject && !aboutTopic(e) && (e.has("type") || e.has("relation"))

        /** The two lists of an answer. Models mix them up, or write only one, so each item goes by what it looks like. */
        private fun itemsOf(raw: String): Pair<List<JsonElement>, List<JsonElement>>? {
            if (raw.length > ReplyJson.MAX_CHARS) return null
            val answer = (ReplyJson.ending(ReplyJson.normalise(raw)) as? ReplyJson.Ending.Value)?.element
            val topics: List<JsonElement>?
            val contacts: List<JsonElement>?
            when (answer) {
                is JsonArray -> { topics = answer; contacts = null }
                is JsonObject -> { topics = answer.field("signals") as? JsonArray; contacts = answer.field("contacts") as? JsonArray }
                else -> return null
            }
            if (topics == null && contacts == null) return null
            val (strayContacts, ownTopics) = topics.orEmpty().partition(::aboutContact)
            val (strayTopics, ownContacts) = contacts.orEmpty().partition(::aboutTopic)
            return ownTopics + strayTopics to ownContacts + strayContacts
        }
    }
}
