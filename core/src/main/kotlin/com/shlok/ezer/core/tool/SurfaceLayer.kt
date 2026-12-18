package com.shlok.ezer.core.tool

import kotlinx.serialization.json.JsonObject

internal interface SurfaceLayer {
    
    val current: String

    
    fun enter(id: String?)

    
    fun leave(succeeded: Boolean)

    
    fun surfaceOf(tool: AgentTool?): String?

    
    fun misaimed(tool: AgentTool, args: JsonObject, tools: ToolIndex): ToolExecution?

    
    fun skip()

    
    suspend fun around(tool: AgentTool, args: JsonObject, inlineScreen: Boolean, body: suspend (reportsEffect: Boolean) -> ToolExecution): ToolExecution

    
    var captureTargets: Boolean

    
    fun portRecord(tool: AgentTool?, args: JsonObject): JsonObject

    
    fun setVisible(ids: Set<String>)

    
    suspend fun settle(timeoutMs: Long)

    
    suspend fun visibleText(): List<String>

    
    suspend fun waitUntil(until: Until, clock: () -> Long, interrupted: () -> Boolean): UntilOutcome

    
    suspend fun imageNow(): Pair<ByteArray, Int>?

    
    suspend fun viewNow(): ToolDispatcher.Glance?

    
    suspend fun mode(): String?
}

internal object NoSurfaces : SurfaceLayer {
    override val current: String get() = ""
    override fun enter(id: String?) {}
    override fun leave(succeeded: Boolean) {}
    override fun surfaceOf(tool: AgentTool?): String? = null
    override fun misaimed(tool: AgentTool, args: JsonObject, tools: ToolIndex): ToolExecution? = null
    override fun skip() {}
    override suspend fun around(tool: AgentTool, args: JsonObject, inlineScreen: Boolean, body: suspend (reportsEffect: Boolean) -> ToolExecution) = body(false)
    override var captureTargets: Boolean = false
    override fun portRecord(tool: AgentTool?, args: JsonObject) = JsonObject(emptyMap())
    override fun setVisible(ids: Set<String>) {}
    override suspend fun settle(timeoutMs: Long) {}
    override suspend fun visibleText(): List<String> = emptyList()
    override suspend fun waitUntil(until: Until, clock: () -> Long, interrupted: () -> Boolean) = UntilOutcome(false, UntilOutcome.TIMEOUT, 0)
    override suspend fun imageNow(): Pair<ByteArray, Int>? = null
    override suspend fun viewNow(): ToolDispatcher.Glance? = null
    override suspend fun mode(): String? = null
}
