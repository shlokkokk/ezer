package com.shlok.ezer.core.engine.teach

import com.shlok.ezer.core.engine.memory.SensitiveFilter
import com.shlok.ezer.core.engine.skills.PersonalSkill
import com.shlok.ezer.core.engine.skills.PersonalSkills
import com.shlok.ezer.core.engine.skills.SkillDrafter
import com.shlok.ezer.core.engine.skills.SkillStatus
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.prompt.Prompts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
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

fun teachLine(step: TeachStep): String = buildString {
    val observed = when (step.kind) {
        TeachKind.Click -> step.nodeName?.let { "Tapped \"$it\"" } ?: "Tapped"
        TeachKind.LongClick -> step.nodeName?.let { "Long-pressed \"$it\"" } ?: "Long-pressed"
        TeachKind.Type -> step.nodeName?.let { "Typed text into \"$it\"" } ?: "Typed text"
        TeachKind.Scroll -> "Scrolled"
        TeachKind.Window -> step.window?.let { "Switched to \"$it\"" } ?: "Switched screens"
    }
    append("[Observed] ")
    append(observed)
    val place = listOfNotNull(
        step.packageName?.takeIf { it.isNotBlank() },
        step.window?.takeIf { it.isNotBlank() && step.kind != TeachKind.Window },
    ).joinToString(" / ")
    if (place.isNotEmpty()) {
        append(" (")
        append(place)
        append(")")
    }
    if (step.insufficient) {
        append(". Not enough information to write this as a coordinate action")
    }
    step.correction?.takeIf { it.isNotBlank() }?.let {
        append(". [You changed it to] ")
        append(it)
    }
    step.explanation?.takeIf { it.isNotBlank() }?.let {
        append(". [You explained] ")
        append(it)
    }
}

object TeachTrace {
    fun reduce(session: TeachSession, event: TeachObservation, ownPackage: String): TeachSession {
        if (!session.phase.collects()) return session
        if (event.displayId != TEACH_MAIN_DISPLAY) return session
        val pkg = event.packageName?.trim()?.takeIf { it.isNotEmpty() } ?: return session
        if (pkg == ownPackage) return session

        val kind = when (event.kind) {
            TeachEventKind.Click -> TeachKind.Click
            TeachEventKind.LongClick -> TeachKind.LongClick
            TeachEventKind.Text -> TeachKind.Type
            TeachEventKind.Scroll -> TeachKind.Scroll
            TeachEventKind.Window -> TeachKind.Window
        }

        val sensitive = event.password
        val className = if (sensitive) null else event.className
        val title = if (sensitive) null else event.title
        val text = if (sensitive) null else event.text
        val description = if (sensitive) null else event.description
        val viewId = if (sensitive) null else event.viewId?.trim()?.takeIf { it.isNotEmpty() }

        val window = if (sensitive) {
            null
        } else {
            plain(title) ?: specificClass(className)
        }

        // Never store typed text even when password is false.
        val rawNodeName = when {
            sensitive -> null
            kind == TeachKind.Type -> plain(description)
            kind == TeachKind.Window -> null
            else -> plain(text) ?: plain(description)
        }
        val nodeName = rawNodeName?.takeIf { SensitiveFilter.hit(it) == null }
        val redactedNode = rawNodeName != null && nodeName == null
        val safeViewId = viewId?.takeIf { SensitiveFilter.hit(it) == null }
        val redactedId = viewId != null && safeViewId == null
        val safeWindow = window?.takeIf { SensitiveFilter.hit(it) == null }
        val redactedWindow = window != null && safeWindow == null
        val sensitiveOmitted = sensitive || redactedNode || redactedId || redactedWindow

        val last = session.steps.lastOrNull()
        if (last != null && canMerge(last, kind, pkg, safeWindow, nodeName, safeViewId, event.atMs)) {
            val mergedNode = last.nodeName ?: nodeName
            val mergedId = last.viewId ?: safeViewId
            val mergedWindow = last.window ?: safeWindow
            val mergedSensitive = last.sensitiveOmitted || sensitiveOmitted
            val stillEmpty = mergedNode == null && mergedId == null
            val mergedInsufficient = if (kind == TeachKind.Scroll || kind == TeachKind.Window) {
                false
            } else if (last.nodeName == null && last.viewId == null) {
                stillEmpty || mergedSensitive
            } else {
                last.insufficient
            }
            val mergedNeedsClarification = if (kind == TeachKind.Scroll || kind == TeachKind.Window) {
                false
            } else if (last.nodeName == null && last.viewId == null) {
                stillEmpty || mergedSensitive
            } else {
                last.needsClarification
            }
            val updated = last.copy(
                atMs = event.atMs,
                window = mergedWindow,
                nodeName = mergedNode,
                viewId = mergedId,
                sensitiveOmitted = mergedSensitive,
                insufficient = mergedInsufficient,
                needsClarification = mergedNeedsClarification,
            )
            return session.copy(
                steps = session.steps.dropLast(1) + updated,
                updatedAt = event.atMs,
            )
        }

        if (session.steps.size >= MAX_STEPS) {
            return session.copy(truncated = true, updatedAt = event.atMs)
        }

        val insufficient = when (kind) {
            TeachKind.Scroll, TeachKind.Window -> false
            else -> sensitiveOmitted || (nodeName == null && safeViewId == null)
        }
        val nextId = (session.steps.maxOfOrNull { it.id } ?: 0) + 1
        val step = TeachStep(
            id = nextId,
            atMs = event.atMs,
            packageName = pkg,
            window = safeWindow,
            kind = kind,
            nodeName = nodeName,
            viewId = safeViewId,
            insufficient = insufficient,
            sensitiveOmitted = sensitiveOmitted,
            needsClarification = insufficient,
        )
        return session.copy(steps = session.steps + step, updatedAt = event.atMs)
    }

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

