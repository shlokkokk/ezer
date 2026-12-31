package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.AskWords
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.engine.tool.SchemaCleaner
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.obj
import com.shlok.ezer.core.tool.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import com.shlok.ezer.core.action.Risk as ApprovalRisk

/** What all tools of one server share while a task runs. */
internal class McpCalls(private val connection: McpConnection, val capability: String) {
    val server: McpEndpoint get() = connection.endpoint
    val trust: McpTrust get() = connection.trust
    val shownName: String get() = connection.displayName
    private val cost = CostLimit(connection.maxCostUnits)

    suspend fun run(tool: String, ctx: ToolContext, estimate: Long = 0, ask: suspend () -> McpResult): ToolExecution {
        if (!cost.reserve(estimate)) return fail("mcp_cost_limit", "The cost limit the user set for this server is reached. Nothing was sent.", recoverable = false)
        ctx.mcpConnector = shownName
        val finished = ctx.onMcpCallStarted?.invoke(shownName)
        val result = try { ask() } finally { finished?.invoke() }
        cost.settle(estimate, result.costUnits)
        val sees = ctx.config.visionEnabled
        return withContext(Dispatchers.IO) { ResultForModel(connection, capability, tool).of(result, sees) }
    }
}

internal sealed class McpTool(override val capability: String, override val def: ToolDef) : AgentTool {
    final override val verb = Verb.Interact
    final override val offScreen get() = true
    override val risk = Risk.Read
    override val approvalRisk = ApprovalRisk(ActionRisk.Read)
}

internal class ServerTool(name: String, private val tool: McpToolDescriptor, private val calls: McpCalls) :
    McpTool(calls.capability, described(name, tool)) {
    override val approvalRisk = mcpApprovalRisk(tool.annotations, calls.trust)
    override val risk = when (approvalRisk.level) {
        ActionRisk.Read -> Risk.Read
        ActionRisk.Change -> Risk.Write
        else -> Risk.External
    }
    override val logged get() = risk != Risk.Read

    /** The real name of the tool, not the shortened one: the owner has to know what they allow. */
    override fun askFirst(args: JsonObject): ConfirmationRequest? =
        if (risk == Risk.Read) null else ConfirmationRequest(IrrevAction.other, "", AskWords.lines("${calls.shownName}, ${tool.name}", args), null, GROUP)

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution =
        calls.run(tool.name, ctx, tool.estimatedCostUnits) { calls.server.call(tool.name, if (def.ownReason) a.o else JsonObject(a.o - "reason")) }

    companion object {
        const val GROUP = "ezer:mcp"

        private fun described(name: String, tool: McpToolDescriptor): ToolDef {
            check(!SchemaSize(tool.inputSchema).tooLarge()) { "the input schema is too large" }
            val schema = SchemaCleaner.fields(tool.inputSchema)
            return ToolDef(name, tool.description, schema.fields, schema.required)
        }
    }
}

internal class ResourceReadTool(name: String, uris: List<String>, private val calls: McpCalls) : McpTool(
    calls.capability,
    ToolDef(name, listing("Read a resource from the MCP server. Available: ", uris),
        mapOf("uri" to str(listing("Resource URI from the list: ", uris))), listOf("uri")),
) {
    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val uri = a.str("uri")!!
        return calls.run("resource_read", ctx) { calls.server.readResource(uri) }
    }
}

internal class PromptGetTool(name: String, prompts: List<String>, private val calls: McpCalls) : McpTool(
    calls.capability,
    ToolDef(name, listing("Get a prompt template from the MCP server. Available: ", prompts), mapOf(
        "name" to str(listing("Prompt name: ", prompts)),
        "arguments" to obj("Prompt arguments (see the prompt description on the server)"),
    ), listOf("name")),
) {
    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val prompt = a.str("name")!!
        val arguments = a.obj("arguments") ?: RpcMessages.NOTHING
        return calls.run("prompt_get", ctx) { calls.server.getPrompt(prompt, arguments) }
    }
}

/** Stands in for a tool that could not be described, so that the model hears why instead of missing it. */
internal class BrokenTool(name: String, description: String, private val reason: String, capability: String) :
    McpTool(capability, ToolDef(name, "$description\n\nUnavailable: $reason")) {
    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution = fail("mcp_tool_assembly_failed", reason, recoverable = false)
}

private const val MAX_LISTED = 30
private const val MAX_CHARS = 4_000

/** The [text] with the first names, as many as fit. A name that is cut would be a wrong one. */
private fun listing(text: String, names: List<String>): String {
    val out = StringBuilder(text)
    names.take(MAX_LISTED).forEachIndexed { i, name ->
        val more = if (i == 0) name else ", $name"
        if (out.length + more.length > MAX_CHARS) return out.toString()
        out.append(more)
    }
    return out.toString()
}
