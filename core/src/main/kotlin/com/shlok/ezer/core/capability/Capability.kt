package com.shlok.ezer.core.capability

import com.shlok.ezer.core.screen.uistate.ScreenFamily
import com.shlok.ezer.core.screen.uistate.Surface
import com.shlok.ezer.core.safety.guard.OffScreenGuard
import com.shlok.ezer.core.engine.knowledge.BundledScripts
import com.shlok.ezer.core.screen.observation.Look
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonObject

sealed interface CapabilityStatus {
    data object Available : CapabilityStatus
    
    data class Degraded(val reason: String) : CapabilityStatus
    data class Unavailable(val reason: String) : CapabilityStatus
}

class PromptEnv(
    val offered: Set<String>, val inlineScreen: Boolean, val screens: Int = 1,
    
    val open: Set<String>? = null,
    
    val openScreens: Int = screens,
) {
    
    fun isOpen(id: String): Boolean = open == null || id in open

    
    fun gate(text: String): String = text.lines().mapNotNull { line ->
        val m = NEEDS.find(line) ?: return@mapNotNull line
        val tools = m.groupValues[2].split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (tools.all { it in offered }) m.groupValues[1] + m.groupValues[3] else null
    }.joinToString("\n")

    private companion object {
        val NEEDS = Regex("^(\\s*)<!-- needs: ([a-z0-9_, ]+) -->\\s?(.*)$")
    }
}

internal fun interface PromptSections {
    fun sections(env: PromptEnv): List<String>
}

internal interface Capability : PromptSections {
    val id: String

    fun status(): CapabilityStatus

    
    val folds: Boolean get() = false

    
    val dynamicAvailability: Boolean get() = false

    
    fun preload(task: String): Boolean = false

    
    fun userWords(text: String): String = text

    
    fun tools(): List<AgentTool>

    
    val family: ScreenFamily? get() = null

    
    val surface: Surface? get() = null

    
    val scripts: BundledScripts? get() = null

    
    fun onTaskStart(ctx: ToolContext) {}

    
    fun onTaskEnd(ctx: ToolContext) {}

    
    fun onUserAnswered(ctx: ToolContext) {}

    
    fun onOutwardStart(ctx: ToolContext, site: String) {}

    fun onOutwardEnd(ctx: ToolContext, site: String, done: Boolean) {}

    
    suspend fun beforeWrite(ctx: ToolContext, verb: Verb?, outward: Boolean): Paced = Paced.NONE

    
    fun afterWrite(ctx: ToolContext, verb: Verb?, result: JsonObject) {}

    
    fun guard(): OffScreenGuard? = null

    
    suspend fun freshLook(ctx: ToolContext, withImage: Boolean): Look? = null
}

internal class Paced(val waitMs: Long = 0, val idleScrolls: Int = 0, val stop: ToolExecution? = null) {
    companion object {
        val NONE = Paced()
    }
}

class CapabilityKey<T : Any>(val name: String)
