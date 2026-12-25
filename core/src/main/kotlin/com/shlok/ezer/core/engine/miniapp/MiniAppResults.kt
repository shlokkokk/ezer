package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.MiniAppPort
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.SqlRows
import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.tool.fail
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

const val QUERY_MAX_ROWS = 50
const val QUERY_MAX_TOKENS = 2_000

/** Maps mini app results and rejection codes to tool JSON objects. */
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

    // Kept locally instead of editing prompts/feedback/tools.md.
    val EXTRA_MESSAGES: Map<String, String> = mapOf(
        "miniapp.not_declared" to "Not run: {detail}. Declare the required capability under uses in app.json.",
        "miniapp.needs_gesture" to "Not run: {detail}. Call this action directly from a user tap.",
        "miniapp.busy" to "Not run: {detail}. Wait for the running call to finish and try again.",
        "miniapp.ai_timeout" to "Stopped: {detail}.",
    )

    fun messageFor(r: ActionResult.Rejected): String {
        val key = REJECTIONS[r.code]
        return when {
            key != null && Feedback.has(key) -> Feedback.format(key, "detail" to r.message)
            key != null && key in EXTRA_MESSAGES -> EXTRA_MESSAGES.getValue(key).replace("{detail}", r.message)
            else -> Feedback.format("miniapp.rejected", "detail" to r.message)
        }
    }

    fun outcome(
        id: String,
        r: ActionResult,
        name: () -> String,
        mark: (String) -> String = { it },
    ): JsonObject = when (r) {
        is ActionResult.Wrote -> buildJsonObject {
            put("ok", true)
            put("id", id)
            put("name", name())
            put("batch", r.batch)
            put("op", r.op)
            put("rows", JsonArray(r.rows.map(::JsonPrimitive)))
            r.note?.let { put("note", mark(it)) }
        }
        is ActionResult.Rows -> rows(r, null, mark)
        is ActionResult.Rejected -> rejected(id, r)
        is ActionResult.Deferred -> fail("miniapp_deferred", "action \"${r.action}\" is deferred").content
    }

    fun rows(
        r: ActionResult.Rows,
        note: String? = null,
        mark: (String) -> String = { it },
    ): JsonObject {
        val rawRows = r.rows.map { row ->
            row.map { el ->
                when (el) {
                    is JsonPrimitive -> if (el.isString) el.content else el.content
                    else -> el.toString()
                }
            }
        }
        val rendered = ReadOnlySql.render(SqlRows(r.columns, rawRows, r.total), QUERY_MAX_ROWS, QUERY_MAX_TOKENS)
        return buildJsonObject {
            put("ok", true)
            put("table", mark(rendered.text))
            put("shown", rendered.shown)
            put("total", rendered.total)
            put("truncated", rendered.truncated)
            note?.let { put("note", mark(it)) }
        }
    }

    fun rejected(id: String, r: ActionResult.Rejected): JsonObject =
        buildJsonObject {
            fail("miniapp_${r.code}", messageFor(r)).content.forEach { (k, v) -> put(k, v) }
            put("id", id)
        }

    fun noApp(id: String): JsonObject =
        fail("miniapp_no_app", Feedback.format("miniapp.no_app", "id" to id)).content

    fun save(outcome: SaveOutcome, port: MiniAppPort, createdHint: Boolean = false): JsonObject = when (outcome) {
        is SaveOutcome.Saved -> buildJsonObject {
            put("ok", true)
            put("id", outcome.entry.id)
            put("name", outcome.entry.name)
            put("version", outcome.entry.version)
            put("created", outcome.created || createdHint)
            if (outcome.steps.isNotEmpty()) {
                put("steps", JsonArray(outcome.steps.map(::JsonPrimitive)))
            }
            port.card(outcome.entry.id)?.let { put("card", it) }
        }
        is SaveOutcome.Invalid -> fail("miniapp_invalid", outcome.issues.joinToString("; ")).content
        is SaveOutcome.NeedsConfirm -> buildJsonObject {
            put("ok", false)
            put("error", "miniapp_needs_confirm")
            put("message", outcome.destructive.joinToString("; ") { "${it.what} (${it.rowsWithValue} rows)" })
            put("destructive", JsonArray(outcome.destructive.map { d ->
                buildJsonObject {
                    put("what", d.what)
                    put("rowsWithValue", d.rowsWithValue)
                }
            }))
        }
        is SaveOutcome.Conflict -> fail("miniapp_conflict", "version conflict: current version is ${outcome.current}").content
        is SaveOutcome.ProbeFailed -> fail("miniapp_probe_failed", outcome.errors.joinToString("; ")).content
    }
}
