package com.shlok.ezer.core.engine.teach

import com.shlok.ezer.core.engine.knowledge.FrontMatter
import com.shlok.ezer.core.engine.memory.SensitiveFilter
import com.shlok.ezer.core.engine.skills.PersonalSkill
import com.shlok.ezer.core.engine.skills.PersonalSkills
import com.shlok.ezer.core.engine.skills.SkillDrafter
import com.shlok.ezer.core.engine.skills.SkillStatus
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.prompt.Prompts
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val TEACH_MAIN_DISPLAY: Int = 0

private const val MAX_STEPS = 24
private const val CLICK_DEDUP_MS = 400L
private const val SCROLL_MERGE_MS = 1_000L
private const val TYPE_MERGE_MS = 2_000L
private const val WINDOW_MERGE_MS = 800L
private const val GOAL_MAX = 200
private const val NOTE_MAX = 200
private const val DISPLAY_MAX = 24
private const val DESC_MAX = 80
private const val MAX_APPS = 8

private val GENERIC_CLASS = setOf(
    "FrameLayout",
    "LinearLayout",
    "RelativeLayout",
    "View",
    "ViewGroup",
    "DecorView",
    "PopupDecorView",
)

@Serializable
enum class TeachPhase {
    Idle,
    Ready,
    Recording,
    Paused,
    Reviewing,
    Drafting,
    Interrupted,
    Saved;

    fun blocksTasks(): Boolean = this == Recording || this == Paused
    fun collects(): Boolean = this == Recording
}

enum class TeachEventKind {
    Click,
    LongClick,
    Text,
    Scroll,
    Window,
}

@Serializable
enum class TeachKind {
    Click,
    LongClick,
    Type,
    Scroll,
    Window,
}

data class TeachObservation(
    val atMs: Long,
    val kind: TeachEventKind,
    val packageName: String?,
    val className: String?,
    val title: String?,
    val text: String?,
    val description: String?,
    val viewId: String?,
    val password: Boolean,
    val displayId: Int,
)

@Serializable
data class TeachStep(
    val id: Int,
    val atMs: Long,
    val packageName: String?,
    val window: String?,
    val kind: TeachKind,
    val nodeName: String?,
    val viewId: String?,
    val insufficient: Boolean,
    val sensitiveOmitted: Boolean,
    val needsClarification: Boolean,
    val correction: String? = null,
    val explanation: String? = null,
)

@Serializable
data class TeachSession(
    val id: String,
    val goal: String,
    val phase: TeachPhase,
    val steps: List<TeachStep> = emptyList(),
    val truncated: Boolean = false,
    val draftId: String? = null,
    val updatedAt: Long = 0L,
    val acceptedName: String? = null,
    val byModel: Boolean? = null,
) {
    fun step(id: Int): TeachStep? = steps.firstOrNull { it.id == id }
}

sealed interface TeachEdit {
    data class Ok(val session: TeachSession) : TeachEdit
    data object Secret : TeachEdit
    data object Missing : TeachEdit
}

private sealed interface Note {
    data class Ok(val text: String?) : Note
    data object Secret : Note
}

fun teachGoalAccepted(goal: String): Boolean {
    val trimmed = goal.trim()
    return trimmed.length in 1..GOAL_MAX && SensitiveFilter.hit(trimmed) == null
}

/** One step in words, for the user, the model and the skill. Typed text is never part of it. */
fun teachLine(step: TeachStep): String {
    val target = (step.nodeName ?: step.viewId)?.let { "\"$it\"" }
    val observed = when (step.kind) {
        TeachKind.Click -> if (target == null) "Tapped once, no reliable UI node" else "Tapped $target"
        TeachKind.LongClick -> if (target == null) "Long-pressed once, no reliable UI node" else "Long-pressed $target"
        TeachKind.Type -> when {
            step.sensitiveOmitted -> "Typed into a protected input field (not saved)"
            target == null -> "Typed text into an unnamed input field (text not saved)"
            else -> "Typed text into $target (text not saved)"
        }
        TeachKind.Scroll -> "Scrolled"
        TeachKind.Window -> if (step.window == null) "Switched screens, no reliable window info" else "Switched to \"${step.window}\""
    }
    val place = when (step.kind) {
        TeachKind.Window -> step.packageName.orEmpty()
        else -> listOfNotNull(step.window, step.packageName).joinToString(" · ").ifBlank { "unknown screen" }
    }
    return "[Observed] $observed" + (if (place.isBlank()) "" else " ($place)") +
        (if (step.insufficient) ". Not enough information to write this as a coordinate action" else "") +
        step.correction?.let { ". [You changed it to] $it" }.orEmpty() +
        step.explanation?.let { ". [You explained] $it" }.orEmpty()
}

