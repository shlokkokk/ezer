package com.shlok.ezer.core.tool

import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.model.Part
import kotlinx.serialization.json.JsonObject

internal suspend fun com.shlok.ezer.core.tool.ToolDispatcher.execute(call: Part.ToolCall, step: Int? = null, sub: SubActions? = null): ToolExecution =
    execute(call, ActionPass(), step, sub)

internal fun isWritingTool(name: String, @Suppress("UNUSED_PARAMETER") args: JsonObject): Boolean = toolDispatcher(FakeScreen()).writesScreen(name)

internal fun isSandboxTool(name: String): Boolean = toolDispatcher(FakeScreen()).index[name]?.capability == "sandbox"

internal suspend fun com.shlok.ezer.core.engine.tool.ToolDispatcher.execute(call: Part.ToolCall, step: Int? = null, sub: SubActions? = null): ToolExecution =
    execute(call, ActionPass(), step, sub)
