package com.shlok.ezer.core.engine.proactive

import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.engine.model.ModelJson.field
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What to do with a notification: nothing, keep it in mind, or tell the user. */
enum class TriageDecision(val wire: String) {
    Ignore("ignore"), Remember("remember"), Surface("surface");

    companion object {
        fun ofWire(s: String?): TriageDecision? = entries.find { it.wire == s }
    }
}

/** Why a notification is ignored although the model did not say so. */
enum class TriageNote { NoVerdict, SurfaceCapped }

data class TriageVerdict(val decision: TriageDecision, val reason: String = "", val note: TriageNote? = null)

data class TriageItem(val record: NoticeRecord, val history: List<NoticeLine> = emptyList())

sealed interface TriageResult {
    /** By the key of the notification. */
    data class Judged(val verdicts: Map<String, TriageVerdict>) : TriageResult
    data class Failed(val unreachable: Boolean = false, val unreadable: Boolean = false, val unanswered: Boolean = false) : TriageResult
    data object BudgetExhausted : TriageResult
}

/** Has the model judge a few notifications of one app. */
class NoticeTriage(private val model: ChatModel, private val language: String, private val timeoutMs: Long = TIMEOUT_MS) {
    suspend fun triage(items: List<TriageItem>): TriageResult {
        require(items.size in 1..MAX_BATCH) { "batch size ${items.size}" }
        require(items.distinctBy { it.record.packageName }.size == 1) { "one app per batch" }
        val ids = items.indices.map(::idOf)
        return when (val asked = model.askOnce(PROMPT, buildInput(items, language), timeoutMs)) {
            is Asked.Answer -> parse(asked.text, ids)?.let { verdicts ->
                TriageResult.Judged(items.zip(ids).associate { (item, id) -> item.record.key to verdicts.getValue(id) })
            } ?: TriageResult.Failed(unreadable = true)
            Asked.BudgetExhausted -> TriageResult.BudgetExhausted
            is Asked.Failed -> TriageResult.Failed(unreachable = asked.unreachable, unanswered = asked.late)
        }
    }

    companion object {
        const val PROMPT = "notice_triage"
        const val TIMEOUT_MS = 30_000L
        const val MAX_BATCH = 8
        const val TITLE_MAX = 120
        const val TEXT_MAX = 300
        const val LINES_MAX = 5
        const val LINE_MAX = 200
        const val REASON_MAX = 120

        fun idOf(index: Int): String = "n${index + 1}"

        fun buildInput(items: List<TriageItem>, language: String): String {
            val head = "Language for reasons: $language\nApp package: ${items.first().record.packageName}\nNotifications (oldest first):"
            val blocks = items.mapIndexed { i, item ->
                val r = item.record
                // The last line of the history is what the notification says now.
                val earlier = item.history.dropLast(1).takeLast(LINES_MAX).map { listOf(it.title, it.text).filter(String::isNotBlank).joinToString(": ") }
                val messages = r.messages.takeLast(LINES_MAX).map { if (it.sender == null) it.text else "${it.sender}: ${it.text}" }
                listOfNotNull(
                    "[${idOf(i)}]",
                    chatLine(r.group),
                    quotedLine("title", NoticeFilter.clean(r.title, TITLE_MAX)),
                    quotedLine("text", NoticeFilter.clean(r.said, TEXT_MAX)),
                    quotedLine("earlier", bullets(earlier)),
                    quotedLine("messages", bullets(messages)),
                ).joinToString("\n")
            }
            return (listOf(head) + blocks).joinToString("\n\n")
        }

        private fun bullets(lines: List<String>): String =
            lines.map { NoticeFilter.clean(it, LINE_MAX) }.filter(String::isNotEmpty).joinToString("\n") { "- $it" }

        private val NONE = TriageVerdict(TriageDecision.Ignore, note = TriageNote.NoVerdict)

        /** A verdict for each of [ids]; one the model left out, or wrote badly, is ignored. Null when there is no list to read. */
        fun parse(raw: String, ids: List<String>): Map<String, TriageVerdict>? {
            if (raw.length > ReplyJson.MAX_CHARS) return null
            val answer = (ReplyJson.ending(ReplyJson.normalise(raw)) as? ReplyJson.Ending.Value)?.element
            val items = answer as? JsonArray ?: (answer as? JsonObject)?.field("items") as? JsonArray ?: return null
            val objects = items.filterIsInstance<JsonObject>()
            if (items.isNotEmpty() && objects.isEmpty()) return null
            val said = HashMap<String, TriageVerdict>()
            for (o in objects) {
                val id = (o.field("id") as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content?.trim() ?: continue
                said.putIfAbsent(id, verdict(o))
            }
            return ids.associateWith { said[it] ?: NONE }
        }

        private fun verdict(o: JsonObject): TriageVerdict {
            fun word(name: String) = (o.field(name) as? JsonPrimitive)?.contentOrNull
            val decision = TriageDecision.ofWire(word("decision")?.trim()?.lowercase(Locale.ROOT)) ?: return NONE
            return TriageVerdict(decision, NoticeFilter.clean(word("reason").orEmpty(), REASON_MAX))
        }
    }
}