object TeachTrace {
    fun reduce(session: TeachSession, event: TeachObservation, ownPackage: String): TeachSession {
        if (!session.phase.collects()) return session
        if (event.displayId != TEACH_MAIN_DISPLAY) return session
        val pkg = event.packageName?.trim()?.takeIf { it.isNotEmpty() } ?: return session
        if (pkg == ownPackage) return session

        // Nothing of a password field is looked at, not even its name.
        val seen = if (event.password) event.copy(className = null, title = null, text = null, description = null, viewId = null) else event
        val step = step(session, seen, pkg)
        val last = session.steps.lastOrNull()
        return when {
            last != null && isSame(last, step) -> session.copy(steps = session.steps.dropLast(1) + joined(last, step), updatedAt = event.atMs)
            session.steps.size >= MAX_STEPS -> session.copy(truncated = true, updatedAt = event.atMs)
            else -> session.copy(steps = session.steps + step, updatedAt = event.atMs)
        }
    }

    private fun step(session: TeachSession, event: TeachObservation, pkg: String): TeachStep {
        val kind = when (event.kind) {
            TeachEventKind.Click -> TeachKind.Click
            TeachEventKind.LongClick -> TeachKind.LongClick
            TeachEventKind.Text -> TeachKind.Type
            TeachEventKind.Scroll -> TeachKind.Scroll
            TeachEventKind.Window -> TeachKind.Window
        }
        // Some apps repeat what was typed as the field's description, name or even window title.
        val typed = event.text.takeIf { kind == TeachKind.Type }
        val secret = typed?.takeIf { SensitiveFilter.hit(it) != null }
        val window = shown(event.title, secret) ?: shown(specificClass(event.className), secret)
        val name = when (kind) {
            TeachKind.Type -> shown(event.description, typed)
            TeachKind.Window -> null
            else -> shown(event.description, null) ?: shown(event.text, null)
        }
        val viewId = shown(event.viewId?.substringAfterLast('/'), typed)
        val thin = when (kind) {
            TeachKind.Scroll -> false
            TeachKind.Window -> window == null
            else -> name == null && viewId == null
        }
        val hidden = event.password || secret != null ||
            (kind != TeachKind.Type && name == null && event.text != null && SensitiveFilter.hit(event.text) != null)
        return TeachStep(
            id = (session.steps.maxOfOrNull { it.id } ?: 0) + 1,
            atMs = event.atMs,
            packageName = pkg,
            window = window,
            kind = kind,
            nodeName = name,
            viewId = viewId,
            insufficient = thin,
            sensitiveOmitted = hidden,
            needsClarification = thin,
        )
    }

    /** One action often comes as several events. */
    private fun isSame(last: TeachStep, next: TeachStep): Boolean {
        if (last.kind != next.kind || last.packageName != next.packageName) return false
        val sameField = last.viewId == next.viewId && last.nodeName == next.nodeName
        val sameWindow = last.window == next.window
        val (same, within) = when (last.kind) {
            TeachKind.Scroll -> sameWindow to SCROLL_MERGE_MS
            TeachKind.Window -> sameWindow to WINDOW_MERGE_MS
            TeachKind.Type -> sameField to TYPE_MERGE_MS
            TeachKind.Click, TeachKind.LongClick -> sameField to CLICK_DEDUP_MS
        }
        return same && next.atMs - last.atMs in 0..within
    }

    private fun joined(last: TeachStep, next: TeachStep): TeachStep = last.copy(
        atMs = next.atMs,
        window = last.window ?: next.window,
        nodeName = last.nodeName ?: next.nodeName,
        viewId = last.viewId ?: next.viewId,
        sensitiveOmitted = last.sensitiveOmitted || next.sensitiveOmitted,
    )

    fun remove(session: TeachSession, id: Int): TeachSession {
        val next = session.steps.filterNot { it.id == id }
        return if (next.size == session.steps.size) session else session.copy(steps = next)
    }

