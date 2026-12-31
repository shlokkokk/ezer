package com.shlok.ezer.core.engine.agent.loop

import com.shlok.ezer.core.engine.agent.progress.CompletionPlanBlock
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.engine.prompt.Feedback
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val PROGRESS_CALL = "task_progress"
private fun Part.isAction() = this is Part.ToolCall && name != PROGRESS_CALL

internal fun List<Part>.firstActionCall(): Part.ToolCall? = firstOrNull { it.isAction() } as Part.ToolCall?

/**
 * The calls in one answer of a model. Some report their progress as a call, which is no step. Of the real calls only the first is done:
 * the model has to see what came of it before the next. Every call gets a result, because servers insist on that.
 */
internal class ReplyCalls(parts: List<Part>, accept: (CompletionPlanBlock.Extracted) -> Boolean) {
    private val calls = parts.filterIsInstance<Part.ToolCall>()
    val actions: List<Part.ToolCall> = calls.filter { it.isAction() }
    val action: Part.ToolCall? get() = actions.firstOrNull()
    val isEmpty: Boolean get() = calls.isEmpty()

    /** Read at once, also when the step then fails. */
    private val reports: Map<String, Part.ToolResult> = calls.filterNot { it.isAction() }.associate { call ->
        val fine = accept(CompletionPlanBlock.fromCall(call.argsJson))
        call.id to result(call, if (fine) null else "invalid_task_progress", "progress_call_format")
    }

    fun results(executed: Part.ToolResult? = null): Message =
        answer { call -> executed?.takeIf { it.callId == call.id } ?: reports[call.id] ?: result(call, "parallel_tool_call_skipped", "parallel_call_skipped") }

    /** The answer was cut off, so nothing of it was done. */
    fun truncated(): Message = answer { call -> reports[call.id] ?: result(call, TRUNCATED_CALL, "truncated_call") }

    private fun answer(of: (Part.ToolCall) -> Part.ToolResult) = Message(Role.Tool, calls.map(of), Author.Ezer)

    private fun result(call: Part.ToolCall, error: String?, message: String) = Part.ToolResult(call.id, buildJsonObject {
        put("ok", error == null)
        if (error != null) put("error", error)
        put("message", Feedback[message])
    }.toString(), isError = error != null)

    companion object { const val TRUNCATED_CALL = "truncated_tool_call" }
}
