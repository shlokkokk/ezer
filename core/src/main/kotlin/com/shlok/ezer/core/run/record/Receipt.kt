package com.shlok.ezer.core.run.record

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.engine.action.ConfirmDecision.Companion.STAYS
import com.shlok.ezer.core.engine.action.PREVIEWED
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.PlaceKind
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * What a task really did, for someone who was not watching. It is read from the record of the run and never from the answer of
 * the model, which can be wrong about itself.
 */
data class Receipt(val lines: List<Line>, val opened: List<Place>) {
    /** [what] is the button or thing that was used, [to] who or what it was for. Both come from the record, with secrets hidden. */
    data class Line(
        val kind: Kind, val result: Result, val atMs: Long, val tool: String? = null, val what: String? = null, val to: String? = null,
        val place: Place? = null, val undo: Undo? = null, val times: Int = 1,
    )

    enum class Kind { Sent, Submitted, Ordered, Paid, Deleted, Outside, Changed, Remembered, Scheduled, ByUser }

    /** [Unsure]: it ran, and nothing on the screen changed. Saying "sent" would be a guess. [Previewed]: only a preview, so it was not done. */
    enum class Result { Done, Unsure, Failed, Refused, Previewed }

    /** Only what can really be taken back: a sent message cannot. */
    sealed interface Undo {
        data class Memory(val id: String) : Undo
        data class Schedule(val id: String) : Undo
    }

    val empty: Boolean get() = lines.isEmpty() && opened.isEmpty()