    private fun canMerge(
        last: TeachStep,
        kind: TeachKind,
        pkg: String,
        window: String?,
        nodeName: String?,
        viewId: String?,
        atMs: Long,
    ): Boolean {
        if (last.kind != kind || last.packageName != pkg) return false
        val gap = atMs - last.atMs
        if (gap < 0L) return false
        return when (kind) {
            TeachKind.Scroll -> gap <= SCROLL_MERGE_MS && last.window == window
            TeachKind.Window -> gap <= WINDOW_MERGE_MS && last.window == window
            TeachKind.Type -> gap <= TYPE_MERGE_MS && last.viewId == viewId && last.nodeName == nodeName
            TeachKind.Click, TeachKind.LongClick -> gap <= CLICK_DEDUP_MS && last.viewId == viewId && last.nodeName == nodeName
        }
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
        skill.source == SOURCE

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
    private val NON_NAME = Regex("[^a-z0-9]+")

    fun request(session: TeachSession, route: TeachRoute): String = buildString {
        appendLine("Goal: ${session.goal}")
        if (route.apps.isNotEmpty()) {
            appendLine("Apps: ${route.apps.joinToString { "${it.label} (${it.packageName})" }}")
        }
        if (route.folded.isNotEmpty()) {
            appendLine("Skipped thanks to Ezer's direct-open abilities:")
            route.folded.forEach { appendLine("- $it") }
        }
        appendLine("Steps:")
        if (route.steps.isNotEmpty()) {
            route.steps.forEachIndexed { i, step ->
                appendLine("${i + 1}. [${step.app}] ${step.text}")
            }
        } else {
            session.steps.forEachIndexed { i, step ->
                appendLine("${i + 1}. ${teachLine(step)}")
            }
        }
    }.trimEnd()

    fun assemble(session: TeachSession, route: TeachRoute, name: String): String {
        val display = takeWhole(session.goal.trim(), DISPLAY_MAX).ifEmpty { name }
        val desc = takeWhole(session.goal.trim(), DESC_MAX).ifEmpty { "Demonstrated task" }
        val apps = route.apps.map { it.packageName }.distinct().take(MAX_APPS)
        val body = buildString {
            appendLine("---")
            appendLine("name: ${yaml(name)}")
            appendLine("display: ${yaml(display)}")
            appendLine("description: ${yaml(desc)}")
            appendLine("apps: [${apps.joinToString(", ") { yaml(it) }}]")
            appendLine("aliases: []")
            appendLine("source: ${TeachSkill.SOURCE}")
            appendLine("learned_from: ${TeachSkill.PREFIX}${session.id}")
            appendLine("---")
            appendLine("## Entry point")
            val firstApp = route.apps.firstOrNull()?.label
            if (firstApp != null) {
                appendLine("Observed: start in $firstApp.")
            } else {
                appendLine("Observed: start from the screen where the demonstration began.")
            }
            appendLine()
            appendLine("## Steps")
            if (route.steps.isNotEmpty()) {
                route.steps.forEachIndexed { i, step ->
                    appendLine("${i + 1}. Observed (${step.app}): ${step.text}")
                }
            } else if (session.steps.isNotEmpty()) {
                session.steps.forEachIndexed { i, step ->
                    appendLine("${i + 1}. ${teachLine(step)}")
                }
            } else {
                appendLine("1. No concrete steps were recorded.")
            }
            appendLine()
            appendLine("## Common pitfalls")
            appendLine(TeachSkill.NOT_ABSENT)
            appendLine()
            appendLine("## What counts as done (evidence)")
            appendLine("Verify on screen that the goal is satisfied: ${session.goal.trim()}.")
            appendLine(TeachSkill.NOT_TRIAL_RUN)
            appendLine()
            appendLine("## When to stop and hand over to the user")
            appendLine(TeachSkill.STOP_IF_UNMATCHED)
            appendLine("Hand payments, sending, and ordering to the user.")
        }.trimEnd()
        return ensureCaveats(body)
    }

    fun ensureCaveats(markdown: String): String {
        var out = markdown.trimEnd()
        if (!out.contains(TeachSkill.NOT_ABSENT)) {
            val doneHeader = "## What counts as done"
            val idx = out.indexOf(doneHeader)
            out = if (idx >= 0) {
                out.substring(0, idx).trimEnd() + "\n\n" + TeachSkill.NOT_ABSENT + "\n\n" + out.substring(idx)
            } else {
                "$out\n\n${TeachSkill.NOT_ABSENT}"
            }
        }
        if (!out.contains(TeachSkill.NOT_TRIAL_RUN)) {
            val stopHeader = "## When to stop and hand over to the user"
            val idx = out.indexOf(stopHeader)
            out = if (idx >= 0) {
                out.substring(0, idx).trimEnd() + "\n\n" + TeachSkill.NOT_TRIAL_RUN + "\n\n" + out.substring(idx)
            } else {
                "$out\n\n${TeachSkill.NOT_TRIAL_RUN}"
            }
        }
        if (!out.contains(TeachSkill.STOP_IF_UNMATCHED)) {
            out = "$out\n\n${TeachSkill.STOP_IF_UNMATCHED}"
        }
        return out
    }

    fun acceptsModel(markdown: String): Boolean {
        if (markdown.isBlank()) return false
        if (TRIAL_CLAIM.containsMatchIn(markdown)) return false
        if (SensitiveFilter.hit(markdown) != null) return false
        return true
    }

    suspend fun draft(
        session: TeachSession,
        route: TeachRoute,
        model: ChatModel?,
        toolNames: Set<String>,
        scriptTool: String?,
        existingNames: Set<String>,
        taken: (String) -> Boolean,
        now: Long,
    ): Result {
        val name = freshName(session.id, existingNames, taken)
        val modelMd = if (model != null) ask(model, session, route) else null
        val acceptedModelMd = modelMd
            ?.let { SkillDrafter.stripFence(it).trim() }
            ?.takeIf { acceptsModel(it) }
            ?.let { PersonalSkills.withName(it, name) }
            ?.let { PersonalSkills.withField(it, "source", TeachSkill.SOURCE) }
            ?.let { PersonalSkills.withField(it, "learned_from", "${TeachSkill.PREFIX}${session.id}") }
            ?.let { ensureCaveats(it) }
            ?.takeIf { acceptsModel(it) && SkillDrafter.validate(it, toolNames, scriptTool) == null }

        val byModel = acceptedModelMd != null
        val markdown = acceptedModelMd ?: assemble(session, route, name)
        val skill = PersonalSkill(
            name = name,
            markdown = markdown,
            status = SkillStatus.pending,
            learnedFrom = "${TeachSkill.PREFIX}${session.id}",
            replacesDraftOf = null,
            createdAt = now,
            outcomes = emptyList(),
            source = TeachSkill.SOURCE,
        )
        return Result(skill = skill, byModel = byModel)
    }

    private const val MODEL_TIMEOUT_MS = 60_000L

    private suspend fun ask(model: ChatModel, session: TeachSession, route: TeachRoute): String? {
        return try {
            val system = Prompts.role("teach_skill")
            val user = Message(Role.User, listOf(Part.Text(request(session, route))), com.shlok.ezer.core.model.Author.Ezer)
            val reply = withTimeoutOrNull(MODEL_TIMEOUT_MS) {
                model.complete(system, listOf(user), emptyList())
            } ?: return null
            reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }.trim().ifEmpty { null }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun freshName(id: String, existingNames: Set<String>, taken: (String) -> Boolean): String {
        val clean = id.lowercase().replace(NON_NAME, "").ifEmpty { "00000000" }
        val stem = "demo-${clean.take(8)}"
        if (stem !in existingNames && !taken(stem)) return stem
        for (n in 2..50) {
            val candidate = "$stem-$n"
            if (candidate !in existingNames && !taken(candidate)) return candidate
        }
        return "$stem-50"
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
        require(skill.source == TeachSkill.SOURCE) { "Skill source must be demonstrated" }
        require(TeachSkill.sessionId(skill.learnedFrom) != null) { "Skill must have a valid 32-hex teach: session id" }
        store.putPending(id, skill)
    }
}

private fun cleanNote(raw: String?): Note {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return Note.Ok(null)
    val clipped = takeWhole(trimmed, NOTE_MAX)
    return if (SensitiveFilter.hit(trimmed) != null) Note.Secret else Note.Ok(clipped)
}

private fun takeWhole(text: String, maxChars: Int): String {
    if (text.length <= maxChars) return text
    if (maxChars <= 0) return ""
    var end = maxChars
    if (Character.isHighSurrogate(text[end - 1]) && Character.isLowSurrogate(text[end])) {
        end -= 1
    }
    return text.substring(0, end)
}

private fun specificClass(raw: String?): String? {
    val simple = raw?.substringAfterLast('.')?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return if (simple in GENERIC_CLASS) null else simple
}

private fun plain(raw: String?): String? =
    raw?.trim()?.replace('\n', ' ')?.takeIf { it.isNotEmpty() }

private fun yaml(raw: String): String {
    val clean = raw.replace("\r", " ").replace("\n", " ")
    val needsQuotes = clean.isEmpty() ||
        clean.first().isWhitespace() ||
        clean.last().isWhitespace() ||
        clean.any { it == ':' || it == '#' || it == '[' || it == ']' || it == '"' }
    return if (needsQuotes) {
        val escaped = clean.replace("\\", "\\\\").replace("\"", "\\\"")
        "\"$escaped\""
    } else {
        clean
    }
}
