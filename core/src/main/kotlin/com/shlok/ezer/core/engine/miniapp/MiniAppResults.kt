package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.fail

/** Maps mini app rejection codes to feedback tool errors, including the four previously unmapped codes. */
object MiniAppResults {
    val REJECTIONS: Map<String, String> = mapOf(
        "no_action" to "miniapp.no_action",
        "bad_params" to "miniapp.bad_params",
        "not_write" to "miniapp.not_write",
        "not_query" to "miniapp.not_query",
        "no_row" to "miniapp.no_row",
        "no_batch" to "miniapp.no_batch",
        "already_undone" to "miniapp.already_undone",
        "nothing_to_undo" to "miniapp.nothing_to_undo",
        "bad_manifest" to "miniapp.bad_manifest",
        "sql_error" to "miniapp.sql_error",
        "timeout" to "miniapp.timeout",
        "multiple_statements" to "miniapp.multiple_statements",
        "not_select" to "miniapp.not_select",
        "forbidden_keyword" to "miniapp.forbidden_keyword",
        "internal_table" to "miniapp.internal_table",
        "not_declared" to "miniapp.not_declared",
        "ask_from_ezer" to "miniapp.ask_from_ezer",
        "needs_gesture" to "miniapp.needs_gesture",
        "busy" to "miniapp.busy",
        "ai_timeout" to "miniapp.ai_timeout",
        "ask_failed" to "miniapp.ask_failed",
        "ai_failed" to "miniapp.ai_failed",
        "ai_bad_output" to "miniapp.ai_bad_output",
        "no_sandbox" to "miniapp.no_sandbox",
        "script_failed" to "miniapp.script_failed",
        "script_bad_output" to "miniapp.script_bad_output",
        "script_undeclared_write" to "miniapp.script_undeclared_write",
    )

    private val EXTRA_MESSAGES: Map<String, String> = mapOf(
        "miniapp.not_declared" to "Not run: {detail}. Declare the required capability under uses in app.json.",
        "miniapp.needs_gesture" to "Not run: {detail}. Call this action directly from a user tap.",
        "miniapp.busy" to "Not run: {detail}. Wait for the running call to finish and try again.",
        "miniapp.ai_timeout" to "Stopped: {detail}.",
    )

    internal fun rejected(r: ActionResult.Rejected): ToolExecution {
        val key = REJECTIONS[r.code]
        val message = when {
            key != null && Feedback.has(key) -> Feedback.format(key, "detail" to r.message)
            key != null && key in EXTRA_MESSAGES -> EXTRA_MESSAGES.getValue(key).replace("{detail}", r.message)
            else -> Feedback.format("miniapp.rejected", "detail" to r.message)
        }
        return fail("miniapp_${r.code}", message)
    }

    fun messageFor(r: ActionResult.Rejected): String {
        val key = REJECTIONS[r.code]
        return when {
            key != null && Feedback.has(key) -> Feedback.format(key, "detail" to r.message)
            key != null && key in EXTRA_MESSAGES -> EXTRA_MESSAGES.getValue(key).replace("{detail}", r.message)
            else -> Feedback.format("miniapp.rejected", "detail" to r.message)
        }
    }
}
