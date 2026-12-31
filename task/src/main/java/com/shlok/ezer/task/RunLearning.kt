package com.shlok.ezer.task

import com.shlok.ezer.contracts.TaskRunNotes
import com.shlok.ezer.core.agent.RunOutcome
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.progress.LearnGate
import com.shlok.ezer.core.engine.knowledge.AppKnowledgeDraftStore
import com.shlok.ezer.core.engine.knowledge.AppKnowledgeDrafter
import com.shlok.ezer.core.engine.knowledge.AppKnowledgeStage
import com.shlok.ezer.core.engine.knowledge.AppRunInput
import com.shlok.ezer.core.engine.knowledge.FrontMatter
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.knowledge.KnowledgeStore
import com.shlok.ezer.core.engine.memory.Change
import com.shlok.ezer.core.engine.memory.MemoryExtractor
import com.shlok.ezer.core.engine.memory.MemorySource
import com.shlok.ezer.core.engine.memory.MemoryStore
import com.shlok.ezer.core.engine.proactive.ObservedContext
import com.shlok.ezer.core.engine.screen.map.ScreenMapBuilder
import com.shlok.ezer.core.engine.screen.map.ScreenMapGrower
import com.shlok.ezer.core.engine.screen.map.ScreenMapStore
import com.shlok.ezer.core.engine.skills.DraftInput
import com.shlok.ezer.core.engine.skills.DraftResult
import com.shlok.ezer.core.engine.skills.Eligibility
import com.shlok.ezer.core.engine.skills.PersonalSkill
import com.shlok.ezer.core.engine.skills.PersonalSkills
import com.shlok.ezer.core.engine.skills.SkillDrafter
import com.shlok.ezer.core.engine.skills.SkillFollow
import com.shlok.ezer.core.engine.skills.SkillNote
import com.shlok.ezer.core.engine.skills.SkillOutcomes
import com.shlok.ezer.core.engine.skills.SkillRepair
import com.shlok.ezer.core.engine.skills.SkillResult
import com.shlok.ezer.core.engine.skills.SkillStatus
import com.shlok.ezer.core.general.NOTICES_READ
import com.shlok.ezer.core.engine.replay.RouteStore
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.screen.observation.PlaceKind
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.settings.MemorySwitches
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class RunAftermath(
    val conversationId: String,
    val runId: String?,
    val goal: String,
    val end: TaskState,
    
    val utterances: List<String>,
    
    val saved: List<Change>,
    val usedMemory: List<String>,
    val toolNames: Set<String>,
    
    val tools: ToolIndex,
    
    val events: suspend () -> List<RunEvent>,
    val origin: RunOrigin = RunOrigin.Ui,
    val knowledge: KnowledgeStore? = null,
    
    val outcome: RunOutcome = RunOutcome.Unknown,
    
    val noticeTainted: Boolean = false,
)

