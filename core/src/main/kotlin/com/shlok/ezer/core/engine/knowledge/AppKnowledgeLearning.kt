package com.shlok.ezer.core.engine.knowledge

import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.RunOutcome
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.progress.LearnGate
import com.shlok.ezer.core.engine.memory.SensitiveFilter
import com.shlok.ezer.core.engine.skills.ActionDigest
import com.shlok.ezer.core.engine.skills.ActionLine
import com.shlok.ezer.core.engine.skills.Eligibility
import com.shlok.ezer.core.engine.skills.SkillDrafter
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

@Serializable
enum class AppKnowledgeStage { Draft, Trial, Verified, Archived }

@Serializable
data class AppKnowledgeDraft(
    val id: String,
    val appName: String,
    val packageName: String,
    val markdown: String,
    val sourceRun: String,
    val stage: AppKnowledgeStage,
    val createdAt: Long,
    val trialOutcomes: List<Boolean> = emptyList(),
    val lesson: Boolean = false,
    val revises: String? = null,
    val display: String = "",
)

data class LearnedNote(val text: String, val trial: Boolean)

interface AppKnowledgeDraftStore {
    fun all(): List<AppKnowledgeDraft>
    fun putPending(draft: AppKnowledgeDraft): Boolean
    fun approve(id: String): Boolean
    fun reject(id: String): Boolean
    fun recordTrial(appName: String, good: Boolean): AppKnowledgeDraft?
    fun notes(): Map<String, LearnedNote>
    fun inUse(appName: String): AppKnowledgeDraft? = AppKnowledgeTrial.inUse(all(), appName)
}

object AppKnowledgeTrial {
    const val LESSON_BAD_STREAK = 2

    fun next(d: AppKnowledgeDraft, good: Boolean): AppKnowledgeDraft {
        val outcomes = d.trialOutcomes + good
        val stage = when {
            good -> AppKnowledgeStage.Verified
            !d.lesson -> AppKnowledgeStage.Archived
            outcomes.size >= LESSON_BAD_STREAK && outcomes.takeLast(LESSON_BAD_STREAK).all { !it } ->
                AppKnowledgeStage.Archived
            else -> AppKnowledgeStage.Trial
        }
        return d.copy(stage = stage, trialOutcomes = outcomes)
    }

    fun inUse(rows: List<AppKnowledgeDraft>, appName: String): AppKnowledgeDraft? {
        val same = rows.filter { it.appName == appName }
        val shadowed = same.filter { it.stage == AppKnowledgeStage.Trial }.mapNotNull { it.revises }.toSet()
        return same.firstOrNull {
            it.id !in shadowed && (it.stage == AppKnowledgeStage.Trial || it.stage == AppKnowledgeStage.Verified)
        }
    }
}

data class AppRunInput(
    val runId: String,
    val goal: String,
    val end: TaskState,
    val outcome: RunOutcome,
    val events: List<RunEvent>,
    val tools: ToolIndex,
)

enum class AppRunKind(val wire: String) {
    Done("done"),
    Bumpy("bumpy"),
    NotDone("not_done"),
}

