package com.shlok.ezer.core.engine.agent.context

import com.shlok.ezer.core.engine.knowledge.KnowledgeEntry
import com.shlok.ezer.core.engine.knowledge.SiteCommandFile
import com.shlok.ezer.core.engine.knowledge.Surface
import com.shlok.ezer.core.engine.memory.MemoryContext
import com.shlok.ezer.core.engine.miniapp.MiniAppIndex
import com.shlok.ezer.core.engine.model.TokenEstimate
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.miniapp.IndexApp
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.PlaceKind
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

internal const val KNOWLEDGE_BODY_LIMIT = 2_000
internal const val KNOWLEDGE_TRUNCATED_HINT = "…(truncated; use knowledge_read for the full text)"

internal fun clipBody(body: String, limit: Int, hint: String): String = if (TokenEstimate.of(body) > limit) TokenEstimate.clip(body, limit, "\n$hint") else body

/** How many tokens the app may add to a task. [minKeep]: less of a text than this is of no use. */
data class ContextBudget(
    val total: Int = 8_000,
    val layers: Map<ContextLayer, Int> = mapOf(ContextLayer.Task to 4_000, ContextLayer.Knowledge to 5_000),
    val knowledgeItem: Int = KNOWLEDGE_BODY_LIMIT,
    val maxKnowledge: Int = 3,
    val minKeep: Int = 150,
) {
    companion object {
        /** A model that can read more gets more of the memory. */
        fun forWindow(contextTokens: Int?): ContextBudget = ContextBudget().let { base ->
            val more = (MemoryContext.fullBudget(contextTokens) - MemoryContext.FULL_MAX_TOKENS).coerceAtLeast(0)
            base.copy(total = base.total + more, layers = base.layers.mapValues { (layer, room) -> if (layer == ContextLayer.Task) room + more else room })
        }
    }
}

/** Decides what a model is told besides the user's words, and in which order. One for each task: it remembers how much room is left. */
class ContextBuilder(private val budget: ContextBudget = ContextBudget(), private val zone: ZoneId = ZoneId.systemDefault()) {
    /** [knowledge]: the entries that had room. */
    class Start(val messages: List<Message>, val knowledge: List<KnowledgeEntry>)

    /** [body] is what may be shortened, down to [limit] in any case. Without a limit it is never shortened. */
    private class Piece(
        val kind: ContextKind, val source: String, val body: String, val head: String = "", val tail: String = "",
        val limit: Int? = null, val hint: String = CLIPPED_HINT, val entry: KnowledgeEntry? = null,
    ) {
        private val around = TokenEstimate.of(head) + TokenEstimate.of(tail)
        val size = around + TokenEstimate.of(body)

        /** Null when too little would be left. */
        fun within(room: Int, least: Int): Piece? = when {
            size <= room -> this
            limit == null || room - around < least -> null
            else -> with(clipBody(body, room - around, hint))
        }
        fun capped(): Piece = if (limit == null) this else with(clipBody(body, limit, hint))
        private fun with(text: String) = if (text === body) this else Piece(kind, source, text, head, tail, limit, hint, entry)
        fun message() = Envelope.message(kind, source, head + body + tail)
    }

    private val used = HashMap<ContextLayer, Int>()
    private val told = HashSet<Pair<String, Surface>>()
    private val mapsTried = HashSet<String>()

