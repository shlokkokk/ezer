package com.shlok.ezer.core.engine.proactive

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.screen.observation.Untrusted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive

enum class LearnDrop {
    OverLimit,
    Malformed,
    UnknownId,
    NoIds,
    UnknownTopic,
    BadKind,
    BadLabel,
    Sensitive,
    SensitiveOff,
    NotApplied,
    Blocked,
}

sealed interface LearnResult {
    data class Learned(
        val signals: List<LearnSignal>,
        val dropped: Map<LearnDrop, Int> = emptyMap(),
        val contacts: List<ContactSignal> = emptyList(),
        val contactDropped: Map<ContactDrop, Int> = emptyMap(),
    ) : LearnResult

    data class Failed(
        val unreachable: Boolean = false,
        val unreadable: Boolean = false,
    ) : LearnResult

    data object BudgetExhausted : LearnResult
}

data class ExistingTopic(
    val id: String,
    val kind: TopicKind,
    val label: String,
)

class NoticeLearn(
    private val model: ChatModel,
    private val language: String,
    private val sensitiveAllowed: Boolean = false,
    private val contactsAllowed: Boolean = false,
    private val timeoutMs: Long = LearnTuning.TIMEOUT_MS,
) {
    suspend fun learn(
        packageName: String,
        events: List<LearnEvent>,
        existing: List<ExistingTopic>,
    ): LearnResult {
        if (events.isEmpty()) return LearnResult.Learned(emptyList())
        val system = Prompts.role(PROMPT)
        val input = buildInput(packageName, events, existing, language, sensitiveAllowed, contactsAllowed)
        val topicIds = existing.take(LearnTuning.EXISTING_MAX).map { it.id }

        val reply = try {
            withTimeoutOrNull(timeoutMs) {
                model.complete(system, listOf(Message(Role.User, listOf(Part.Text(input)), Author.Ezer)), emptyList())
            } ?: return LearnResult.Failed()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            return LearnResult.Failed()
        } catch (e: ModelError.ProactiveBudgetExceeded) {
            return LearnResult.BudgetExhausted
        } catch (e: ModelError.Network) {
            return LearnResult.Failed(unreachable = true)
        } catch (e: ModelError.Proxy) {
            return LearnResult.Failed(unreachable = true)
        } catch (_: Exception) {
            return LearnResult.Failed()
        }

        val replyText = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        val parsed = parse(replyText, events.size, topicIds, sensitiveAllowed, contactsAllowed)
            ?: return LearnResult.Failed(unreadable = true)
        return parsed
    }

    companion object {
        const val PROMPT = "notice_learn"
        private val TAG = Regex("</?untrusted", RegexOption.IGNORE_CASE)

        fun eventId(index: Int): String = "e${index + 1}"
        fun topicRef(index: Int): String = "t${index + 1}"

        private fun neutralize(s: String): String = TAG.replace(s) { m ->
            if (m.value.startsWith("</")) "&lt;/untrusted" else "&lt;untrusted"
        }

        sealed interface LabelCheck {
            data class Ok(val label: String) : LabelCheck
            data class Bad(val why: LearnDrop) : LabelCheck
        }

        fun checkLabel(raw: String): LabelCheck {
            val cleaned = NoticeFilter.clean(raw, LearnTuning.LABEL_MAX)
            if (cleaned.isEmpty()) return LabelCheck.Bad(LearnDrop.BadLabel)
            if (LearnText.sensitive(cleaned)) return LabelCheck.Bad(LearnDrop.Sensitive)
            return LabelCheck.Ok(cleaned)
        }

        fun buildInput(
            packageName: String,
            events: List<LearnEvent>,
            existing: List<ExistingTopic>,
            language: String,
            sensitiveAllowed: Boolean = false,
            contactsAllowed: Boolean = false,
        ): String {
            val sb = StringBuilder()
            sb.append("App: ").append(NoticeFilter.appName(packageName))
            sb.append("\nLanguage: ").append(language)
            sb.append("\nSensitive topics allowed: ").append(sensitiveAllowed)
            sb.append("\nContacts allowed: ").append(contactsAllowed)

            val cappedTopics = existing.take(LearnTuning.EXISTING_MAX)
            if (cappedTopics.isNotEmpty()) {
                sb.append("\nExisting topics:")
                cappedTopics.forEachIndexed { idx, t ->
                    sb.append("\n- ").append(topicRef(idx))
                        .append(" [").append(t.kind.wire).append("] ")
                        .append(neutralize(t.label))
                }
            }

            sb.append("\nEvents:")
            events.forEachIndexed { idx, e ->
                val body = buildString {
                    append(eventId(idx))
                    append(" outcome=").append(e.outcome.name.lowercase())
                    if (e.title.isNotBlank()) append(" title=").append(neutralize(e.title))
                    if (e.text.isNotBlank()) append("\n").append(neutralize(e.text))
                }
                sb.append('\n').append(Untrusted.wrap(body))
            }
            return sb.toString()
        }

        fun parse(
            raw: String,
            eventCount: Int,
            topicIds: List<String>,
            sensitiveAllowed: Boolean = false,
            contactsAllowed: Boolean = false,
        ): LearnResult.Learned? {
            val ending = ReplyJson.ending(raw)
            val element = (ending as? ReplyJson.Ending.Value)?.element ?: return null
            val signalArr: JsonArray
            val contactArr: JsonArray?
            when (element) {
                is JsonArray -> {
                    signalArr = element
                    contactArr = null
                }
                is JsonObject -> {
                    signalArr = element["signals"] as? JsonArray ?: return null
                    contactArr = element["contacts"] as? JsonArray
                }
                else -> return null
            }

            val validEvents = (0 until eventCount).associateBy { eventId(it) }
            val validTopics = topicIds.indices.associate { topicRef(it) to topicIds[it] }

            val signals = ArrayList<LearnSignal>()
            val dropped = LinkedHashMap<LearnDrop, Int>()
            fun dropSig(why: LearnDrop) {
                dropped[why] = (dropped[why] ?: 0) + 1
            }

            for (el in signalArr) {
                if (signals.size >= LearnTuning.SIGNALS_MAX) {
                    dropSig(LearnDrop.OverLimit)
                    continue
                }
                val obj = el as? JsonObject ?: run { dropSig(LearnDrop.Malformed); continue }
                if ("type" in obj || "relation" in obj) {
                    dropSig(LearnDrop.Malformed)
                    continue
                }
                val evIds = parseEventIds(obj["events"] as? JsonArray, validEvents)
                if (evIds == null) {
                    dropSig(LearnDrop.NoIds)
                    continue
                }
                if (evIds.isEmpty()) {
                    dropSig(LearnDrop.UnknownId)
                    continue
                }
                val isSensitive = (obj["sensitive"] as? JsonPrimitive)?.booleanOrNull == true
                if (isSensitive && !sensitiveAllowed) {
                    dropSig(LearnDrop.SensitiveOff)
                    continue
                }
                val topicRefRaw = (obj["topic"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (topicRefRaw != null) {
                    val realId = validTopics[topicRefRaw] ?: run { dropSig(LearnDrop.UnknownTopic); continue }
                    signals.add(LearnSignal(evIds, topicId = realId, sensitive = isSensitive))
                } else {
                    val kind = TopicKind.ofWire((obj["kind"] as? JsonPrimitive)?.takeIf { it.isString }?.content)
                        ?: run { dropSig(LearnDrop.BadKind); continue }
                    val labelRaw = (obj["label"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                        ?: run { dropSig(LearnDrop.BadLabel); continue }
                    when (val check = checkLabel(labelRaw)) {
                        is LabelCheck.Bad -> dropSig(check.why)
                        is LabelCheck.Ok -> signals.add(
                            LearnSignal(evIds, topicId = null, newKind = kind, newLabel = check.label, sensitive = isSensitive),
                        )
                    }
                }
            }

            val contacts = ArrayList<ContactSignal>()
            val contactDropped = LinkedHashMap<ContactDrop, Int>()
            fun dropContact(why: ContactDrop) {
                contactDropped[why] = (contactDropped[why] ?: 0) + 1
            }

            if (contactArr != null) {
                if (!contactsAllowed) {
                    if (contactArr.isNotEmpty()) dropContact(ContactDrop.Off)
                } else {
                    for (el in contactArr) {
                        if (contacts.size >= LearnTuning.CONTACTS_MAX) {
                            dropContact(ContactDrop.OverLimit)
                            continue
                        }
                        val obj = el as? JsonObject ?: run { dropContact(ContactDrop.Malformed); continue }
                        val evIds = parseEventIds(obj["events"] as? JsonArray, validEvents)
                        if (evIds == null) {
                            dropContact(ContactDrop.NoIds)
                            continue
                        }
                        if (evIds.isEmpty()) {
                            dropContact(ContactDrop.UnknownId)
                            continue
                        }
                        val type = ContactType.ofWire((obj["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content)
                            ?: ContactType.Person
                        val relation = ContactRelation.ofWire((obj["relation"] as? JsonPrimitive)?.takeIf { it.isString }?.content)
                            ?: ContactRelation.Unknown
                        if (relation == ContactRelation.Partner && !sensitiveAllowed) {
                            dropContact(ContactDrop.Off)
                            continue
                        }
                        contacts.add(ContactSignal(evIds, type, relation))
                    }
                }
            }

            return LearnResult.Learned(signals, dropped, contacts, contactDropped)
        }

        private fun parseEventIds(arr: JsonArray?, valid: Map<String, Int>): List<Int>? {
            if (arr == null || arr.isEmpty()) return null
            val out = LinkedHashSet<Int>()
            for (el in arr) {
                val s = try { el.jsonPrimitive.takeIf { it.isString }?.content } catch (_: Exception) { null }
                val idx = s?.let { valid[it] } ?: return emptyList()
                out.add(idx)
            }
            return out.toList()
        }
    }
}