class AppKnowledgeDrafter(private val model: ChatModel) {
    suspend fun draft(
        run: AppRunInput,
        app: KnowledgeEntry,
        builtIn: String?,
        current: AppKnowledgeDraft?,
        id: String,
        atMs: Long,
    ): AppKnowledgeDraft? {
        if (app.surface != Surface.Android || app.packages.isEmpty()) return null
        if (Eligibility.interrupted(run.events) != null) return null
        if (run.events.any { it is RunEvent.Replay && it.matched }) return null

        val lines = ActionDigest.of(run.events, run.tools).filter { it.where in app.packages }
        val runKind = kind(run.end, run.outcome, lines, run.tools) ?: return null
        if (runKind == AppRunKind.Done && current?.stage == AppKnowledgeStage.Verified) return null

        val said = when (val end = run.end) {
            is TaskState.Succeeded -> end.answer
            is TaskState.Failed -> end.reason
            else -> return null
        }
        val existing = current?.let { facts(it.markdown) }
        val replacements = mapOf(
            "app" to "${app.display} (${app.packages.joinToString(", ")})",
            "outcome" to runKind.wire,
            "goal" to run.goal,
            "said" to said,
            "built_in" to builtIn.orEmpty(),
            "current" to existing.orEmpty(),
            "actions" to ActionDigest.render(lines),
        )
        val request = Prompts.fill(INPUT, replacements)

        val replyText = try {
            val reply = model.complete(PROMPT, listOf(Message(Role.User, listOf(Part.Text(request)), Author.Ezer)), emptyList())
            val text = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
            SkillDrafter.stripFence(text).trim()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }

        if (replyText.isEmpty() || replyText.equals(NOTHING, ignoreCase = true)) return null
        val cleaned = replyText.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
        if (!valid(cleaned, run.tools) || cleaned == existing) return null

        return AppKnowledgeDraft(
            id = id,
            appName = app.name,
            packageName = app.packages.first(),
            markdown = cleaned,
            sourceRun = run.runId,
            stage = AppKnowledgeStage.Draft,
            createdAt = atMs,
            trialOutcomes = emptyList(),
            lesson = runKind != AppRunKind.Done,
            revises = current?.id,
            display = app.display,
        )
    }

    companion object {
        const val MIN_DONE_ACTIONS = Eligibility.MIN_ACTIONS
        const val MIN_LESSON_ACTIONS = 3
        const val BUMPY_MISSES = 2
        const val BUMPY_BACKS = 2
        const val MAX_FACTS = 12
        const val MAX_CHARS = 1500
        const val NOTHING = "NONE"

        private val TOOL_MENTION = Regex("`([a-z][a-z0-9_]*)`")

        val PROMPT: String by lazy { Prompts.role("app_knowledge") }
        internal val INPUT: String by lazy { Prompts.role("app_knowledge_input") }

        /** What is known, one fact a line, from any earlier way of writing it down. */
        fun facts(markdown: String): String = FrontMatter.parse(markdown).second.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .joinToString("\n") { if (it.startsWith("- ")) it else "- " + it.removePrefix("-").removePrefix("*").trim() }

        fun kind(
            end: TaskState,
            outcome: RunOutcome,
            lines: List<ActionLine>,
            tools: ToolIndex,
        ): AppRunKind? {
            if (LearnGate.done(end, outcome)) {
                val misses = lines.count { it.error != null || it.changed == false }
                val backs = lines.count { tools.verb(it.tool) == Verb.Back }
                if (lines.size >= MIN_LESSON_ACTIONS && (misses >= BUMPY_MISSES || backs >= BUMPY_BACKS)) {
                    return AppRunKind.Bumpy
                }
                val okLines = lines.count { it.error == null }
                if (okLines >= MIN_DONE_ACTIONS) return AppRunKind.Done
                return null
            }
            val notDone = end is TaskState.Succeeded && (outcome == RunOutcome.Partial || outcome == RunOutcome.NotPossible) ||
                (end is TaskState.Failed && (
                    end.kind == FailKind.GaveUp ||
                        end.kind == FailKind.StepLimit ||
                        end.kind == FailKind.TokenLimit
                    ))
            if (notDone && lines.size >= MIN_LESSON_ACTIONS) return AppRunKind.NotDone
            return null
        }

        fun touched(
            events: List<RunEvent>,
            tools: ToolIndex,
            knowledge: KnowledgeStore,
        ): List<KnowledgeEntry> =
            ActionDigest.of(events, tools)
                .mapNotNull { it.where }
                .distinct()
                .mapNotNull { pkg -> knowledge.byPackage(pkg) }
                .filter { it.surface == Surface.Android }
                .distinctBy { it.name }

        internal fun valid(facts: String, tools: ToolIndex): Boolean {
            if (facts.isEmpty() || facts.length > MAX_CHARS) return false
            val lines = facts.lines().filter { it.isNotBlank() }
            if (lines.isEmpty() || lines.size > MAX_FACTS) return false
            if (lines.any { !it.startsWith("- ") || it.length <= 4 }) return false
            if (TOOL_MENTION.findAll(facts).any { it.groupValues[1] !in tools.names }) return false
            if (SensitiveFilter.hit(facts) != null) return false
            return true
        }
    }
}
