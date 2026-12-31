package com.shlok.ezer.core.engine.agent.context

import com.shlok.ezer.core.engine.agent.loop.firstActionCall
import com.shlok.ezer.core.engine.model.TokenEstimate
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** [rewritten]: what was sent before is no longer the beginning of this, so nothing of it is in the server's cache. */
data class Compressed(val messages: List<Message>, val foldedSteps: Int, val estimate: Int = TokenEstimate.of(messages), val rewritten: Boolean = false)

/**
 * Keeps a long task within a model's window. Older steps are first shortened, then folded into a line each. This is done seldom and then thoroughly:
 * between two times the request only grows at its end, which a server can answer faster and cheaper.
 */
class ContextCompressor(
    private val tools: ToolIndex,
    private val keepRecent: Int = 12,
    private val diffScreens: Boolean = false,
    private val triggerOverride: Int? = null,
    /** Fold after so many steps even when there is room. */
    private val foldEvery: Int? = null,
    private val maxOutput: Int? = null,
) {
    /** What was made of [covered]. Everything later is put behind [base]. */
    private class View(val covered: List<Message>, val base: List<Message>, val folded: Int, val aggressive: Boolean) {
        val estimate = TokenEstimate.of(base)
        fun covers(history: List<Message>) = covered.size <= history.size && history.subList(0, covered.size) == covered
    }

    private val views = HashMap<Int, View>()
    private val digest = StepDigest(tools)
    private var counted: Double? = null

    /** What an estimated token really is. Without experience rather too much. */
    internal val scale: Double get() = maxOf(counted ?: 0.0, UNCALIBRATED_SCALE)
    fun calibrate(estimated: Int, actual: Int) { counted = TokenEstimate.calibrated(counted, estimated, actual) }
    fun forget() = views.clear()

    private fun view(window: Int, history: List<Message>) = views[window]?.takeIf { it.covers(history) }
    private fun sent(view: View?, history: List<Message>): List<Message> = if (view == null) history.toList() else view.base + history.drop(view.covered.size)
    private fun limits(window: Int) = ContextLimits.of(window, triggerOverride, maxOutput)

    fun current(history: List<Message>, contextTokens: Int): List<Message> = sent(view(contextTokens, history), history)

    fun compress(
        history: List<Message>, contextTokens: Int, currentTokens: Int? = null, aggressive: Boolean = false, fixedOverhead: Int = 0, maxImages: Int = Int.MAX_VALUE,
    ): Compressed {
        val limits = limits(contextTokens)
        val view = view(contextTokens, history)
        val now = sent(view, history)
        val stale = view == null && contextTokens in views
        val next = when {
            stale || (aggressive && view?.aggressive != true) || (currentTokens ?: UsageMeter.of(now, fixedOverhead, scale)) > trigger(view, limits, fixedOverhead) ->
                compact(history, limits, fixedOverhead, aggressive)
            foldEvery != null && now.count(::hasCall) > keepRecent + foldEvery -> {
                val folded = fold(HistoryPruner.prune(history, tools, HistoryPruner.Cut(keepRecent)), history, keepRecent, false, limits)
                View(history.toList(), folded.messages, folded.foldedSteps, aggressive = false)
            }
            else -> return Compressed(HistoryPruner.limitImages(now, maxImages), view?.folded ?: 0)
        }
        views[contextTokens] = next
        return Compressed(HistoryPruner.limitImages(next.base, maxImages), next.folded, rewritten = true)
    }

    /** When folding once did not get below the trigger, there has to be something new before it is done again. */
    private fun trigger(view: View?, limits: ContextLimits, overhead: Int): Int =
        if (view == null) limits.trigger
        else (UsageMeter.estimate(view.estimate + overhead, scale) + limits.margin).coerceAtLeast(limits.trigger).coerceAtMost(limits.usable)

    /** After a model said the request is too long. False when it cannot be made shorter. */
    fun overflow(history: List<Message>, contextTokens: Int, fixedOverhead: Int = 0): Boolean {
        val next = compact(history, limits(contextTokens), fixedOverhead, aggressive = true)
        val shorter = next.estimate < TokenEstimate.of(current(history, contextTokens))
        if (shorter) views[contextTokens] = next
        return shorter
    }

    /** Tries the gentlest way first and takes the first one that gets down to the target. */
    private fun compact(history: List<Message>, limits: ContextLimits, fixedOverhead: Int, aggressive: Boolean): View {
        val around = UsageMeter.estimate(fixedOverhead, scale)
        fun fits(ms: List<Message>, room: Int) = TokenEstimate.of(ms) * scale <= room - around
        val ways = sequence {
            if (!aggressive) {
                val gentle = HistoryPruner.prune(history, tools, HistoryPruner.Cut(keepRecent))
                yield(Compressed(gentle, 0))
                yield(fold(gentle, history, keepRecent, false, limits))
            }
            val hard = HistoryPruner.prune(history, tools, HistoryPruner.LAST)
            for (keep in (if (aggressive) listOf(AGGRESSIVE_KEEP, 1) else listOf(keepRecent, AGGRESSIVE_KEEP, 1)).distinct()) yield(fold(hard, history, keep, aggressive, limits))
        }
        var chosen = Compressed(history, 0)
        for (way in ways) { chosen = way; if (fits(way.messages, limits.target)) break }
        val base = if (fits(chosen.messages, limits.usable)) chosen.messages else HistoryPruner.shrinkOversized(chosen.messages) { fits(it, limits.usable) }
        return View(history.toList(), base.toList(), chosen.foldedSteps, aggressive)
    }

    private fun hasCall(m: Message) = m.role == Role.Assistant && m.parts.any { it is Part.ToolCall }

    /** One answer of the model and what came of it. */
    private inner class Round(val number: Int, val at: Int, val messages: List<Message>, val full: List<Message>) {
        val call = messages.first().parts.firstActionCall()
        val screen by lazy { screenIn(messages) }
    }

    /** Folds all but the last [keep] steps of [pruned]. [full]: the same messages before they were shortened, for the notes. */
    private fun fold(pruned: List<Message>, full: List<Message>, keep: Int, aggressive: Boolean, limits: ContextLimits): Compressed {
        val calls = pruned.indices.filter { hasCall(pruned[it]) }
        if (calls.size <= keep) return Compressed(pruned, 0)
        val cut = calls[calls.size - keep]
        val starts = pruned.indices.filter { pruned[it].role == Role.Assistant }
        val rounds = starts.filter { it < cut }.mapIndexed { k, at ->
            val end = starts.getOrElse(k + 1) { pruned.size }
            Round(k + 1, at, pruned.subList(at, end), full.subList(at, end))
        }
        // The newest steps may only tell what changed on a screen. Then the last whole one stays, and all changes since.
        val base = if (aggressive || !diffScreens || standsAlone(pruned.drop(cut))) null else rounds.lastOrNull { it.screen == Seen.Whole }?.number
        fun stays(r: Round) = tools.verb(r.call?.name) in WITH_USER || (base != null && r.number >= base && r.screen != Seen.Nothing)

        // The room for notes goes to the latest steps, so that each note says something.
        val steps = rounds.count { it.call != null }
        val room = (limits.target / NOTE_SHARE).coerceIn(0, NOTE_ROOM)
        val each = if (steps == 0) 0 else (room / steps).coerceIn(NOTE_CHARS)
        var withoutNote = if (each == 0) 0 else steps - minOf(steps, room / each)

        val out = pruned.subList(0, starts.first()).toMutableList()
        var lines = mutableListOf<String>()
        var linesAt = out.size
        fun close() {
            if (lines.isNotEmpty()) out.add(linesAt, Envelope.message(ContextKind.Notice, "earlier steps", (listOf(HEADER, SUMMARY_REMINDER) + lines).joinToString("\n")))
            lines = mutableListOf()
            linesAt = out.size
        }
        var folded = 0
        for (r in rounds) {
            val noted = r.call != null && withoutNote-- <= 0
            if (stays(r)) { close(); out += r.messages; linesAt = out.size; continue }
            out += r.messages.filter { it.author == Author.User || Envelope.kindOf(it)?.pinned == true }.map(ContextBuilder::withoutRuntimeState)
            if (r.call == null) continue
            lines += digest.line(r.number, r.call, r.messages)
            if (noted) lines += digest.note(r.full, each)
            folded++
        }
        close()
        out += pruned.subList(cut, pruned.size)
        return Compressed(out, folded)
    }

    private enum class Seen { Nothing, Changes, Whole }

    private fun screenIn(round: List<Message>): Seen {
        val parts = round.flatMap { it.parts }
        val looked = parts.filterIsInstance<Part.ToolCall>().filter { tools.verb(it.name) in LOOKS }.map { it.id }.toSet()
        var seen = Seen.Nothing
        for (r in parts.filterIsInstance<Part.ToolResult>()) {
            val o = if (SCREEN_MARKS.any { it in r.content }) jsonObjectIn(r.content) ?: continue else continue
            val screen = o["screen"] as? JsonObject
            if ((r.callId in looked && ScreenElementTable.hasRows(o)) || screen?.get("full") == JsonPrimitive(true)) return Seen.Whole
            if (screen != null) seen = Seen.Changes
        }
        return seen
    }

    /** Every screen that others only tell the changes to is among [kept]. */
    private fun standsAlone(kept: List<Message>): Boolean {
        val screens = kept.flatMap { it.parts }.filterIsInstance<Part.ToolResult>().filter { "\"snapshotId\"" in it.content }.mapNotNull { jsonObjectIn(it.content) }
            .flatMap { listOfNotNull(it.takeIf(ScreenElementTable::hasRows), it["screen"] as? JsonObject) }
        fun all(name: String) = screens.mapNotNull { (it[name] as? JsonPrimitive)?.contentOrNull }.toSet()
        return all("snapshotId").let { it.isNotEmpty() && it.containsAll(all("base")) }
    }

    companion object {
        const val HEADER = "Earlier steps (compressed):"
        const val SUMMARY_REMINDER = "Only the latest user message is the current task, and the tools are still available; earlier user messages are for reference only."
        const val AGGRESSIVE_KEEP = 6
        const val UNCALIBRATED_SCALE = 1.2
        private const val NOTE_SHARE = 10
        private const val NOTE_ROOM = 12_000
        private val NOTE_CHARS = 80..600
        private val SCREEN_MARKS = listOf("\"elements\":[", "\"${ScreenElementTable.KEY}\":[", "\"screen\":{")
        private val LOOKS = setOf(Verb.Observe, Verb.ListElements)

        /** What the user said or decided there must not get lost. */
        private val WITH_USER = setOf(Verb.AskUser, Verb.AskForList, Verb.HandToUser, Verb.RequestConfirmation)
    }
}
