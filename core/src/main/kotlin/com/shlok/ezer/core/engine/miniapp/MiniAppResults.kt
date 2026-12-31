package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.engine.miniapp.MiniAppCard
import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.MiniAppPort
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.parseManifest
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.tool.fail
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

const val QUERY_MAX_ROWS = 50
const val QUERY_MAX_TOKENS = 2_000

/** What a mini app answered, in the words the model gets. */
object MiniAppResults {
    /** Refusals with a text of their own. Any other code gets the general one. */
    val REJECTIONS: Set<String> = listOf(
        "miniapp.no_app", "miniapp.no_action", "miniapp.bad_params", "miniapp.not_write", "miniapp.not_query", "miniapp.no_row", "miniapp.no_batch",
        "miniapp.already_undone", "miniapp.nothing_to_undo", "miniapp.bad_manifest", "miniapp.sql_error", "miniapp.timeout",
        "miniapp.multiple_statements", "miniapp.not_select", "miniapp.forbidden_keyword", "miniapp.internal_table", "miniapp.not_declared",
        "miniapp.ask_from_ezer", "miniapp.needs_gesture", "miniapp.busy", "miniapp.ask_failed", "miniapp.ai_failed", "miniapp.ai_timeout",
        "miniapp.ai_bad_output", "miniapp.no_sandbox", "miniapp.script_failed", "miniapp.script_bad_output", "miniapp.script_undeclared_write",
    ).mapTo(HashSet()) { it.removePrefix("miniapp.") }

    fun messageFor(id: String, r: ActionResult.Rejected): String =
        Feedback.format(if (r.code in REJECTIONS) "miniapp.${r.code}" else "miniapp.rejected", "id" to id, "detail" to r.message)

    fun outcome(
        id: String,
        r: ActionResult,
        name: () -> String,
        mark: (String) -> String = { it },
    ): JsonObject = when (r) {
        is ActionResult.Wrote -> buildJsonObject {
            put("ok", true)
            put("app", name())
            put("batch", r.batch)
            put("op", r.op)
            put("rows", JsonArray(r.rows.map(::JsonPrimitive)))
            r.note?.let { put("note", mark(it)) }
        }
        is ActionResult.Rows -> rows(r, name(), mark)
        is ActionResult.Rejected -> rejected(id, r)
        is ActionResult.Deferred -> error("deferred action ${r.action} was not carried out")
    }

    fun rows(
        r: ActionResult.Rows,
        app: String? = null,
        mark: (String) -> String = { it },
    ): JsonObject {
        val rendered = ReadOnlySql.render(r, QUERY_MAX_ROWS, QUERY_MAX_TOKENS)
        return buildJsonObject {
            put("ok", true)
            app?.let { put("app", it) }
            put("rows", rendered.shown)
            put("total", rendered.total)
            put("truncated", rendered.truncated)
            put("table", mark(rendered.text))
        }
    }

    fun rejected(id: String, r: ActionResult.Rejected): JsonObject =
        fail(r.code, messageFor(id, r)).content

    fun noApp(id: String): JsonObject =
        rejected(id, ActionResult.Rejected("no_app", id))

    fun save(outcome: SaveOutcome, port: MiniAppPort, claimed: Boolean = false): JsonObject = when (outcome) {
        is SaveOutcome.Saved -> buildJsonObject {
            put("ok", true)
            put("id", outcome.entry.id)
            put("app", outcome.entry.name)
            put("version", outcome.entry.version)
            put("created", outcome.created)
            if (outcome.steps.isNotEmpty()) {
                put("steps", JsonArray(outcome.steps.map(::JsonPrimitive)))
            }
            put("card", "miniapp:${outcome.entry.id}")
            port.file(outcome.entry.id, "app.json")?.let { parseManifest(it).getOrNull() }
                ?.let { MiniAppCard.feedsOffNote(it, outcome.entry.feeds) }?.let { put("feedsOff", it) }
        }
        is SaveOutcome.Invalid -> fail("miniapp_invalid", Feedback.format("miniapp.invalid", "issues" to bulletItems(outcome.issues))).content
        is SaveOutcome.NeedsConfirm -> {
            val items = outcome.destructive.joinToString("\n") {
                Feedback.format("miniapp.destructive_item", "what" to it.what, "rows" to it.rowsWithValue)
            }
            fail(
                "miniapp_needs_confirm",
                Feedback.format(if (claimed) "miniapp.needs_confirm_unasked" else "miniapp.needs_confirm", "items" to items),
            ).content
        }
        is SaveOutcome.Conflict -> fail("miniapp_conflict", Feedback.format("miniapp.conflict", "current" to outcome.current)).content
        is SaveOutcome.ProbeFailed -> fail("miniapp_probe_failed", Feedback.format("miniapp.probe_failed", "errors" to bulletItems(outcome.errors))).content
    }

    private fun bulletItems(lines: List<String>): String =
        lines.joinToString("\n") { Feedback.format("miniapp.item", "text" to it) }
}