    fun redactStored(session: TeachSession): TeachSession {
        val nextSteps = session.steps.map { step ->
            if (!step.sensitiveOmitted) {
                step
            } else {
                val insufficient = step.kind != TeachKind.Scroll
                step.copy(
                    window = null,
                    nodeName = null,
                    viewId = null,
                    insufficient = insufficient,
                    needsClarification = insufficient,
                )
            }
        }
        return session.copy(steps = nextSteps)
    }

    fun annotate(session: TeachSession, id: Int, correction: String?, explanation: String?): TeachEdit {
        val idx = session.steps.indexOfFirst { it.id == id }
        if (idx < 0) return TeachEdit.Missing
        val c = when (val r = cleanNote(correction)) {
            Note.Secret -> return TeachEdit.Secret
            is Note.Ok -> r.text
        }
        val e = when (val r = cleanNote(explanation)) {
            Note.Secret -> return TeachEdit.Secret
            is Note.Ok -> r.text
        }
        val old = session.steps[idx]
        val updated = old.copy(correction = c, explanation = e)
        val steps = session.steps.toMutableList().also { it[idx] = updated }
        return TeachEdit.Ok(session.copy(steps = steps))
    }
}

object TeachSkill {
    const val SOURCE: String = "demonstrated"
    const val PREFIX: String = "teach:"
    const val NOT_TRIAL_RUN: String = "Ezer has not completed a successful trial run yet."
    const val NOT_ABSENT: String = "An entry point this demonstration did not reach is not proof that it does not exist."
    const val STOP_IF_UNMATCHED: String =
        "If the current screen does not show the entry point or preconditions written above, stop applying this skill and fall back to normal inspection and asking."
    const val USE_NOTE: String =
        "[Demonstrated, not trial-run. Ezer has not successfully replayed this. Apply it only when the current screen matches the entrance and preconditions written below. If they do not match, stop using this skill and explore or ask. An entrance that was not used in the demonstration is not evidence that it does not exist.]"
    const val INDEX_NOTE: String = "[demonstrated, not trial-run; stop if the screen does not match] "
    val ID: Regex = Regex("[a-f0-9]{32}")

    fun sessionId(learnedFrom: String?): String? {
        if (learnedFrom == null || !learnedFrom.startsWith(PREFIX)) return null
        val id = learnedFrom.removePrefix(PREFIX)
        return id.takeIf { ID.matches(it) }
    }

    fun isDemonstrated(skill: PersonalSkill): Boolean =
        skill.source == SOURCE || FrontMatter.parse(skill.markdown).first["source"] == SOURCE

    fun retiresTrace(skill: PersonalSkill, traceId: String): Boolean =
        isDemonstrated(skill) && sessionId(skill.learnedFrom) == traceId
}

object TeachWatch {
    fun allowsCollecting(controlVisible: Boolean): Boolean = controlVisible

    fun afterControlLost(phase: TeachPhase): TeachPhase =
        if (phase == TeachPhase.Recording || phase == TeachPhase.Paused) TeachPhase.Interrupted else phase
}

object TeachDraft {
    data class Result(val skill: PersonalSkill, val byModel: Boolean)

    private val TRIAL_CLAIM = Regex("trial run (?:succeeded|was successful|passed)", RegexOption.IGNORE_CASE)

    private val RULES = listOf(
        "Going home, finding the icon and tapping the app are only what a human does: Ezer opens the app directly, so do not write about the home screen or icons.",
        "Opening the browser, tapping the address bar, typing and tapping search: write it as \"open <link> directly\" or \"search on <site>\"; the link and keywords come from the request at use time and were not saved in the demonstration.",
        "Tapping an input, typing and submitting: merge into one step \"type <content> and submit\".",
        "Only write the entry points, specific buttons, options, criteria and stop conditions that actually decide the outcome; leave out waiting, repeated scrolling and pointless back steps.",
    )

