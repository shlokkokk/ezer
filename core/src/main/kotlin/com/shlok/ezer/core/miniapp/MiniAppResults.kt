package com.shlok.ezer.core.miniapp

import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.okObj
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

internal const val QUERY_MAX_ROWS = 50
internal const val QUERY_MAX_TOKENS = 2_000

internal object MiniAppResults {
    fun outcome(id: String, r: ActionResult, app: () -> String, table: (String) -> String): JsonObject = when (r) {
        is ActionResult.Wrote -> okObj {
            put("app", app())
            put("batch", r.batch)
            put("op", r.op)
            putJsonArray("rows") { r.rows.forEach { add(JsonPrimitive(it)) } }
            r.note?.let { put("note", it) }
        }
        is ActionResult.Rows -> rows(r, app(), table)
        is ActionResult.Rejected -> rejected(id, r)
        is ActionResult.Deferred -> error("deferred action ${r.action} was not carried out")
    }

    
    fun rows(r: ActionResult.Rows, app: String?, table: (String) -> String): JsonObject {
        val shown = ReadOnlySql.render(r, maxRows = QUERY_MAX_ROWS, maxTokens = QUERY_MAX_TOKENS)
        return okObj {
            app?.let { put("app", it) }
            put("rows", shown.shown)
            put("total", shown.total)
            put("truncated", shown.truncated)
            put("table", table(shown.text))
        }
    }

    
    fun rejected(id: String, r: ActionResult.Rejected): JsonObject =
        fail(r.code, Feedback.format(REJECTIONS[r.code] ?: "miniapp.rejected", "id" to id, "detail" to r.message)).content

    fun noApp(id: String): JsonObject = rejected(id, ActionResult.Rejected("no_app", id))

    
    fun save(r: SaveOutcome, port: MiniAppPort, claimed: Boolean = false): JsonObject = when (r) {
        is SaveOutcome.Saved -> okObj {
            put("id", r.entry.id)
            put("app", r.entry.name)
            put("version", r.entry.version)
            put("created", r.created)
            if (r.steps.isNotEmpty()) putJsonArray("steps") { r.steps.forEach { add(JsonPrimitive(it)) } }
            put("card", "miniapp:${r.entry.id}")
            port.file(r.entry.id, "app.json")?.let { parseManifest(it).getOrNull() }
                ?.let { MiniAppCard.feedsOffNote(it, r.entry.feeds) }?.let { put("feedsOff", it) }
        }
        is SaveOutcome.NeedsConfirm -> {
            val items = r.destructive.joinToString("\n") { Feedback.format("miniapp.destructive_item", "what" to it.what, "rows" to it.rowsWithValue) }
            fail("miniapp_needs_confirm", Feedback.format(if (claimed) "miniapp.needs_confirm_unasked" else "miniapp.needs_confirm", "items" to items)).content
        }
        is SaveOutcome.Invalid -> fail("miniapp_invalid", Feedback.format("miniapp.invalid", "issues" to items(r.issues))).content
        is SaveOutcome.Conflict -> fail("miniapp_conflict", Feedback.format("miniapp.conflict", "current" to r.current)).content
        is SaveOutcome.ProbeFailed -> fail("miniapp_probe_failed", Feedback.format("miniapp.probe_failed", "errors" to items(r.errors))).content
    }

    private fun items(lines: List<String>): String = lines.joinToString("\n") { Feedback.format("miniapp.item", "text" to it) }

    
    private val REJECTIONS = mapOf(
        "no_app" to "miniapp.no_app",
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
        "ask_from_ezer" to "miniapp.ask_from_ezer",
        "ask_failed" to "miniapp.ask_failed",
        "ai_failed" to "miniapp.ai_failed",
        "ai_bad_output" to "miniapp.ai_bad_output",
        "no_sandbox" to "miniapp.no_sandbox",
        "script_failed" to "miniapp.script_failed",
        "script_bad_output" to "miniapp.script_bad_output",
        "script_undeclared_write" to "miniapp.script_undeclared_write",
    )
}
