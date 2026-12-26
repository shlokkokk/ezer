package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ArgError
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.Entry
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.ToolInfo
import com.shlok.ezer.core.tool.readOnly
import kotlinx.serialization.json.JsonObject

/** A tool of a capability that keeps the older contract, as the new registry sees it. What that contract cannot say comes from [KnownLeaves]. */
internal class ContractTool(private val tool: AgentTool, private val ctx: ToolContext) : EngineTool, ToolInfo by tool {
    /** Looked up once, so the words of a tool stay the same for the whole task. */
    private val def by lazy { tool.def(ctx) }
    override val sheet by lazy { ToolSheet(def.description, def.props, def.required, if (tool.entry != null) Prompts.entry(tool.name) else null) }
    override val risk get() = tool.risk
    override val leaves get() = KnownLeaves.of(tool.name)
    override val touch get() = tool.gateTarget
    override val offScreen get() = tool.offScreen
    override val composite get() = tool.composite
    override val boundsItself get() = tool.boundedInside
    override val withScreens get() = tool.withScreens
    override val door get() = when (tool.entry) { null -> Door.Inside; Entry.Opens -> Door.Opens; Entry.Alone -> Door.Alone }
    override val yields get() = tool.yieldsToSteer
    override val available get() = tool.available(ctx)
    override val offered get() = tool.offered(ctx)
    override fun reads(args: JsonObject) = tool.readOnly && tool.readOnly(args)
    override fun judged(args: JsonObject) = tool.approvalRisk(args)
    override fun card(args: JsonObject) = tool.askFirst(args)
    override fun destination(args: JsonObject) = tool.recipient(args)?.let { Destination(it.number, it.app, it.text) }
    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution =
        try { tool.execute(Args(def, args.fields), ctx) } catch (e: ArgError) { throw ArgProblem(e.field, e.message.orEmpty().removePrefix("${e.field}: ")) }
}
