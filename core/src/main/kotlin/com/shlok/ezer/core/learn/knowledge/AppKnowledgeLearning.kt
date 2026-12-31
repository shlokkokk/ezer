package com.shlok.ezer.core.learn.knowledge

import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.RunOutcome
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.progress.LearnGate
import com.shlok.ezer.core.learn.memory.SensitiveFilter
import com.shlok.ezer.core.learn.skills.ActionDigest
import com.shlok.ezer.core.learn.skills.ActionLine
import com.shlok.ezer.core.learn.skills.Eligibility
import com.shlok.ezer.core.learn.skills.SkillDrafter
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

@Serializable
enum class AppKnowledgeStage { Draft, Trial, Verified, Archived }

@Serializable
data class AppKnowledgeDraft(val id: String, val appName: String, val packageName: String,
    val markdown: String, val sourceRun: String, val stage: AppKnowledgeStage, val createdAt: Long,
    val trialOutcomes: List<Boolean> = emptyList(), val lesson: Boolean = false, val revises: String? = null,
    
    val display: String = "")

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
            outcomes.size >= LESSON_BAD_STREAK && outcomes.takeLast(LESSON_BAD_STREAK).none { it } -> AppKnowledgeStage.Archived
            else -> AppKnowledgeStage.Trial
        }
        return d.copy(stage = stage, trialOutcomes = outcomes)
    }

    
    fun inUse(rows: List<AppKnowledgeDraft>, appName: String): AppKnowledgeDraft? {
        val app = rows.filter { it.appName == appName }
        val shadowed = app.filter { it.stage == AppKnowledgeStage.Trial }.mapNotNull { it.revises }.toSet()
        return app.firstOrNull { (it.stage == AppKnowledgeStage.Trial || it.stage == AppKnowledgeStage.Verified) && it.id !in shadowed }
    }
}

data class AppRunInput(
    val runId: String, val goal: String, val end: TaskState, val outcome: RunOutcome, val events: List<RunEvent>, val tools: ToolIndex,
)

enum class AppRunKind(val wire: String) { Done("done"), Bumpy("bumpy"), NotDone("not_done") }

class AppKnowledgeDrafter(private val model: ChatModel) {
    suspend fun draft(run: AppRunInput, app: KnowledgeEntry, builtIn: String?, current: AppKnowledgeDraft?, id: String, atMs: Long): AppKnowledgeDraft? {
        if (app.surface != Surface.Android || app.packages.isEmpty()) return null
        if (Eligibility.interrupted(run.events) != null || run.events.any { it is RunEvent.Replay && it.matched }) return null
        val lines = ActionDigest.of(run.events, run.tools).filter { it.where in app.packages }
        val kind = kind(run.end, run.outcome, lines, run.tools) ?: return null
        if (kind == AppRunKind.Done && current?.stage == AppKnowledgeStage.Verified) return null
        val said = when (val end = run.end) {
            is TaskState.Succeeded -> end.answer
            is TaskState.Failed -> end.reason
            else -> return null
        }
        val existing = current?.let { facts(it.markdown) }
        val request = Prompts.fill(INPUT, mapOf(
            "app" to app.display + " (" + app.packages.joinToString(", ") + ")",
            "outcome" to kind.wire,
            "goal" to run.goal,
            "said" to said,
            "built_in" to builtIn.orEmpty(),
            "current" to existing.orEmpty(),
            "actions" to ActionDigest.render(lines),
        ))
        val reply = try {
            model.complete(PROMPT, listOf(Message(Role.User, listOf(Part.Text(request)), Author.Ezer)), emptyList())
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { return null }
        val raw = SkillDrafter.stripFence(reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
        if (raw.isEmpty() || raw.equals(NOTHING, ignoreCase = true)) return null
        if (!valid(raw, run.tools)) return null
        val facts = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
        if (facts == existing) return null
        return AppKnowledgeDraft(id, app.name, app.packages.first(), facts, run.runId, AppKnowledgeStage.Draft, atMs,
            lesson = kind != AppRunKind.Done, revises = current?.id, display = app.display)
    }

    companion object {
        
        const val MIN_DONE_ACTIONS = Eligibility.MIN_ACTIONS
        
        const val MIN_LESSON_ACTIONS = 3
        
        const val BUMPY_MISSES = 2
        
        const val BUMPY_BACKS = 2
        
        const val MAX_FACTS = 12
        const val MAX_CHARS = 1500
        
        const val NOTHING = "NONE"

        val PROMPT: String by lazy { Prompts.role("app_knowledge") }
        private val INPUT: String by lazy { Prompts.role("app_knowledge_input") }

        private val TOOL_MENTION = Regex("`([a-z][a-z0-9_]*)`")
        
        fun facts(markdown: String): String = FrontMatter.parse(markdown).second.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .joinToString("\n") { if (it.startsWith("- ")) it else "- " + it.removePrefix("-").removePrefix("*").trim() }

        
        fun kind(end: TaskState, outcome: RunOutcome, lines: List<ActionLine>, tools: ToolIndex): AppRunKind? {
            val misses = lines.count { it.error != null || it.changed == false }
            val backs = lines.count { tools.verb(it.tool) == Verb.Back }
            val bumpy = lines.size >= MIN_LESSON_ACTIONS && (misses >= BUMPY_MISSES || backs >= BUMPY_BACKS)
            val notDone = (end is TaskState.Succeeded && (outcome == RunOutcome.Partial || outcome == RunOutcome.NotPossible)) ||
                (end is TaskState.Failed && (end.kind == FailKind.GaveUp || end.kind == FailKind.StepLimit || end.kind == FailKind.TokenLimit))
            return when {
                LearnGate.done(end, outcome) -> when {
                    bumpy -> AppRunKind.Bumpy
                    lines.count { it.error == null } >= MIN_DONE_ACTIONS -> AppRunKind.Done
                    else -> null
                }
                notDone && lines.size >= MIN_LESSON_ACTIONS -> AppRunKind.NotDone
                else -> null
            }
        }

        
        fun touched(events: List<RunEvent>, tools: ToolIndex, knowledge: KnowledgeStore): List<KnowledgeEntry> =
            ActionDigest.of(events, tools).mapNotNull { it.where }.distinct()
                .mapNotNull { knowledge.byPackage(it)?.takeIf { e -> e.surface == Surface.Android } }.distinctBy { it.name }

        
        private fun valid(facts: String, tools: ToolIndex): Boolean {
            val lines = facts.lines().filter { it.isNotBlank() }
            return lines.isNotEmpty() && lines.size <= MAX_FACTS && facts.length <= MAX_CHARS &&
                lines.all { it.startsWith("- ") && it.length > 4 } &&
                TOOL_MENTION.findAll(facts).all { it.groupValues[1] in tools.names } &&
                SensitiveFilter.hit(facts) == null
        }
    }
}
