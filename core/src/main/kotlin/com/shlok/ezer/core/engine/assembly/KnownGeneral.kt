package com.shlok.ezer.core.engine.assembly

import com.shlok.ezer.core.engine.tool.error
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.flow.filter

/**
 * What every general tool is for, also where this task does not have it. A model may call one that it remembers from another task, and then the
 * texts in the call are hidden and the step is told like that of the real tool. It is never listed and cannot be called.
 */
internal class KnownTool(override val name: String, override val verb: Verb, override val label: String?, override val risk: Risk = Risk.Read, offScreen: Boolean? = null) : AgentTool {
    override val def = ToolDef(name, "")
    override val batchable = verb == Verb.Wait
    override val offScreen = offScreen ?: (risk != Risk.Read)
    override fun available(ctx: ToolContext) = false
    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution = error("$name is not here")
}

internal object KnownGeneral {
    val all: List<AgentTool> = listOf(
        KnownTool("wait", Verb.Wait, "Wait"),
        KnownTool("ask_user", Verb.AskUser, "Ask you a question"),
        KnownTool("request_confirmation", Verb.RequestConfirmation, "Ask for your approval"),
        KnownTool("ask_for_list", Verb.AskForList, "Ask for your approval"),
        KnownTool("hand_to_user", Verb.HandToUser, "Ask you to take over", Risk.Write, offScreen = false),
        KnownTool("handle_obstacle", Verb.HandleObstacle, "Hit an obstacle"),
        KnownTool("end_not_done", Verb.EndNotDone, "Explain why it didn’t work"),
        KnownTool("knowledge_search", Verb.KnowledgeSearch, "Look up app/site knowledge"),
        KnownTool("knowledge_read", Verb.KnowledgeRead, "Read app/site knowledge"),
        KnownTool("skill_search", Verb.SkillSearch, "Look up skills"),
        KnownTool("skill_read", Verb.SkillRead, "Read skill"),
        KnownTool("skill_save", Verb.SkillSave, "Save skill"),
        KnownTool("skill_import", Verb.SkillImport, "Import skills"),
        KnownTool("memory_search", Verb.MemorySearch, "Search memory"),
        KnownTool("memory_save", Verb.MemorySave, "Write to memory"),
        KnownTool("memory_edit", Verb.MemoryEdit, "Edit memory"),
        KnownTool("profile_edit", Verb.ProfileEdit, null),
        KnownTool("history_read", Verb.HistoryRead, null),
        KnownTool("notices_read", Verb.NoticesRead, null),
        KnownTool("web_search", Verb.WebSearch, "Search the web", offScreen = true),
        KnownTool("web_fetch", Verb.WebFetch, "Read web page", offScreen = true),
        KnownTool("schedule_task", Verb.ScheduleTask, null, Risk.External),
        KnownTool("spawn_agent", Verb.SpawnAgent, null, Risk.Write),
        KnownTool("task_memory_search", Verb.TaskMemorySearch, null),
        KnownTool("task_memory_timeline", Verb.TaskMemoryTimeline, null),
        KnownTool("task_memory_step", Verb.TaskMemoryStep, null),
        KnownTool("settings_list", Verb.SettingsList, "Read settings"),
        KnownTool("settings_set", Verb.SettingsSet, "Change a setting", Risk.Write),
        KnownTool("ezer_status", Verb.SelfStatus, "Look at Ezer’s state"),
        KnownTool("ezer_open_screen", Verb.SelfOpenScreen, "Open an Ezer page", Risk.Write),
        KnownTool("ezer_open_file", Verb.SelfOpenFile, "Open a file", Risk.Write),
        KnownTool("ezer_notify", Verb.SelfNotify, "Send a notification", Risk.Write),
        KnownTool("ezer_copy", Verb.SelfCopy, "Copy text", Risk.Write),
        KnownTool("ezer_open_in_browser", Verb.SelfOpenBrowser, "Open in your browser", Risk.External),
        KnownTool("ezer_search_in_browser", Verb.SelfSearch, "Search in your browser", Risk.External),
        KnownTool("ezer_sites", Verb.SelfSites, "Check site sign-ins"),
        KnownTool("ezer_user_page", Verb.SelfUserPage, "Check the page you’re viewing"),
        KnownTool("ezer_login_site", Verb.SelfLogin, "Sign in to a site", Risk.External),
        KnownTool("ezer_confirm_login", Verb.SelfConfirmLogin, "Confirm sign-in", Risk.Write),
        KnownTool("ezer_favorites", Verb.SelfFavorites, "Frequently used sites", Risk.Write),
    )

    fun without(tools: List<AgentTool>): List<AgentTool> = tools.mapTo(mutableSetOf()) { it.name }.let { here -> all.filter { it.name !in here } }
}
