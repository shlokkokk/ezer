package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.tool.Risk

/** Which tools a run does not get at all. A tool that is missing here can still be refused later, never the other way round. */
class RunFilter(private val run: RunProvenance, private val readOnly: Boolean = false, private val guest: Set<String>? = null) {
    fun general(tool: EngineTool): Boolean = when {
        guest != null -> tool.name in guest
        run.attendance == Attendance.Unattended && tool.name in NEEDS_SOMEBODY -> false
        run.origin == RunOrigin.Child && (tool.name in NEEDS_SOMEBODY || tool.name in NOT_FOR_HELPERS) -> false
        else -> !readOnly || readsOnly(tool)
    }

    /** Opening a page is needed for reading it. */
    fun ofCapability(tool: EngineTool): Boolean = guest == null && (!readOnly || readsOnly(tool) || tool.name == "web_navigate")

    /** Some tools call themselves a read and save something all the same. */
    private fun readsOnly(tool: EngineTool) = tool.risk == Risk.Read && !tool.leaves.stays

    companion object {
        val NEEDS_SOMEBODY = setOf("ask_user", "request_confirmation", "ask_for_list", "hand_to_user", "schedule_task", "profile_edit", "skill_save",
            "skill_import", "memory_edit")
        val NOT_FOR_HELPERS = setOf("spawn_agent", "memory_save")
    }
}