    companion object {
        fun of(events: List<RunEvent>, tools: ToolIndex): Receipt {
            val lines = mutableListOf<Line>()
            val opened = linkedSetOf<Place>()
            var place: Place? = null
            var target: Pair<Int, String>? = null
            // Steps that go outside wait here for their result: allowed is not the same as done.
            val waiting = mutableListOf<Pair<RunEvent.Approval, Line>>()
            for (e in events) when (e) {
                is RunEvent.Observed -> if (e.kind == ObsKind.Read.wire && e.place?.kind in SEEN) { place = e.place; opened += e.place!! }
                is RunEvent.Confirmation -> {
                    if (e.decision == null || e.decision in APPROVED) target = e.target?.takeIf(String::isNotBlank)?.let { lines.size to it }
                    if (e.decision == PREVIEWED) lines += Line(if (tools.verb(e.tool).let { it in STAYS || it == Verb.AppActionRun && e.action == IrrevAction.other.name }) Kind.Changed else kindOf(e.action, e.amount != null), Result.Previewed,
                        e.atMs, e.tool, e.content, e.target, place)
                    if (e.decision in SAID_NO) lines += Line(kindOf(e.action, false), Result.Refused, e.atMs, null, e.content, e.target, place)
                }
                is RunEvent.Approval -> {
                    val outward = ActionRisk.entries.find { it.name == e.risk }?.outward != false || e.payment
                    if (outward && e.decision == "allowed") waiting += e to Line(kindOf(e.action, e.payment), Result.Unsure, e.atMs, e.tool, e.matched, null, place)
                    if (outward && e.decision == HelperSteps.DONE) lines += Line(kindOf(e.action, e.payment), Result.Done, e.atMs, e.tool, e.matched)
                    if (e.decision == "denied") lines += Line(kindOf(e.action, e.payment), Result.Refused, e.atMs, e.tool, e.matched, null, place)
                }
                is RunEvent.ToolResult -> {
                    val result = resultOf(e)
                    val at = waiting.indexOfFirst { (a, _) -> a.step == e.step && a.tool == e.tool && a.source == e.source }
                    if (at >= 0) {
                        val (_, line) = waiting.removeAt(at)
                        lines += line.copy(result = result, to = target?.takeIf { it.first == lines.size }?.second)
                    } else if (result != Result.Failed) own(tools.verb(e.tool), e)?.let { lines += it }
                }
                is RunEvent.Takeover -> if ((e.inputCount ?: 0) > 0) lines += Line(Kind.ByUser, Result.Done, e.atMs, place = place)
                else -> Unit
            }
            // Stopped in the middle: it was allowed and may have happened.
            waiting.mapTo(lines) { it.second }
            return Receipt(merge(lines), opened.toList())
        }

        private val SEEN = setOf(PlaceKind.App, PlaceKind.Site)
        private val APPROVED = setOf("approved", "approved_for_task")
        private val SAID_NO = setOf("declined", "declined_remote")

        private fun kindOf(action: String, payment: Boolean): Kind = when (IrrevAction.entries.find { it.name == action }) {
            IrrevAction.pay -> Kind.Paid
            IrrevAction.send -> if (payment) Kind.Paid else Kind.Sent
            IrrevAction.delete -> Kind.Deleted
            IrrevAction.order -> if (payment) Kind.Paid else Kind.Ordered
            IrrevAction.submit -> if (payment) Kind.Paid else Kind.Submitted
            IrrevAction.other, null -> if (payment) Kind.Paid else Kind.Outside
        }

        /** What stays after the task without leaving the phone. Taps and scrolling are only the way there, so they are no lines. */
        private fun own(verb: Verb?, e: RunEvent.ToolResult): Line? {
            val o = parse(e.resultJson)
            fun text(key: String) = (o?.get(key) as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
            return when (verb) {
                Verb.MemorySave -> Line(Kind.Remembered, Result.Done, e.atMs, e.tool, undo = text("id")?.takeIf { text("op") == null }?.let(Undo::Memory))
                Verb.ScheduleTask -> when {
                    text("scheduled") == "true" -> Line(Kind.Scheduled, Result.Done, e.atMs, e.tool, undo = text("triggerId")?.let(Undo::Schedule))
                    text("changed") == "true" -> Line(Kind.Changed, Result.Done, e.atMs, e.tool)
                    else -> null
                }
                Verb.AppActionRun -> when {
                    text("changed") == "true" -> Line(Kind.Changed, Result.Done, e.atMs, e.tool, text("action"))
                    text("error") == MAY_HAVE_HAPPENED -> Line(Kind.Changed, Result.Unsure, e.atMs, e.tool)
                    else -> null
                }
                in CHANGES -> Line(Kind.Changed, Result.Done, e.atMs, e.tool, text("path") ?: text("name"))
                else -> null
            }
        }

        private val CHANGES = setOf(
            Verb.WriteFile, Verb.EditFile, Verb.SetAlarm, Verb.SetTimer, Verb.AddCalendarEvent, Verb.BulkAddCalendarEvents, Verb.PhoneDataWrite,
            Verb.SettingsSet, Verb.SkillSave, Verb.SkillImport, Verb.MiniAppSave, Verb.CopyDeviceFile, Verb.ImageSave, Verb.AudioSave, Verb.VideoSave,
        )

        internal fun worked(e: RunEvent.ToolResult): Boolean = resultOf(e) != Result.Failed

        /** The error of an app action that broke off: it was not refused, and nobody saw it work. */
        private const val MAY_HAVE_HAPPENED = "may_have_happened"

        private val NOT_OK = Regex(""""ok"\s*:\s*false""")

        private fun resultOf(e: RunEvent.ToolResult): Result {
            // A long result is cut, and then it can no longer be parsed.
            val failed = parse(e.resultJson)?.let { it["ok"] == JsonPrimitive(false) } ?: NOT_OK.containsMatchIn(e.resultJson)
            return if (failed && MAY_HAVE_HAPPENED in e.resultJson.take(200)) Result.Unsure else if (failed) Result.Failed else if (e.changed == false) Result.Unsure else Result.Done
        }

        private fun parse(s: String): JsonObject? = runCatching { Json.parseToJsonElement(s) as? JsonObject }.getOrNull()

        /** The same thing several times in a row, such as a file written in parts, is one line with a number. */
        private fun merge(lines: List<Line>): List<Line> = lines.fold(mutableListOf()) { out, line ->
            val last = out.lastOrNull()
            if (last != null && line.undo == null && last.copy(atMs = line.atMs, times = 1) == line) out[out.lastIndex] = last.copy(times = last.times + 1)
            else out += line
            out
        }
    }
}
