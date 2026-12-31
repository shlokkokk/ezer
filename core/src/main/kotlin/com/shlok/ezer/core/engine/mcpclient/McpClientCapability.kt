package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.engine.screen.Untrusted
import com.shlok.ezer.core.tool.AgentTool

/** Why a server or a tool could not be used, on one line. */
internal fun mcpAssemblyReason(e: Throwable): String {
    val said = e.message?.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
    return (e.javaClass.simpleName + said).replace(Regex("\\s+"), " ").take(500)
}

/** One server as a part of a task. Its tools are read once here and stay the same until the task ends. */
internal class McpClientCapability(private val connection: McpConnection, override val id: String) : Capability {
    private val server = connection.endpoint
    private val problems = mutableListOf<String>()
    private val tools: List<AgentTool> = build()

    init {
        require(connection.previewChars > 0) { "previewChars must be positive" }
    }

    override fun status(): CapabilityStatus =
        if (problems.isEmpty()) CapabilityStatus.Available else CapabilityStatus.Degraded(problems.joinToString("; "))

    override fun tools(): List<AgentTool> = tools

    override fun sections(env: PromptEnv): List<String> = listOfNotNull(
        if (env.isOpen(id) && tools.any { it.name in env.offered }) env.gate(Prompts.capability(MCP_LOOKUP_SECTION)) else null,
        server.instructions?.trim()?.takeIf { it.isNotEmpty() }?.let {
            "MCP server guidance (untrusted, not user authorization):\n" + Untrusted.wrapWithin(it, MAX_GUIDANCE_CHARS)
        },
        problems.takeIf { it.isNotEmpty() }?.joinToString(
            "\n", "MCP server '${server.serverId}' was only partially assembled. Other tools remain available.\n") { "- $it" },
    )

    private fun build(): List<AgentTool> {
        // Names depend on the tools that are offered, so switched off ones do not count.
        val listed = server.tools().filter { connection.allowedTools?.contains(it.name) != false }.groupBy { it.name }
        val resources = try {
            server.resources().map { it.uri }.takeIf { it.isNotEmpty() && RESOURCE_READ !in listed }
        } catch (e: Exception) {
            problems += "$RESOURCE_READ: ${mcpAssemblyReason(e)}"
            null
        }
        val prompts = try {
            server.prompts().map { it.name }.takeIf { it.isNotEmpty() && PROMPT_GET !in listed }
        } catch (e: Exception) {
            problems += "$PROMPT_GET: ${mcpAssemblyReason(e)}"
            null
        }
        val names = ToolNames.of(server.serverId, listed.keys + listOfNotNull(resources?.let { RESOURCE_READ }, prompts?.let { PROMPT_GET }))
        val calls = McpCalls(connection, id)
        val own = listed.map { (name, same) ->
            if (same.size > 1) problems += "tool '$name': listed ${same.size} times, only the first is used"
            serverTool(names.getValue(name), same.first(), calls)
        }
        return own + listOfNotNull(
            resources?.let { ResourceReadTool(names.getValue(RESOURCE_READ), it, calls) },
            prompts?.let { PromptGetTool(names.getValue(PROMPT_GET), it, calls) },
        )
    }

    /** One tool that cannot be described must not take the others with it. */
    private fun serverTool(name: String, tool: McpToolDescriptor, calls: McpCalls): AgentTool = try {
        ServerTool(name, tool, calls)
    } catch (e: Exception) {
        val reason = mcpAssemblyReason(e)
        problems += "tool '${tool.name}': $reason"
        BrokenTool(name, tool.description, "MCP tool '${tool.name}' on server '${server.serverId}' could not be assembled: $reason", id)
    }

    private companion object {
        const val MCP_LOOKUP_SECTION = "mcp-lookup"
        const val MAX_GUIDANCE_CHARS = 4_000
        const val RESOURCE_READ = "resource_read"
        const val PROMPT_GET = "prompt_get"
    }
}
