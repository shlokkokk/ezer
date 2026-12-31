package com.shlok.ezer.core.cap.channel

import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.str
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

interface ChannelOwnerPort {
    
    fun channels(): List<String>

    
    suspend fun send(text: String, channel: String? = null): ChannelOwnerResult
}

data class ChannelOwnerResult(val status: Status, val message: String? = null) {
    enum class Status { Delivered, Uncertain, Failed, Unavailable }
}

internal class ChannelOwnerCapability(private val port: ChannelOwnerPort?) : Capability {
    override val id: String = CHANNEL_OWNER

    override fun status(): CapabilityStatus =
        if (port != null) CapabilityStatus.Available else CapabilityStatus.Unavailable("owner push channel not bound")

    override fun tools(): List<AgentTool> = if (port == null) emptyList() else channelOwnerAgentTools

    override fun sections(env: PromptEnv): List<String> {
        if (port == null || !env.isOpen(id) || SEND_OWNER !in env.offered) return emptyList()
        val bound = port.channels()
        val where = if (bound.isEmpty()) "No channel is bound right now; a send will report unavailable. "
            else "Bound channels: ${bound.joinToString()} (default: ${bound.first()}). "
        return listOf(SECTION_HEAD + where + SECTION_TAIL)
    }

    override fun onTaskStart(ctx: ToolContext) {
        port?.let { ctx[KEY] = it }
    }

    companion object {
        const val CHANNEL_OWNER = "channel_owner"
        const val SEND_OWNER = "channel_send_owner"
        
        const val TEXT_MAX = 4000
        val KEY = CapabilityKey<ChannelOwnerPort>(CHANNEL_OWNER)

        
        private const val SECTION_HEAD = "Owner channel push: the owner's messaging chat (Telegram, Discord or Slack) can receive this task's result. " +
            "Use it only when the user asked to get the result or be told there, in any wording or turn. "
        private const val SECTION_TAIL =
            "Call channel_send_owner once, when the task is done, with only the final result and any honest uncertainty; " +
            "pass channel only when the user named one. " +
            "A delivered status means the channel accepted the text, not that the owner has read it. " +
            "If delivery fails or is uncertain, report exactly that and never resend on your own. " +
            "Never use a messaging app or a browser chat as a substitute for this tool."
    }
}

internal val channelOwnerAgentTools: List<AgentTool> = listOf(ChannelSendOwner())

private class ChannelSendOwner : AgentTool {
    override val capability = ChannelOwnerCapability.CHANNEL_OWNER
    override val verb = Verb.ChannelSendOwner
    override val risk = Risk.Write
    override val offScreen = true
    override val logged = true
    override val def = ToolDef(
        ChannelOwnerCapability.SEND_OWNER,
        Prompts.tool(ChannelOwnerCapability.SEND_OWNER),
        mapOf(
            "text" to str("Final result text to deliver to the owner's bound chat."),
            "channel" to str("Which bound channel to use; omit for the default.", listOf("telegram", "discord", "slack")),
        ),
        listOf("text"),
    )

    
    override fun available(ctx: ToolContext) = ctx[ChannelOwnerCapability.KEY] != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val port = ctx[ChannelOwnerCapability.KEY]
            ?: return ToolExecution(buildJsonObject {
                put("ok", false)
                put("error", "channel_owner_unavailable")
                put("status", ChannelOwnerResult.Status.Unavailable.name.lowercase())
            })
        val text = a.str("text", min = 1, max = ChannelOwnerCapability.TEXT_MAX)!!
        val result = port.send(text, a.str("channel"))
        return ToolExecution(buildJsonObject {
            put("ok", result.status == ChannelOwnerResult.Status.Delivered)
            put("status", result.status.name.lowercase())
            result.message?.let { put("text", it) }
        })
    }
}
