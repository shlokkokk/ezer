package com.shlok.ezer.core.engine.assembly

import com.shlok.ezer.core.engine.tool.EngineTool
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.GUEST_VERBS
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.Verb

/** What a task may use at all, from who started it and who is there. The user's mode only ever takes more away. */
internal class TaskRules(private val run: RunSpec) {
    private val helper = run.provenance.origin == RunOrigin.Child
    private val alone = run.provenance.attendance == Attendance.Unattended

    /** Whether the capability [id] is opened for this task. */
    fun opens(id: String): Boolean = when {
        run.guest -> false
        run.capabilities != null && id !in run.capabilities -> false
        // Folders of the user are for a task the user gave, and importing from them writes.
        id == FOLDERS -> run.provenance.ownerTask && !helper && !run.readOnly
        else -> true
    }

    fun allows(tool: EngineTool): Boolean = when {
        run.guest && (tool.capability != null || tool.verb !in GUEST_VERBS) -> false
        run.readOnly && !reads(tool) -> false
        (helper || alone) && tool.verb in NEEDS_USER -> false
        helper && tool.verb in NOT_FOR_HELPERS -> false
        tool.verb == Verb.NoticesRead -> run.provenance.origin == RunOrigin.Ui && !run.readOnly
        else -> true
    }

    /** A page has to be opened before it can be read. */
    private fun reads(tool: EngineTool) = tool.verb != Verb.MemoryEdit && (tool.risk == Risk.Read || tool.capability == WEB && tool.verb == Verb.Navigate)

    private companion object {
        const val WEB = "web"
        const val FOLDERS = "device_files"

        /** They ask the user, or change what the user keeps, which takes their own words. */
        val NEEDS_USER = setOf(Verb.AskUser, Verb.RequestConfirmation, Verb.AskForList, Verb.HandToUser, Verb.ScheduleTask, Verb.ProfileEdit, Verb.SkillSave, Verb.SkillImport, Verb.MemoryEdit)
        val NOT_FOR_HELPERS = setOf(Verb.SpawnAgent, Verb.MemorySave)
    }
}

/**
 * What every tool a task can have is for, also when this task does not have it. A model may call one that it remembers from another task, and
 * then the texts in the call are hidden and the step is judged like those of the real tool.
 */
internal object KnownVerbs {
    private val table: Map<String, Verb> = mapOf(
        "wait" to Verb.Wait, "ask_user" to Verb.AskUser, "request_confirmation" to Verb.RequestConfirmation, "ask_for_list" to Verb.AskForList,
        "hand_to_user" to Verb.HandToUser, "handle_obstacle" to Verb.HandleObstacle, "end_not_done" to Verb.EndNotDone,
        "knowledge_search" to Verb.KnowledgeSearch, "knowledge_read" to Verb.KnowledgeRead, "skill_search" to Verb.SkillSearch, "skill_read" to Verb.SkillRead,
        "skill_save" to Verb.SkillSave, "skill_import" to Verb.SkillImport, "memory_search" to Verb.MemorySearch, "memory_save" to Verb.MemorySave,
        "memory_edit" to Verb.MemoryEdit, "profile_edit" to Verb.ProfileEdit, "history_read" to Verb.HistoryRead, "notices_read" to Verb.NoticesRead,
        "web_search" to Verb.WebSearch, "web_fetch" to Verb.WebFetch, "schedule_task" to Verb.ScheduleTask, "spawn_agent" to Verb.SpawnAgent,
        "task_memory_search" to Verb.TaskMemorySearch, "task_memory_timeline" to Verb.TaskMemoryTimeline, "task_memory_step" to Verb.TaskMemoryStep,
        "settings_list" to Verb.SettingsList, "settings_set" to Verb.SettingsSet, "ezer_status" to Verb.SelfStatus, "ezer_open_screen" to Verb.SelfOpenScreen,
        "ezer_open_file" to Verb.SelfOpenFile, "ezer_notify" to Verb.SelfNotify, "ezer_copy" to Verb.SelfCopy, "ezer_sites" to Verb.SelfSites,
        "ezer_user_page" to Verb.SelfUserPage, "ezer_open_in_browser" to Verb.SelfOpenBrowser, "ezer_search_in_browser" to Verb.SelfSearch,
        "ezer_login_site" to Verb.SelfLogin, "ezer_confirm_login" to Verb.SelfConfirmLogin, "ezer_favorites" to Verb.SelfFavorites,
    )

    /** Those that do something. The others only look or talk, and many of them may run at once. */
    private val acting = setOf(
        "hand_to_user", "schedule_task", "spawn_agent", "settings_set", "web_search", "web_fetch", "ezer_open_screen", "ezer_open_file", "ezer_notify", "ezer_copy",
        "ezer_open_in_browser", "ezer_search_in_browser", "ezer_login_site", "ezer_confirm_login", "ezer_favorites",
    )

    fun acts(name: String): Boolean = name in acting

    fun without(names: Set<String>): Map<String, Verb> = table - names
}