class RunLearning(
    private val switches: MemorySwitches,
    
    private val store: MemoryStore?,
    private val skills: PersonalSkills,
    private val catalog: GuideCatalog,
    private val extractor: MemoryExtractor?,
    private val drafter: SkillDrafter?,
    private val ids: () -> String,
    private val yieldToForeground: suspend () -> Unit = {},
    private val appDrafter: AppKnowledgeDrafter? = null,
    private val appDrafts: AppKnowledgeDraftStore? = null,
    
    private val screenMaps: ScreenMapStore? = null,
    
    private val routes: RouteStore? = null,
) {
    suspend fun learn(a: RunAftermath): TaskRunNotes {
        yieldToForeground()
        val events = guarded(emptyList()) { a.events() }
        growGraphs(a, events)
        val used = events.filterIsInstance<RunEvent.SkillUsed>()
        val followed = SkillFollow.followed(events, used, a.tools, catalog::skillPlaces)
        val skillNotes = recordOutcomes(followed, used, a.end, a.outcome).toMutableList()
        val trial = SkillOutcomes.resultOf(a.end, a.outcome)?.takeIf { it != SkillResult.unreviewed }
        val trialNames = events.filterIsInstance<RunEvent.State>().filter { it.name == "knowledge_trial_used" }.map { it.detail }.distinct()
        if (trial != null) trialNames.forEach { name -> guarded(null) { appDrafts?.recordTrial(name, trial == SkillResult.verified) } }

        val changes = a.saved.toMutableList()
        val store = store
        val extractor = extractor
        val learnable = a.origin == RunOrigin.Ui && a.end is TaskState.Succeeded
        val readWeb = events.filterIsInstance<RunEvent.Observed>().any { it.place?.kind in setOf(PlaceKind.Site, PlaceKind.Page) }
        val readNotices = events.filterIsInstance<RunEvent.Activity>().any { it.label == NOTICES_READ }
            || events.filterIsInstance<RunEvent.State>().any { it.name == ObservedContext.RUN_STATE }
        if (learnable && !readWeb && !readNotices && !a.noticeTainted && a.runId != null && store != null && extractor != null && switches.autoRemember && a.utterances.isNotEmpty()) {
            val now = store.clock()
            changes += guarded(emptyList()) {
                yieldToForeground()
                extractor.extract(a.utterances, MemoryExtractor.related(a.utterances, store.items.value), store) { q ->
                    MemorySource("user_said", q, a.conversationId, now, a.origin.name)
                }
            }
        }

        val done = learnable && LearnGate.done(a.end, a.outcome)
        if (done) draft(a, events, followed.toList())?.let(skillNotes::add)
        if (a.origin == RunOrigin.Ui) draftApps(a, events)
        return TaskRunNotes(a.conversationId, a.runId.orEmpty(), MemoryExtractor.notes(changes), a.usedMemory, skillNotes)
    }

    
    private suspend fun recordOutcomes(followed: Set<String>, used: List<RunEvent.SkillUsed>, end: TaskState, outcome: RunOutcome): List<SkillNote> {
        val result = SkillOutcomes.resultOf(end, outcome) ?: return emptyList()
        if (followed.size != 1) return emptyList()
        return used.filter { it.name in followed }.groupBy { it.name }.mapNotNull { (name, uses) ->
            val next = guarded(null) {
                skills.update(name) { s -> if (s.status == SkillStatus.active || s.status == SkillStatus.trial) SkillOutcomes.record(s, result, followed = true) else null }
            } ?: return@mapNotNull null
            when (next.status) {
                SkillStatus.suspended -> SkillNote(S.taskEngine.skillSuspended(skill = name), suspended = name)
                SkillStatus.active -> if (uses.isNotEmpty() && result == SkillResult.verified) SkillNote(S.taskEngine.skillVerified(skill = name)) else null
                else -> null
            }
        }
    }

    private suspend fun draft(a: RunAftermath, events: List<RunEvent>, used: List<String>): SkillNote? {
        val d = drafter ?: return null
        val runId = a.runId ?: return null
        if (!switches.learnSkills) return null
        if (events.any { it is RunEvent.Replay && it.matched }) return null
        val followed = used.firstOrNull().takeIf { SkillOutcomes.resultOf(a.end, a.outcome) == SkillResult.verified }
        val done = a.end as? TaskState.Succeeded
        if (followed != null) return if (a.noticeTainted) null else repair(d, a, runId, events, followed)
        if (Eligibility.check(events, null, a.tools, done = LearnGate.done(a.end, a.outcome)) != null) return null
        val r = guarded(null) {
            yieldToForeground()
            d.draft(DraftInput(runId, a.goal, done?.answer.orEmpty(), done?.sources.orEmpty(), events, a.toolNames, a.tools), skills, catalog)
        }
        val draft = r as? DraftResult.Draft ?: return null
        draft.isUpdateOf?.let { return suggest(draft.skill, it) }
        val id = draft.replacesPending ?: ids()
        guarded(Unit) { skills.putPending(id, draft.skill) }
        guarded(null) { skills.approve(id) } ?: return null
        val description = FrontMatter.parse(draft.skill.markdown).first["description"] as? String ?: draft.skill.name
        return SkillNote(S.taskEngine.skillLearnedTrial(description = description), draftId = id)
    }

    /** The skill was followed and it worked, but only after steps that did not: the app probably changed. */
    private suspend fun repair(d: SkillDrafter, a: RunAftermath, runId: String, events: List<RunEvent>, name: String): SkillNote? {
        val why = Eligibility.check(events, null, a.tools, done = LearnGate.done(a.end, a.outcome))
        if (why != null && (why != "too_few_actions" || Eligibility.interrupted(events) != null)) return null
        if (!SkillRepair.stumbled(events, name, a.tools)) return null
        val skill = guarded(null) { skills.get(name) } ?: return null
        if (guarded(true) { skills.rejected(SkillRepair.id(skill)) }) return null
        val r = guarded(null) {
            yieldToForeground()
            d.repair(DraftInput(runId, a.goal, "", emptyList(), events, a.toolNames, a.tools), skill, catalog)
        }
        return (r as? DraftResult.Draft)?.let { suggest(it.skill, name) }
    }

    /** A skill the user has is never replaced behind their back: the change waits until they have seen it. */
    private suspend fun suggest(change: PersonalSkill, name: String): SkillNote? {
        val current = guarded(null) { skills.get(name) } ?: return null
        val id = SkillRepair.id(current)
        if (change.baseHash != PersonalSkills.fingerprint(current.markdown) || guarded(true) { skills.rejected(id) }) return null
        val saved = guarded(false) {
            skills.drafts().filter { (key, d) -> d.replacesDraftOf == name && key != id }.keys.forEach(skills::reject)
            skills.putPending(id, change)
            true
        }
        val display = FrontMatter.parse(current.markdown).first["display"] as? String ?: name
        return if (saved) SkillNote(S.taskEngine.skillRepairSuggested(skill = display), draftId = id) else null
    }

    
    private suspend fun draftApps(a: RunAftermath, events: List<RunEvent>) {
        val drafter = appDrafter ?: return
        val drafts = appDrafts ?: return
        val knowledge = a.knowledge ?: return
        val runId = a.runId ?: return
        if (!switches.learnSkills) return
        val run = AppRunInput(runId, a.goal, a.end, a.outcome, events, a.tools)
        AppKnowledgeDrafter.touched(events, a.tools, knowledge).forEach { app ->
            if (guarded(true) { drafts.all().any { it.appName == app.name && it.stage == AppKnowledgeStage.Draft } }) return@forEach
            val current = guarded(null) { drafts.inUse(app.name) }
            val draft = guarded(null) {
                yieldToForeground()
                drafter.draft(run, app, knowledge.builtIn(app.name), current, ids(), events.lastOrNull()?.atMs ?: 0L)
            } ?: return@forEach
            if (guarded(false) { drafts.putPending(draft) }) guarded(false) { drafts.approve(draft.id) }
        }
    }

    
    private suspend fun <T> guarded(fallback: T, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        fallback
    }

    
    private suspend fun growGraphs(a: RunAftermath, events: List<RunEvent>) {
        val store = screenMaps ?: return
        if (a.origin != RunOrigin.Ui) return
        val fragments = ScreenMapBuilder().apply(a.runId ?: "", events)
        if (fragments.isEmpty()) return
        guarded(Unit) {
            withContext(Dispatchers.IO) { ScreenMapGrower.grow(store, fragments) }
        }
    }

    companion object {
        
        suspend fun launchAfter(scope: CoroutineScope, notify: suspend () -> Unit, learn: suspend () -> Unit): Job {
            notify()
            return scope.launch { learn() }
        }
    }
}
