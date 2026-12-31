package com.shlok.ezer.core.engine.assembly

import com.shlok.ezer.core.engine.general.AskForListTool
import com.shlok.ezer.core.engine.general.AskUserTool
import com.shlok.ezer.core.engine.general.EndNotDoneTool
import com.shlok.ezer.core.engine.general.HandToUserTool
import com.shlok.ezer.core.engine.general.HandleObstacleTool
import com.shlok.ezer.core.engine.general.HelperTool
import com.shlok.ezer.core.engine.general.HistoryTool
import com.shlok.ezer.core.engine.general.MemoryDesk
import com.shlok.ezer.core.engine.general.MemoryEditTool
import com.shlok.ezer.core.engine.general.MemorySaveTool
import com.shlok.ezer.core.engine.general.MemorySearchTool
import com.shlok.ezer.core.engine.general.NoticesTool
import com.shlok.ezer.core.engine.general.PastTaskSearch
import com.shlok.ezer.core.engine.general.PastTaskStep
import com.shlok.ezer.core.engine.general.PastTaskTimeline
import com.shlok.ezer.core.engine.general.PlanDesk
import com.shlok.ezer.core.engine.general.ProfileTool
import com.shlok.ezer.core.engine.general.RequestConfirmationTool
import com.shlok.ezer.core.engine.general.ScheduleTool
import com.shlok.ezer.core.engine.general.ScreenChoice
import com.shlok.ezer.core.engine.general.ShelfRead
import com.shlok.ezer.core.engine.general.ShelfSearch
import com.shlok.ezer.core.engine.general.SkillImportTool
import com.shlok.ezer.core.engine.general.SkillSaveTool
import com.shlok.ezer.core.engine.general.WaitTool
import com.shlok.ezer.core.engine.general.WantedPayment
import com.shlok.ezer.core.engine.general.WebFetchTool
import com.shlok.ezer.core.engine.general.WebSearchTool
import com.shlok.ezer.core.engine.knowledge.BundledScripts
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.memory.ProfileStore
import com.shlok.ezer.core.engine.memory.TaskMemoryStore
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.engine.proactive.NoticeSource
import com.shlok.ezer.core.engine.self.SelfTools
import com.shlok.ezer.core.engine.skills.PersonalSkills
import com.shlok.ezer.core.engine.skills.SkillFetch
import com.shlok.ezer.core.engine.tool.EngineTool
import com.shlok.ezer.core.run.ChildRunHost
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.run.record.RunRecords
import com.shlok.ezer.core.search.WebFetch
import com.shlok.ezer.core.search.WebSearch
import com.shlok.ezer.core.self.SelfConfig
import com.shlok.ezer.core.self.SelfPort

/** What the tools of every task are made of. A part that is not there costs only the tools that need it. */
internal class GeneralParts(
    val run: RunSpec?, val screens: ScreenChoice, val said: UserUtterances,
    /** Every name a task may meet, for guides that speak of tools. */
    val toolNames: () -> Set<String>,
    val appOf: (String) -> String = { it },
    /** The tools that look at screens again. They stand right behind waiting. */
    val pictures: List<EngineTool> = emptyList(),
    val library: GuideCatalog? = null, val ownSkills: PersonalSkills? = null, val skillFetch: SkillFetch? = null, val scripts: () -> BundledScripts? = { null },
    val memory: MemoryDesk? = null, val profile: ProfileStore? = null, val tasks: TaskMemoryStore? = null,
    val records: RunRecords? = null, val notices: NoticeSource? = null, val webSearch: WebSearch? = null, val webFetch: WebFetch? = null,
    val plans: PlanDesk? = null, val helpers: ChildRunHost? = null, val newId: () -> String = { java.util.UUID.randomUUID().toString() },
    val wanted: WantedPayment = WantedPayment(),
    val settings: SelfConfig? = null, val self: SelfPort? = null, val selfOperate: SelfPort? = null,
) {
    /**
     * In the order the model reads them. The order never changes: the model service keeps the start of the list, and a new order would be
     * paid for again in every turn.
     */
    fun tools(): List<EngineTool> {
        val all = buildList {
            add(WaitTool())
            addAll(pictures)
            add(AskUserTool()); add(RequestConfirmationTool(screens, wanted, appOf)); add(AskForListTool(appOf)); add(HandToUserTool(screens, wanted)); add(HandleObstacleTool(screens)); add(EndNotDoneTool())
            library?.let {
                add(ShelfSearch.knowledge(it)); add(ShelfRead.knowledge(it, scripts)); add(ShelfSearch.skills(it)); add(ShelfRead.skills(it, ownSkills, scripts))
                if (ownSkills != null) {
                    add(SkillSaveTool(ownSkills, it, said, toolNames))
                    if (skillFetch != null) add(SkillImportTool(ownSkills, it, skillFetch, said, toolNames))
                }
            }
            memory?.let { add(MemorySearchTool(it)); add(MemorySaveTool(it)); add(MemoryEditTool(it)) }
            profile?.let { add(ProfileTool(it, said)) }
            if (run != null && records != null && run.priorTurns.any { it.runId != null }) add(HistoryTool(run.priorTurns, records))
            notices?.let { add(NoticesTool(it)) }
            webSearch?.let { add(WebSearchTool(it)) }
            webFetch?.let { add(WebFetchTool(it)) }
            plans?.takeIf { it.make != null || it.admin != null }?.let { add(ScheduleTool(it)) }
            if (run != null && helpers != null) add(HelperTool(run, helpers, newId))
            tasks?.let { add(PastTaskSearch(it)); add(PastTaskTimeline(it)); add(PastTaskStep(it)) }
            settings?.let { addAll(SelfTools.settings(it)) }
            self?.let { addAll(SelfTools.app(it, selfOperate)) }
        }
        val rules = run?.let(::TaskRules) ?: return all
        return all.filter(rules::allows)
    }
}
