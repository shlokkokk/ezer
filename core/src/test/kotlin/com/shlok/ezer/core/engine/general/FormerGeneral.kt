package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.engine.agent.context.CoreSections
import com.shlok.ezer.core.engine.screen.session.Interfaces
import com.shlok.ezer.core.general.GeneralGroup
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.GUEST_VERBS
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.NoSurfaces
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolDispatcher
import com.shlok.ezer.core.tool.Verb

/** The same task with the general tools it had before, taken from the assembler as it was. */
@Suppress("UNCHECKED_CAST")
internal fun ToolDispatcher.withFormerGeneral(spec: RunSpec = ctx.config.runSpec!!): ToolDispatcher {
    val capabilities = ToolDispatcher::class.java.getDeclaredField("capabilities").apply { isAccessible = true }.get(this) as List<Capability>
    val child = spec.provenance.origin == RunOrigin.Child
    val general: List<AgentTool> = GeneralGroup.tools.filterNot { (spec.readOnly || child) && it.verb == Verb.MemoryEdit }
        .filterNot { spec.provenance.attendance == Attendance.Unattended &&
            it.verb in setOf(Verb.AskUser, Verb.RequestConfirmation, Verb.AskForList, Verb.HandToUser, Verb.ScheduleTask, Verb.ProfileEdit, Verb.SkillSave, Verb.SkillImport, Verb.MemoryEdit) }
        .filterNot { child && it.verb in setOf(Verb.SpawnAgent, Verb.MemorySave, Verb.MemoryEdit, Verb.ProfileEdit, Verb.ScheduleTask, Verb.SkillSave, Verb.SkillImport,
            Verb.AskUser, Verb.RequestConfirmation, Verb.AskForList, Verb.HandToUser) }
        .filter { !spec.readOnly || it.risk == Risk.Read }
        .filter { !spec.guest || it.verb in GUEST_VERBS }
    val tools = capabilities.flatMap { it.tools() }.filter { !spec.readOnly || it.risk == Risk.Read || it.capability == "web" && it.verb == Verb.Navigate }
    return ToolDispatcher(capabilities, general + tools, listOf(CoreSections) + capabilities, ctx.config,
        { ctx -> capabilities.mapNotNull { it.surface }.takeIf { it.isNotEmpty() }?.let { Interfaces.attach(ctx, it, false, null) } ?: NoSurfaces },
        dynamicCapabilities = capabilities.filter { it.dynamicAvailability }.map { it.id }.toSet())
}
