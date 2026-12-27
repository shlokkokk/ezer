package com.shlok.ezer.core.engine.channels

import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.str
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

interface ChannelOwnerPort {
    fun channels(): List<String>
    suspend fun send(text: String, channel: String? = null): ChannelOwnerResult
}

data class ChannelOwnerResult(
    val status: Status,
    val message: String? = null,
) {
    enum class Status { Delivered, Uncertain, Failed, Unavailable }
}

internal class ChannelOwnerCapability(
    private val port: ChannelOwnerPort?,
) : Capability {
    override val id: String = CHANNEL_OWNER

    override fun status(): CapabilityStatus =
        if (port == null) CapabilityStatus.Unavailable("channel_owner_unavailable") else CapabilityStatus.Available

    override fun tools(): List<AgentTool> =
        if (port == null) emptyList() else channelOwnerAgentTools

    override fun sections(env: PromptEnv): List<String> {
        val active = port ?: return emptyList()
        if (!env.isOpen(id) || SEND_OWNER !in env.offered) return emptyList()
        val bound = active.channels()
        val detail = if (bound.isEmpty()) {
            "No messaging channels are currently bound to the owner."
        } else {
            "Bound channels: ${bound.joinToString(", ")} (default: ${bound.first()})."
        }
        return listOf(
            "$detail Use $SEND_OWNER once at the end only when the user asked for it. Never repeat on your own. Delivered does not mean read.",
        )
    }

    override fun onTaskStart(ctx: ToolContext) {
        if (port != null) ctx[KEY] = port
    }

    companion object {
        const val CHANNEL_OWNER = "channel_owner"
        const val SEND_OWNER = "channel_send_owner"
        const val TEXT_MAX = 4000
        val KEY = CapabilityKey<ChannelOwnerPort>("channel_owner_port")
    }
}

private val channelOwnerToolDef = ToolDef(
    name = ChannelOwnerCapability.SEND_OWNER,
    description = "Send a message to the owner on a bound messaging channel. Call once at the end only when requested; never repeat on your own.",
    props = mapOf(
        "text" to str("Message text to send (1 to 4000 characters)."),
        "channel" to str(
            "Optional channel id; defaults to the first bound channel.",
            enum = listOf("telegram", "discord", "slack"),
        ),
    ),
    required = listOf("text"),
)

internal object ChannelSendOwnerTool : AgentTool {
    override val def: ToolDef = channelOwnerToolDef
    override val verb: Verb = Verb.ChannelSendOwner
    override val capability: String = ChannelOwnerCapability.CHANNEL_OWNER
    override val offScreen: Boolean = true
    override val risk: Risk = Risk.Write
    override val logged: Boolean = true

    override fun available(ctx: ToolContext): Boolean = ctx[ChannelOwnerCapability.KEY] != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val port = ctx[ChannelOwnerCapability.KEY]
            ?: return fail("channel_owner_unavailable", "No owner channel port is available.", recoverable = false)
        val text = a.str("text", min = 1, max = ChannelOwnerCapability.TEXT_MAX)
            ?: return fail("invalid_arguments", "text: required", recoverable = true)
        val channel = a.str("channel", min = 1, max = 32)
        val res = port.send(text, channel)
        val statusStr = res.status.name.lowercase()
        return ToolExecution(
            buildJsonObject {
                put("ok", res.status == ChannelOwnerResult.Status.Delivered)
                put("status", statusStr)
                if (!res.message.isNullOrBlank()) put("text", res.message)
            },
        )
    }
}

internal val channelOwnerAgentTools: List<AgentTool> = listOf(ChannelSendOwnerTool)