    fun start(
        task: String,
        priorTurns: String? = null, memory: String? = null, observed: String? = null, deskNote: String? = null, taskSource: String? = null, channel: String? = null,
        knowledge: List<KnowledgeEntry> = emptyList(), knowledgeNote: String = "", withLinks: Boolean = false,
        miniapps: String? = null, skillsIndex: String? = null, taskImages: List<Part> = emptyList(),
        /** What the user had on their screen: where, and what it said. */
        screens: List<Pair<String, String>> = emptyList(),
    ): Start {
        fun piece(kind: ContextKind, source: String, body: String?, limit: Int? = null) = body?.let { Piece(kind, source, it, limit = limit) }
        val before = listOfNotNull(
            piece(ContextKind.PriorTurns, "earlier turns of this conversation", priorTurns, limit = Int.MAX_VALUE),
            piece(ContextKind.Memory, "memory", memory),
            piece(ContextKind.Observed, "notifications", observed),
            piece(ContextKind.DeskNote, "Ezer's notes", deskNote),
            piece(ContextKind.TaskSource, "how this task arrived", taskSource),
        )
        val after = listOfNotNull(piece(ContextKind.Channel, "installed apps and websites", channel)) +
            knowledge.filter(::isNew).map { about(it, knowledgeNote, withLinks) } +
            listOfNotNull(piece(ContextKind.MiniApps, MINIAPPS_SOURCE, miniapps), piece(ContextKind.SkillsIndex, "knowledge and skills index", skillsIndex))
        val kept = fit(before + after)
        val said = Message(Role.User, listOf(Part.Text(task)) + taskImages, Author.User)
        fun messages(of: List<Piece>) = of.mapNotNull { kept[it]?.message() }
        return Start(
            messages(before) + said + screens.map { (source, body) -> userScreen(source, body) } + messages(after),
            after.filter { it in kept }.mapNotNull { it.entry },
        )
    }

    /** Null when it was told already, there are enough of them, or no room is left. */
    fun knowledge(e: KnowledgeEntry?, note: String, withLinks: Boolean): Message? =
        e?.takeIf(::isNew)?.let { about(it, note, withLinks) }?.let { fit(listOf(it))[it] }?.message()

    private fun isNew(e: KnowledgeEntry) = e.body != null && told.size < budget.maxKnowledge && told.add(e.name to e.surface)

    fun firstScreenMapAttempt(app: String): Boolean = mapsTried.add(app)
    fun screenMap(app: String, map: String): Message = Envelope.message(ContextKind.ScreenMap, app, map)
    fun userScreen(source: String, body: String): Message = Envelope.message(ContextKind.UserScreen, source, body)
    fun notice(source: String, text: String): Message = Envelope.message(ContextKind.Notice, source, text)

    /** Where the task is, how many steps are left and what time it is. Only the newest one is sent. */
    fun runtimeState(place: Place?, label: String?, siteMode: String?, step: Int, maxSteps: Int, nowMs: Long, userWords: String? = null, pending: String? = null): Part.Text {
        val where = when {
            place == null -> "no screen or page read yet"
            place.kind != PlaceKind.Site -> if (label == null || label == place.name) "app ${place.name}" else "app $label (${place.name})"
            siteMode == "mobile" || siteMode == "desktop" -> "website ${place.name} ($siteMode version)"
            else -> "website ${place.name}"
        }
        val steps = when {
            maxSteps == Int.MAX_VALUE -> "$step"
            step <= maxSteps -> "$step of at most $maxSteps"
            else -> "used up (limit $maxSteps steps)"
        }
        val at = Instant.ofEpochMilli(nowMs).atZone(zone)
        val lines = listOfNotNull(
            "Current place: $where", "Step: $steps", "Local time: ${TIME.format(at)} ${at.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}", pending,
            userWords?.let(::excerpt)?.let { "Write to the user in the language of their latest message: \"$it\"" },
        )
        return Part.Text(Envelope.of(ContextKind.RuntimeState, "runtime", lines.joinToString("\n")))
    }

    private fun about(e: KnowledgeEntry, note: String, withLinks: Boolean): Piece {
        val app = e.packages.firstOrNull()
        val pages = if (withLinks) e.links.map { l -> "- ${l.name}: ${l.uri}" + l.packageName?.let { " (package $it)" }.orEmpty() } else emptyList()
        val web = if (withLinks && app != null && e.webDomains.isNotEmpty()) WEB_LINKS.replace("{{domains}}", e.webDomains.joinToString(", ")).replace("{{package}}", app) else null
        fun block(header: String, lines: List<String>) = if (lines.isEmpty()) null else lines.joinToString("\n", "$header\n")
        val tail = listOfNotNull(block(LINKS_HEADER, pages), web, block(COMMANDS_HEADER, e.commands.map { SiteCommandFile.line(it) }))
        return Piece(
            if (e.surface == Surface.Web) ContextKind.SiteKnowledge else ContextKind.AppKnowledge,
            listOfNotNull(e.display, app ?: e.domains.firstOrNull()).joinToString(" · "),
            e.body.orEmpty(), head = if (note.isEmpty()) "" else "$note\n", tail = tail.joinToString("") { "\n\n$it" },
            limit = budget.knowledgeItem, hint = KNOWLEDGE_TRUNCATED_HINT, entry = e,
        )
    }

