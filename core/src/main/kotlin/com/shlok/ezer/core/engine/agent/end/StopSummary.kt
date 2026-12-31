package com.shlok.ezer.core.engine.agent.end

import com.shlok.ezer.core.engine.agent.context.SystemPrompt
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.tool.PACKAGE_NAME_RE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** Tells the user what was done when they stopped a task. A model writes it; without one in time, it is put together from the steps. */
class StopSummary(
    private val writer: ChatModel?,
    private val fallback: ChatModel? = null,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val language: String? = null,
) {
    suspend fun summarize(
        goal: String, events: List<RunEvent>, draft: String?,
        label: (String) -> String = { it }, appLabel: (String) -> String = { it },
    ): String {
        val system = listOfNotNull(SystemPrompt.languageDirective(language), Prompts.role("stop_summary").replace(StopPhrases.english.example, StopPhrases.forLanguage(language).example))
            .joinToString("\n\n")
        val ask = listOf(Message(Role.User, listOf(Part.Text(facts(goal, events, draft, label, appLabel, language))), Author.User))
        val written = withTimeoutOrNull(timeoutMs) {
            listOfNotNull(writer, fallback).distinct().firstNotNullOfOrNull { model -> answer(model, system, ask) }
        }
        return written?.clip(MAX_REPLY) ?: plain(goal, events, draft, label, appLabel, language)
    }

    private suspend fun answer(model: ChatModel, system: String, ask: List<Message>): String? = try {
        model.complete(system, ask, emptyList()).parts.filterIsInstance<Part.Text>().joinToString("") { it.text }.trim().ifEmpty { null }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** What the steps say, with everything looked up once. */
    private class Trail(events: List<RunEvent>, val label: (String) -> String, private val appLabel: (String) -> String) {
        val acts = events.filterIsInstance<RunEvent.Activity>()
        val reads = events.filterIsInstance<RunEvent.Observed>().filter { it.kind == ObsKind.Read.wire && it.text.isNotBlank() }.map { it.text }
        val goals = events.filterIsInstance<RunEvent.Criteria>().lastOrNull(::says)

        /** Why a step was taken, in the model's words. */
        val reasons: Map<Int, String> = events.filterIsInstance<RunEvent.ModelReply>().filter { it.acted && it.tool != null }
            .mapNotNull { r -> (r.text.trim().ifEmpty { reasonIn(r.argsJson) })?.takeIf(String::isNotBlank)?.let { r.step to it.replace('\n', ' ').clip(NOTE_CHARS) } }.toMap()

        /** An app or a site, under the name the user knows. */
        fun place(target: String?): String? = when {
            target == null -> null
            target.startsWith(SITE) -> target.removePrefix(SITE).trim()
            PACKAGE_NAME_RE.matches(target) -> appLabel(target)
            else -> null
        }?.takeIf(String::isNotBlank)

        fun where(target: String?): String? = if (target == null || target.startsWith(SITE) || PACKAGE_NAME_RE.matches(target)) place(target) else target.takeIf(String::isNotBlank)

        fun progress(): String? {
            val c = goals ?: return null
            c.confirmedIds?.let { return "goal ${it.size}/${c.criteria.size}" }
            val p = c.progress ?: return null
            val count = p.done?.let { done -> p.total?.let { "$done/$it" } ?: "$done item(s)" }
            return listOfNotNull(p.name, count, p.boundary).filter(String::isNotBlank).joinToString(DOT)
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 12_000L
        private const val MAX_REPLY = 1200
        private const val MAX_LINES = 60
        private const val FIRST_LINES = 20
        private const val READS = 2
        private const val READ_CHARS = 800
        private const val NOTE_CHARS = 120
        private const val DRAFT_CHARS = 1200
        private const val SITE = "Site "
        private const val DOT = " · "
        private val LINE_WISE = setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE)
        private val HEAD = Regex("^Stopped\\.[\\s\\p{Zs}]*(?:Actions\\s+)?before\\s+stop(?:ping)?:?[\\t \\p{Zs}]*(?:\\r?\\n)?", LINE_WISE)
        private val EMPTY_HEAD = Regex("^Stopped before starting any actions\\.?", LINE_WISE)
        private val FENCE = Regex("</?\\s*(?:request|actions|acceptance|progress|last_read|draft)\\s*>", RegexOption.IGNORE_CASE)

        /** Models like to keep the English first line. */
        fun localizeCancelledHeader(raw: String, language: String?): String {
            val phrase = StopPhrases.forLanguage(language)
            if (phrase == StopPhrases.english) return raw
            return EMPTY_HEAD.replace(HEAD.replace(raw) { phrase.headWithActs + "\n" }) { phrase.headEmpty }
        }

        fun worthSaying(events: List<RunEvent>, draft: String?): Boolean =
            !draft.isNullOrBlank() || events.any { it is RunEvent.Activity || (it is RunEvent.Criteria && says(it)) }

        /** What the model that writes the summary is told. */
        fun facts(
            goal: String, events: List<RunEvent>, draft: String?,
            label: (String) -> String = { it }, appLabel: (String) -> String = { it },
            @Suppress("UNUSED_PARAMETER") language: String? = null,
        ): String {
            val trail = Trail(events, label, appLabel)
            val steps = stepLines(trail)
            val shown = if (steps.size <= MAX_LINES) steps
            else steps.take(FIRST_LINES) + "…(${steps.size - MAX_LINES} omitted)…" + steps.takeLast(MAX_LINES - FIRST_LINES)
            fun part(tag: String, text: String?) = text?.takeIf(String::isNotEmpty)?.let { "<$tag>\n${FENCE.replace(it, "")}\n</$tag>" }
            return listOfNotNull(
                "<request>\n${FENCE.replace(goal, "")}\n</request>",
                part("actions", shown.joinToString("\n").ifEmpty { "(No actions taken yet)" }),
                part("acceptance", trail.goals?.criteria?.joinToString("\n")),
                part("progress", trail.progress()),
                part("last_read", trail.reads.takeLast(READS).joinToString("\n----\n") { it.clip(READ_CHARS) }),
                part("draft", draft?.trim()?.clip(DRAFT_CHARS)),
            ).joinToString("\n\n")
        }

        private fun stepLines(trail: Trail): List<String> {
            val lines = mutableListOf<String>()
            val told = mutableSetOf<Int>()
            var lastLook: String? = null
            for (a in trail.acts) {
                val looks = a.kind == "observe"
                val how = when { a.failed -> " (failed)"; a.outward -> " (sent externally)"; else -> "" }
                val line = "Step ${a.step} " + listOfNotNull(trail.label(a.label), trail.where(a.target), a.title?.takeIf(String::isNotBlank)).joinToString(DOT) + how
                val again = looks && line == lastLook
                lastLook = line.takeIf { looks }
                if (again) continue
                val reason = trail.reasons[a.step]?.takeIf { told.add(a.step) }
                lines += if (reason == null) line else "$line (intent: $reason)"
            }
            return lines
        }

        /** The summary without a model. */
        fun plain(
            goal: String, events: List<RunEvent>, draft: String?,
            label: (String) -> String = { it }, appLabel: (String) -> String = { it },
            language: String? = null,
        ): String {
            val say = StopPhrases.forLanguage(language)
            val trail = Trail(events, label, appLabel)
            val (failed, went) = trail.acts.partition { it.failed }
            val (sent, own) = went.partition { it.outward }
            val seen = went.filter { it.kind == "observe" && !it.title.isNullOrBlank() }.map { listOfNotNull(trail.where(it.target), it.title).joinToString(DOT) }
            val did = own.filter { it.kind != "observe" }.groupingBy { label(it.label) }.eachCount().map { (what, n) -> if (n > 1) "$what ($n)" else what }
            val name = goal.trim().clip(40)

            fun some(items: List<String>, max: Int) = items.distinct().let { all -> all.take(max).joinToString() + if (all.size > max) " (+${all.size - max})" else "" }
            fun row(start: String, text: String?) = text?.takeIf(String::isNotEmpty)?.let { "- $start$it" }
            val sentLine = if (sent.isEmpty()) null else {
                val places = sent.mapNotNull { trail.place(it.target) }.distinct()
                val which = some(sent.map { it.step }.distinct().mapNotNull(trail.reasons::get), 5)
                "${sent.size}" + (if (places.isEmpty()) "" else places.joinToString(prefix = " (", postfix = ")")) + if (which.isEmpty()) "" else ": $which"
            }
            return listOfNotNull(
                if (trail.acts.isEmpty()) say.headEmpty else say.headWithActs,
                row(say.visited, some(trail.acts.mapNotNull { trail.place(it.target) }, 4)),
                row(say.observed, some(seen, 4)),
                row(say.actions, did.joinToString()),
                row("Criteria: ", trail.goals?.criteria?.joinToString("; ")),
                trail.progress()?.let { "- ${say.confirmedProgress}$it" },
                row(say.externalSent, sentLine),
                if (failed.isEmpty()) null else "- ${failed.size} ${say.stepsFailed}",
                row(say.drafting, draft?.trim()?.clip(200)),
                (if (trail.goals?.complete == true) say.tailComplete else say.tailIncomplete).replace("{goal}", name),
            ).joinToString("\n")
        }

        private fun says(c: RunEvent.Criteria) = c.criteria.isNotEmpty() || c.progress != null

        private fun reasonIn(argsJson: String?): String? = argsJson?.let { args ->
            runCatching { (Json.parseToJsonElement(args).jsonObject["reason"] as? JsonPrimitive)?.contentOrNull?.trim() }.getOrNull()
        }

        private fun String.clip(max: Int) = if (length > max) takeWhole(max) + "…" else this
    }
}
