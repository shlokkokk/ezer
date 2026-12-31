package com.shlok.ezer.core.engine.assembly

import com.shlok.ezer.core.engine.tool.EngineTool
import com.shlok.ezer.core.engine.web.WEB
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.GUEST_VERBS
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolInfo
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.readOnly

/** What a task may use at all, from who started it and who is there. The user's mode only ever takes more away. */
internal class TaskRules(val run: RunSpec) {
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

    /** Whether a task may keep pictures of screens among its files. */
    fun keepsFiles(): Boolean = opens(SANDBOX) && !run.readOnly && !helper

    fun allows(tool: EngineTool): Boolean = allows(tool, tool.risk)

    fun allows(tool: AgentTool): Boolean = allows(tool, tool.risk)

    private fun allows(tool: ToolInfo, risk: Risk): Boolean = when {
        run.guest && (tool.capability != null || tool.verb !in GUEST_VERBS) -> false
        run.readOnly && !reads(tool, risk) -> false
        (helper || alone) && tool.verb in NEEDS_USER -> false
        helper && tool.verb in NOT_FOR_HELPERS -> false
        tool.verb == Verb.NoticesRead -> run.provenance.origin == RunOrigin.Ui && !run.readOnly
        else -> true
    }

    /** A page has to be opened before it can be read. */
    private fun reads(tool: ToolInfo, risk: Risk) = tool.verb != Verb.MemoryEdit && (risk == Risk.Read || tool.capability == WEB && tool.verb == Verb.Navigate)

    private companion object {
        const val WEB = "web"
        const val FOLDERS = "device_files"
        const val SANDBOX = "sandbox"

        /** They ask the user, or change what the user keeps, which takes their own words. */
        val NEEDS_USER = setOf(Verb.AskUser, Verb.RequestConfirmation, Verb.AskForList, Verb.HandToUser, Verb.ScheduleTask, Verb.ProfileEdit, Verb.SkillSave, Verb.SkillImport, Verb.MemoryEdit)
        val NOT_FOR_HELPERS = setOf(Verb.SpawnAgent, Verb.MemorySave)
    }
}