    fun request(session: TeachSession, route: TeachRoute): String = buildString {
        appendLine("Goal: ${plain(session.goal)}")
        appendLine("This is the folded route from a single human demonstration. Actions that only happen because a human is driving, such as going to the home screen, finding icons or opening the browser, have been left out.")
        for (app in route.apps) appendLine("App: ${app.label} (${app.packageName})" + if (app.browser) ", the default browser on this phone" else "")
        if (route.folded.isNotEmpty()) appendLine("Skipped thanks to Ezer's direct-open abilities: ${route.folded.joinToString("; ")}")
        appendLine("Rules for tidying up:")
        RULES.forEach { appendLine("- $it") }
        appendLine("Typed text was not saved. Do not invent coordinates, passwords, verification codes or payment details.")
        appendLine("Every step comes from the same demonstration. The only sources are what was observed, what you changed, and what you explained. Do not infer that an unwritten entry point does not exist.")
        if (session.truncated) appendLine("There were many steps; only the first ${session.steps.size} were kept.")
        append(numbered(route))
        if (session.steps.none { it.needsClarification }) appendLine("No steps need further explanation from the user.")
    }

    private fun numbered(route: TeachRoute) = route.steps.withIndex().joinToString("") { (i, step) -> "${i + 1}. ${step.text}\n" }

    /** The skill without a model: only what was seen and what the user said about it. */
    fun assemble(session: TeachSession, route: TeachRoute, name: String): String {
        val goal = session.goal
        val start = route.apps.firstOrNull()?.let { "Ezer opens ${it.label} (${it.packageName}) directly." } ?: "No usable app entry point was recorded this time."
        val thin = session.steps.count { it.insufficient }
        val lines = buildList {
            add("---")
            add("name: $name")
            add("display: ${yaml(goal.ifBlank { "Demonstration" }.takeWhole(DISPLAY_MAX))}")
            add("description: ${yaml(goal.ifBlank { "Entry point and approach recorded from a human demonstration" }.takeWhole(DESC_MAX))}")
            add("apps: [${route.apps.map { it.packageName }.distinct().take(MAX_APPS).joinToString { "\"$it\"" }}]")
            add("aliases: []")
            add("source: ${TeachSkill.SOURCE}")
            add("learned_from: ${TeachSkill.PREFIX}${session.id}")
            add("---")
            add("## Entry point")
            add("Applies to: ${plain(goal)}")
            add("$start Only screens that actually appeared this time count as preconditions.")
            session.steps.mapNotNull { it.explanation }.forEach { add("[You explained] $it") }
            add("There are only three kinds of source: observed, explained by you, and marked as a guess. This was assembled on device from the demonstrated route with no extra guessing.")
            add("## Steps")
            add(numbered(route).trimEnd().ifEmpty { "(No readable steps were recorded)" })
            add("These are entry-point hints and an approach, not a coordinate macro.")
            add(TeachSkill.NOT_ABSENT)
            add("## Common pitfalls")
            add(if (thin == 0) "Every recorded step has a UI name or window." else "$thin step(s) lack enough information and cannot be rewritten as a tap at a coordinate.")
            if (session.truncated) add("Later actions were not recorded one by one.")
            add(TeachSkill.NOT_ABSENT)
            add("## What counts as done (evidence)")
            session.steps.lastOrNull()?.let { add("[Observed] The demonstration ended on ${it.packageName.orEmpty()} ${it.window.orEmpty()}.") }
            add(TeachSkill.NOT_TRIAL_RUN)
            add("## When to stop and hand over to the user")
            add(TeachSkill.STOP_IF_UNMATCHED)
            add("Stop and hand over to the user before paying, sending or placing an order.")
        }
        return ensureCaveats(lines.joinToString("\n"))
    }

    /** What a demonstration cannot prove is always said, whoever wrote the skill. */
    fun ensureCaveats(markdown: String): String {
        val withAbsent = with(markdown, TeachSkill.NOT_ABSENT, before = "What counts as done")
        val withTrial = with(withAbsent, TeachSkill.NOT_TRIAL_RUN, before = "When to stop and hand over to the user")
        return with(withTrial, TeachSkill.STOP_IF_UNMATCHED, before = null)
    }

    private fun with(markdown: String, line: String, before: String?): String {
        if (line in markdown) return markdown
        val lines = markdown.lines()
        val at = lines.indexOfFirst { it.trimStart().startsWith("##") && before != null && it.trimStart(' ', '\t', '#').startsWith(before) }
        return if (at < 0) markdown.trimEnd() + "\n" + line else (lines.take(at) + line + lines.drop(at)).joinToString("\n")
    }

    /** A demonstration is no trial run, so a text that claims one is only kept when it says the truth as well. */
    fun acceptsModel(markdown: String): Boolean = markdown.isNotBlank() && SensitiveFilter.hit(markdown) == null &&
        (TeachSkill.NOT_TRIAL_RUN in markdown || !TRIAL_CLAIM.containsMatchIn(markdown))

    /** Null when nothing was done that could be written down, or the goal must not be saved. */
    suspend fun draft(
        session: TeachSession,
        route: TeachRoute,
        model: ChatModel?,
        toolNames: Set<String>,
        scriptTool: String?,
        runnableScripts: Set<String>,
        taken: (String) -> Boolean,
        now: Long,
    ): Result? {
        if (route.steps.all { it.kind == null } || !teachGoalAccepted(session.goal)) return null
        val name = freshName(session.id, taken)
        fun signed(markdown: String): String? {
            val named = PersonalSkills.withField(PersonalSkills.withName(markdown, name), "source", TeachSkill.SOURCE)
            return PersonalSkills.withField(named, "learned_from", TeachSkill.PREFIX + session.id)
                .takeIf { SkillDrafter.validate(it, toolNames, scriptTool, runnableScripts) == null }
        }
        val written = model?.let { ask(it, session, route) }
            ?.let { PersonalSkills.withoutField(SkillDrafter.stripFence(it), "updates") }
            ?.takeIf(::acceptsModel)
            ?.let { signed(ensureCaveats(it)) }
        val markdown = written ?: signed(assemble(session, route, name)) ?: return null
        val skill = PersonalSkill(
            name = name,
            markdown = markdown,
            status = SkillStatus.pending,
            learnedFrom = TeachSkill.PREFIX + session.id,
            replacesDraftOf = null,
            createdAt = now,
            outcomes = emptyList(),
            source = TeachSkill.SOURCE,
        )
        return Result(skill, byModel = written != null)
    }

    private suspend fun ask(model: ChatModel, session: TeachSession, route: TeachRoute): String? = try {
        val message = Message(Role.User, listOf(Part.Text(request(session, route))), Author.Ezer)
        val reply = model.complete(Prompts.role("teach_skill"), listOf(message), emptyList())
        reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }.trim().ifEmpty { null }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun freshName(id: String, taken: (String) -> Boolean): String {
        val stem = "demo-" + id.take(8)
        return (sequenceOf(stem) + generateSequence(2) { it + 1 }.map { "$stem-$it" }).first { !taken(it) }
    }
}

object TeachCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(session: TeachSession): String = json.encodeToString(TeachSession.serializer(), session)
    fun decode(text: String): TeachSession = json.decodeFromString(TeachSession.serializer(), text)
}

object TeachPublish {
    fun toPending(store: PersonalSkills, id: String, skill: PersonalSkill) {
        require(skill.status == SkillStatus.pending) { "Demonstrated skills must be published as pending" }
        require(TeachSkill.isDemonstrated(skill)) { "Skill source must be demonstrated" }
        require(TeachSkill.sessionId(skill.learnedFrom) != null) { "Skill must have a valid 32-hex teach: session id" }
        store.putPending(id, skill)
    }
}

private fun cleanNote(raw: String?): Note {
    val text = raw?.trim().orEmpty()
    return if (SensitiveFilter.hit(text) != null) Note.Secret else Note.Ok(text.takeWhole(NOTE_MAX).ifEmpty { null })
}

private const val SHOWN_MAX = 80
private const val TELLING = 4

/** A name from the screen, or null when it says nothing, is private, or repeats [typed]. */
private fun shown(value: String?, typed: String?): String? {
    val text = value?.trim()?.replace('\n', ' ')?.takeWhole(SHOWN_MAX).orEmpty()
    val repeats = typed != null && typed.length >= TELLING && typed in text
    return text.takeIf { it.isNotEmpty() && !repeats && SensitiveFilter.hit(it) == null }
}

private fun specificClass(name: String?): String? = name?.substringAfterLast('.')?.takeIf { it.isNotEmpty() && it !in GENERIC_CLASS }

private fun plain(text: String) = text.replace('`', '\'').replace(Regex("\\s+"), " ").trim()

private fun yaml(text: String) = "\"" + plain(text).replace("\\", "\\\\").replace('"', '\'') + "\""
