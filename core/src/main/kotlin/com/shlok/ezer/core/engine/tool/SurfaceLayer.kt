package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Until
import com.shlok.ezer.core.tool.UntilOutcome
import kotlinx.serialization.json.JsonObject

/** A look at the screen right now, in the words and pictures the model gets. */
class Glance(val content: JsonObject, val image: ByteArray?, val imageId: Int, val observations: List<Observation> = emptyList())

/** The screens of a task, as the tools need them. A task without any has [NoSurfaces]. */
internal interface SurfaceLayer {
    /** The one in use. Empty when there is none. */
    val current: String

    /** Goes to the screen a step is meant for. Undone by [leave], unless the step worked: then the task stays there. */
    fun enter(id: String?)
    fun leave(succeeded: Boolean)
    fun surfaceOf(tool: AgentTool?): String?

    /** Why [args] cannot be meant for [tool], such as an element of another screen. */
    fun misaimed(tool: AgentTool, args: JsonObject, tools: ToolIndex): ToolExecution?

    /** A step that came between. The next one is not compared with the screen before it. */
    fun skip()

    /** Runs a step and adds what it did to the screen. */
    suspend fun around(tool: AgentTool, args: JsonObject, inlineScreen: Boolean, body: suspend (reportsEffect: Boolean) -> ToolExecution): ToolExecution
    var captureTargets: Boolean
    fun portRecord(tool: AgentTool?, args: JsonObject): JsonObject
    fun setVisible(ids: Set<String>)
    suspend fun settle(timeoutMs: Long)
    suspend fun visibleText(): List<String>
    suspend fun waitUntil(until: Until, clock: () -> Long, interrupted: () -> Boolean): UntilOutcome
    suspend fun imageNow(): Pair<ByteArray, Int>?
    suspend fun viewNow(): Glance?
    suspend fun mode(): String?
}

internal object NoSurfaces : SurfaceLayer {
    override val current get() = ""
    override var captureTargets = false
    override fun enter(id: String?) = Unit
    override fun leave(succeeded: Boolean) = Unit
    override fun skip() = Unit
    override fun setVisible(ids: Set<String>) = Unit
    override fun surfaceOf(tool: AgentTool?): String? = null
    override fun misaimed(tool: AgentTool, args: JsonObject, tools: ToolIndex): ToolExecution? = null
    override fun portRecord(tool: AgentTool?, args: JsonObject) = JsonObject(emptyMap())
    override suspend fun around(tool: AgentTool, args: JsonObject, inlineScreen: Boolean, body: suspend (Boolean) -> ToolExecution) = body(false)
    override suspend fun settle(timeoutMs: Long) = Unit
    override suspend fun visibleText() = emptyList<String>()
    override suspend fun waitUntil(until: Until, clock: () -> Long, interrupted: () -> Boolean) = UntilOutcome(met = false, UntilOutcome.TIMEOUT, waitedMs = 0)
    override suspend fun imageNow(): Pair<ByteArray, Int>? = null
    override suspend fun viewNow(): Glance? = null
    override suspend fun mode(): String? = null
}