    /** What each piece becomes. One that is not in the result had no room. The most important ones choose first. */
    private fun fit(pieces: List<Piece>): Map<Piece, Piece> {
        val out = HashMap<Piece, Piece>()
        for (piece in pieces.sortedBy { ROOM_ORDER.indexOf(it.kind) }) {
            val layer = piece.kind.layer
            if (layer == ContextLayer.Runtime) { out[piece] = piece; continue }
            val p = piece.capped()
            val room = minOf((budget.layers[layer] ?: Int.MAX_VALUE) - (used[layer] ?: 0), budget.total - used.values.sum())
            // A task without the user's own notes, or without its skills, is worse than one that is a little too long.
            val needed = layer == ContextLayer.Task || layer == ContextLayer.Skills
            val fitted = p.within(room, budget.minKeep) ?: p.takeIf { needed } ?: continue
            used.merge(layer, fitted.size, Int::plus)
            out[piece] = fitted
        }
        return out
    }

    companion object {
        const val COMMANDS_HEADER = "Site commands for this site (they run read-only on the current page; call one by name with web_run_site_command; if the page is not the right one, open that page first):"
        const val LINKS_HEADER = "Pages phone_open_link can open directly (after opening one, look at the screen before acting):"
        const val WEB_LINKS = "Web links: an https link on {{domains}} (the service's own website) can open straight in this app with " +
            "phone_open_link and package {{package}}, written the way the website itself shows it, e.g. its search, item, profile or channel page. " +
            "This is often faster than tapping through the app. If it returns link_unresolved, the app does not take that link: navigate in the app instead."
        const val CLIPPED_HINT = "…(truncated)"
        const val MINIAPPS_SOURCE = "mini apps"
        private const val EXCERPT_CHARS = 60
        private val SPACES = Regex("\\s+")
        private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
        private val ROOM_ORDER = listOf(
            ContextKind.Memory, ContextKind.PriorTurns, ContextKind.Observed, ContextKind.DeskNote, ContextKind.TaskSource, ContextKind.MiniApps,
            ContextKind.AppKnowledge, ContextKind.SiteKnowledge, ContextKind.SkillsIndex,
        )

        /** The first words of the user, to show their language. */
        internal fun excerpt(words: String): String? {
            val flat = words.trim().replace(SPACES, " ")
            return if (flat.length > EXCERPT_CHARS) flat.takeWhole(EXCERPT_CHARS).trimEnd() + "…" else flat.ifEmpty { null }
        }

        @Suppress("UNUSED_PARAMETER")
        fun miniAppIndex(apps: List<IndexApp>, task: String, nowMs: Long, bound: String? = null): String? =
            MiniAppIndex.render(apps, task, nowMs, wrap = { envelope(ContextKind.MiniApps, MINIAPPS_SOURCE, it) })

        fun envelope(kind: ContextKind, source: String, body: String): String = Envelope.of(kind, source, body)
        internal fun escapeBody(body: String): String = Envelope.closed(body)
        fun kindOf(m: Message): ContextKind? = Envelope.kindOf(m)
        fun kindOf(text: String): ContextKind? = Envelope.kindOf(text)
        fun bodyOf(m: Message): String? = Envelope.bodyOf(m)
        fun sourceOf(m: Message): String? = Envelope.sourceOf(m)

        private fun isState(p: Part) = p is Part.Text && Envelope.kindOf(p.text) == ContextKind.RuntimeState
        fun withoutRuntimeState(m: Message): Message = if (m.parts.any(::isState)) m.copy(parts = m.parts.filterNot(::isState)) else m
    }
}
