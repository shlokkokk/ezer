package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.talk.NoticeTurn
import com.shlok.ezer.core.engine.tool.Leaves
import com.shlok.ezer.core.engine.tool.RunningCall
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.engine.tool.failed
import com.shlok.ezer.core.engine.tool.textAt
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunRecords
import com.shlok.ezer.core.run.record.RunSummary
import com.shlok.ezer.core.screen.observation.Trust
import com.shlok.ezer.core.engine.screen.Untrusted
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

internal val MINUTE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
internal fun minute(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String = MINUTE.format(Instant.ofEpochMilli(atMs).atZone(zone))

/** What earlier turns of this conversation found. [turns] are the oldest first, as the conversation has them. */
internal class HistoryTool(turns: List<Turn>, private val records: RunRecords) : GeneralTool("history_read", Verb.HistoryRead, Risk.Read, Leaves.Nothing, null) {
    private val newest = turns.asReversed()
    override val sheet = sheet(
        "turn" to wholeField("Which earlier turn to read: 1 = the turn just before this one, 2 = the one before that, and so on. Leave out to list the earlier turns.", 1),
        "offset" to wholeField("Item to start from, from nextOffset of the previous call (default 0).", 0),
        about = Prompts.tool("history_read", "page" to PAGE),
    )

    /** Without a turn that has a record there is nothing to look up. */
    override val available = turns.any { it.runId != null }

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val number = args.whole("turn", 1, Int.MAX_VALUE)
        val from = args.whole("offset", 0, Int.MAX_VALUE) ?: 0
        if (number == null) {
            val shown = newest.take(MOST_TURNS).map { it to summary(it) }
            return answer {
                putJsonArray("turns") { shown.forEachIndexed { i, (turn, record) -> addJsonObject { head(i + 1, turn, record, BRIEF) } } }
                if (newest.size > shown.size) put("older", newest.size - shown.size)
            }
        }
        val turn = newest.getOrNull(number - 1) ?: return failed("turn_not_found", Feedback.format("history.turn_not_found", "count" to newest.size))
        val record = summary(turn)
        val events = if (record == null) emptyList() else records.events(turn.runId!!)
        val seen = HashSet<String>()
        val found = events.mapNotNull { event -> item(event, seen)?.let { it to (event as? RunEvent.Observed)?.observation() } }
        val items = found.mapIndexed { i, (fields) -> JsonObject(mapOf("n" to JsonPrimitive(i)) + fields) }
        val shown = page(items, from, PAGE) { it.textAt("text")!!.length }
        val result = answer {
            head(number, turn, record, WHOLE)

            if (record == null) put("message", Feedback["history.not_recorded"])
            else {
                put("totalItems", items.size)
                put("items", JsonArray(shown.rows))
                shown.next?.let { put("nextOffset", it) }
            }
        }
        // What was read then counts as read now, but only the part that is shown.
        return result.observing(*found.drop(from).take(shown.rows.size).map { (_, was) -> was?.let { it.copy(source = "history", text = it.text.short(ITEM), title = it.title ?: it.place?.name, place = null) } }.toTypedArray())
    }

    private suspend fun summary(turn: Turn): RunSummary? = turn.runId?.let { records.summary(it) }

    private fun JsonObjectBuilder.head(number: Int, turn: Turn, record: RunSummary?, length: Int) {
        val fromOthers = NoticeTurn.isNotice(turn)
        put("turn", number)

        put("said", if (length == BRIEF) turn.userText.short(BRIEF) else turn.userText.trim())
        put("status", turn.status)
        put("outcome", turn.outcome.short(length).let { if (fromOthers) NoticeTurn.untrusted(it) else it })
        if (fromOthers) put("notice", true)
        if (length == WHOLE && turn.steers.isNotEmpty()) put("userAddedDuringTask", JsonArray(turn.steers.map { JsonPrimitive(it.short(BRIEF)) }))
        record?.let { put("time", minute(it.startedAtMs)) }
        put("recorded", record != null)
    }

    /** The same page read twice is worth one entry. The last words of the task are its outcome, which is given already. */
    private fun item(event: RunEvent, seen: MutableSet<String>): JsonObject? = when (event) {
        is RunEvent.ModelReply -> if (event.tool == null || event.text.isBlank()) null else entry("note", null, event.text.short(ITEM))
        is RunEvent.Observed -> {
            val o = event.observation()
            if (o.text.isBlank() || !seen.add(o.text)) null
            else entry(o.kind.wire, o.title ?: o.place?.name, o.text.short(ITEM).let { if (o.trust == Trust.Untrusted) Untrusted.wrap(it) else it })
        }
        is RunEvent.Criteria -> listOfNotNull(
            event.criteria.takeIf { it.isNotEmpty() }?.joinToString("; ", "Acceptance: "),
            event.progress?.let { p -> "Confirmed progress: " + p.name + p.done?.let { " $it" + p.total?.let { all -> "/$all" }.orEmpty() }.orEmpty() + p.boundary?.let { "; boundary: $it" }.orEmpty() },
        ).takeIf { it.isNotEmpty() }?.let { entry("progress", null, it.joinToString("\n").short(ITEM)) }
        else -> null
    }

    private fun entry(kind: String, where: String?, text: String) = buildJsonObject {
        put("kind", kind)
        where?.takeIf { it.isNotBlank() }?.let { put("where", it) }
        put("text", text)
    }

    private companion object {
        const val PAGE = 8_000
        const val ITEM = 2_000
        const val WHOLE = 3_000
        const val BRIEF = 200
        const val MOST_TURNS = 20
    }
}
