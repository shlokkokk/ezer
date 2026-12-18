package com.shlok.ezer.core.cap.root

import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ToolContext

internal const val ROOT = "root"

interface RootPort {
    
    suspend fun run(command: String, timeoutMs: Long): RootRun
}

sealed interface RootRun {
    
    data class Done(
        val exitCode: Int, val timedOut: Boolean, val stdout: String, val stderr: String, val droppedBytes: Long, val durationMs: Long,
    ) : RootRun

    
    data object Denied : RootRun

    
    data object NoAnswer : RootRun

    
    data object Unavailable : RootRun
}

internal class RootCapability(val port: RootPort) : Capability {
    override val id = ROOT

    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = RootGroup.tools

    override fun sections(env: PromptEnv): List<String> =
        if (RootGroup.tools.any { it.name in env.offered }) listOf(env.gate(Prompts.capability(ROOT))) else emptyList()

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = this
    }

    companion object {
        val KEY = CapabilityKey<RootCapability>(ROOT)
    }
}

internal val ToolContext.rootPort: RootPort? get() = this[RootCapability.KEY]?.port
