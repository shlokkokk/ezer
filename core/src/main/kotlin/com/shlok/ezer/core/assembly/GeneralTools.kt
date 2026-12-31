package com.shlok.ezer.core.assembly

import com.shlok.ezer.core.action.Risk as StepRisk
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.engine.agent.batch.DO_STEPS_TOOL
import com.shlok.ezer.core.engine.assembly.GeneralParts
import com.shlok.ezer.core.engine.assembly.KnownVerbs
import com.shlok.ezer.core.engine.general.MemoryDesk
import com.shlok.ezer.core.engine.general.PlanDesk
import com.shlok.ezer.core.engine.general.ScreenChoice
import com.shlok.ezer.core.engine.general.WantedPayment
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.engine.screen.session.confirmTarget
import com.shlok.ezer.core.engine.screen.session.focus
import com.shlok.ezer.core.engine.screen.session.session
import com.shlok.ezer.core.engine.tool.ArgProblem
import com.shlok.ezer.core.engine.tool.EngineTool
import com.shlok.ezer.core.engine.tool.RunningCall
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.general.ViewPastScreens
import com.shlok.ezer.core.general.ViewUserScreen
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ArgError
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolConfig
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.ToolInfo
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.argStr
import kotlinx.serialization.json.JsonObject

/** The tools every task has, for a dispatcher that knows only the older contract. [task] is the context of that dispatcher, which is made after them. */
internal class GeneralTools(private val spec: RunSpec, private val config: ToolConfig, capabilities: List<Capability>, private val task: () -> ToolContext) {
    private val screenKinds = capabilities.mapNotNull { it.surface?.id }

    private val screens = object : ScreenChoice {
        override val kinds = screenKinds
        override val current get() = task().takeIf { screenKinds.isNotEmpty() }?.focus?.current?.id
        override suspend fun inFront(kind: String?) = task().session.run { peek()?.packageName ?: lastSnapshot?.packageName }
    }

    /** Kept where the tools that open another app forget it. */
    private val wanted = object : WantedPayment() {
        override var last: ConfirmationRequest?
            get() = task().refusedPay
            set(v) { task().refusedPay = v }
    }

    fun all(): List<AgentTool> {
        val said = config.utterances
        val tools = GeneralParts(
            spec, screens, said ?: UserUtterances(), toolNames = { task().tools.names + DO_STEPS_TOOL }, appOf = { task().confirmTarget(it) }, wanted = wanted,
            library = config.skills, ownSkills = config.personalSkills.takeIf { said != null }, skillFetch = config.skillFetch, scripts = { task().scripts },
            memory = config.memory?.takeIf { said != null }?.let { MemoryDesk(it, said!!, config.conversationId, spec.provenance.origin.name) { change -> task().noteSaved(change) } },
            profile = config.profile.takeIf { said != null }, tasks = config.taskMemory, records = config.runRecords, notices = config.notices,
            webSearch = config.webSearch, webFetch = config.webFetch, helpers = config.childHost,
            plans = PlanDesk(config.conversationId, config.scheduleTrigger, config.scheduleAdmin, { task().persons }, { task().ask?.asksFirst == true }),
            settings = config.selfConfig, self = config.self, selfOperate = config.selfOperate,
        ).tools().map(::EngineAgentTool)
        val pictures = listOf(ViewPastScreens, ViewUserScreen).filter { !spec.guest }
        val absent = KnownVerbs.without(tools.mapTo(mutableSetOf()) { it.name }).map { (name, verb) -> AbsentTool(name, verb) }
        return tools.take(1) + pictures + tools.drop(1) + absent
    }
}

/** One this task does not have. It is never listed and cannot be called. */
private class AbsentTool(override val name: String, override val verb: Verb) : AgentTool {
    override val def = ToolDef(name, "", emptyMap())
    override val risk = if (KnownVerbs.acts(name)) Risk.Write else Risk.Read
    override val offScreen = KnownVerbs.acts(name)
    override fun available(ctx: ToolContext) = false
    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution = error("$name is not here")
}

/** A new tool in the older contract. */
internal class EngineAgentTool(private val tool: EngineTool) : AgentTool, ToolInfo by tool {
    override val def = ToolDef(tool.name, tool.sheet.description, tool.sheet.fields, tool.sheet.required)
    override val name get() = tool.name
    override val capability get() = tool.capability
    override val batchable get() = tool.batchable
    override val routable get() = tool.routable
    override val label get() = tool.label
    override val sandboxCallable get() = tool.sandboxCallable
    override val offScreen get() = tool.offScreen
    override val risk get() = tool.risk
    override val gateTarget get() = tool.touch
    override val composite get() = tool.composite
    override val boundedInside get() = tool.boundsItself
    override val withScreens get() = tool.withScreens
    override val yieldsToSteer get() = tool.yields

    override val logged get() = tool.logged
    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = tool.logTarget(o)
    override val approvalRisk get() = tool.judged(JsonObject(emptyMap()))
    override fun readOnly(args: JsonObject) = risk == Risk.Read && !offScreen && !composite && tool.reads(args)
    override fun approvalRisk(args: JsonObject): StepRisk? = tool.judged(args)
    override fun askFirst(args: JsonObject) = tool.card(args)
    override fun aimAt(o: JsonObject): String? = if (SCREEN in tool.sheet.fields) o.argStr(SCREEN) else capability
    override fun available(ctx: ToolContext) = tool.available
    override fun offered(ctx: ToolContext) = tool.available && tool.offered

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution = try {
        tool.run(ToolArgs(tool.name, tool.sheet, a.o), RunningCall(ctx.callId, ctx.currentStep, Part.ToolCall(ctx.callId, tool.name, a.o.toString())))
    } catch (e: ArgProblem) {
        throw ArgError(e.field, e.what)
    }

    private companion object { const val SCREEN = "surface" }
}
