package com.shlok.ezer.core.action

import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.guard.GuardVerdict
import com.shlok.ezer.core.tool.ToolExecution
import kotlinx.serialization.json.JsonObject

interface FollowUp {
    
    suspend fun resolve(exec: ToolExecution): ToolExecution? = exec

    
    suspend fun present(exec: ToolExecution, verdicts: List<GuardVerdict>): Presented = Presented(exec, exec.content)

    
    fun refused(content: JsonObject) {}

    
    suspend fun approve(request: ConfirmationRequest, taskWide: Boolean = false, byMode: Boolean = false): ToolExecution? = null

    companion object {
        val NONE = object : FollowUp {}
    }
}

data class Presented(val exec: ToolExecution, val content: JsonObject)
