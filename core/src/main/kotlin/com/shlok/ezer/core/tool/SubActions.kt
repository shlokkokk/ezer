package com.shlok.ezer.core.tool

import com.shlok.ezer.core.model.Part

fun interface SubActions {
    suspend fun run(call: Part.ToolCall): ToolExecution
}
