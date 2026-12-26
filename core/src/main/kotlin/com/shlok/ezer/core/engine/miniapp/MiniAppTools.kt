package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.FileChange
import com.shlok.ezer.core.miniapp.FileEdit
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.SaveRequest
import com.shlok.ezer.core.model.TokenEstimate
import com.shlok.ezer.core.model.takeWhole
import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.Concurrency
import com.shlok.ezer.core.tool.Entry
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.bool
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.obj
import com.shlok.ezer.core.tool.objArray
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.tool.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val MAX_FILE_TOKENS = 8_000
private const val CHARS_PER_TOKEN_EST = 4
private const val MAX_ID = 80
private const val MAX_PATH = 200
private const val MAX_ACTION = 40
private const val MAX_SQL = 4_000
private const val MAX_NOTE = 500
private const val MAX_ITEMS = 200

private fun MiniAppCapability.checkScope(id: String): ToolExecution? {
    val scope = spec.miniappScope ?: return null
    if (id != scope) {
        return fail("miniapp_out_of_scope", "this task is limited to mini app \"$scope\", not \"$id\"")
    }
    return null
}

private fun noAppResult(id: String): ToolExecution =
    ToolExecution(MiniAppResults.noApp(id))

private fun rowsResult(r: ActionResult.Rows): ToolExecution =
    ToolExecution(MiniAppResults.rows(r, null) { it })

private fun rejectedResult(id: String, r: ActionResult.Rejected): ToolExecution =
    ToolExecution(MiniAppResults.rejected(id, r))

private fun outcomeResult(cap: MiniAppCapability, id: String, r: ActionResult): ToolExecution =
    when (r) {
        is ActionResult.Rows -> rowsResult(r)
        is ActionResult.Rejected -> rejectedResult(id, r)
        else -> ToolExecution(MiniAppResults.outcome(id, r, { cap.nameOf(id) }) { it })
    }

private fun parseFileChanges(arr: JsonArray): Result<List<FileChange>> = runCatching {
    arr.mapIndexed { i, el ->
        val obj = el as? JsonObject ?: throw IllegalArgumentException("files[$i] must be an object")
        val path = (obj["path"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw IllegalArgumentException("files[$i].path is required")
        val content = (obj["content"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val delete = when (val d = obj["delete"]) {
            null -> false
            is JsonPrimitive -> if (!d.isString && (d.content == "true" || d.content == "false")) {
                d.content == "true"
            } else {
                throw IllegalArgumentException("files[$i].delete must be a boolean")
            }
            else -> throw IllegalArgumentException("files[$i].delete must be a boolean")
        }
        val editsArr = obj["edits"] as? JsonArray
        val edits = editsArr?.mapIndexed { j, editEl ->
            val eo = editEl as? JsonObject ?: throw IllegalArgumentException("files[$i].edits[$j] must be an object")
            val find = (eo["find"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: throw IllegalArgumentException("files[$i].edits[$j].find is required")
            val replace = (eo["replace"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: throw IllegalArgumentException("files[$i].edits[$j].replace is required")
            val expect = when (val ex = eo["expect"]) {
                null -> 1
                is JsonPrimitive -> if (!ex.isString) {
                    ex.content.toIntOrNull()
                        ?: throw IllegalArgumentException("files[$i].edits[$j].expect must be an integer")
                } else {
                    throw IllegalArgumentException("files[$i].edits[$j].expect must be an integer")
                }
                else -> throw IllegalArgumentException("files[$i].edits[$j].expect must be an integer")
            }
            FileEdit(find, replace, expect)
        }.orEmpty()
        FileChange(path = path, content = content, edits = edits, delete = delete)
    }
}

private fun clipToTokens(text: String, maxTokens: Int): Pair<String, Boolean> {
    if (TokenEstimate.of(text) <= maxTokens) return text to false
    var hi = minOf(text.length, maxTokens * CHARS_PER_TOKEN_EST + 256)
    var lo = 0
    while (lo < hi) {
        val mid = (lo + hi + 1) / 2
        if (TokenEstimate.of(text.takeWhole(mid)) <= maxTokens) lo = mid else hi = mid - 1
    }
    return text.takeWhole(lo) to true
}

internal object MiniAppOpen : AgentTool {
    override val capability: String = MINIAPP
    override val verb: Verb = Verb.MiniAppOpen
    override val label: String = "Open mini app"
    override val risk: Risk = Risk.Read
    override val offScreen: Boolean = true
    override val concurrency: Concurrency = Concurrency.ParallelSafe
    override val entry: Entry = Entry.Opens

    override val def: ToolDef = ToolDef(
        name = "miniapp_open",
        description = "List mini apps, inspect one app's summary card, or read one file from it.",
        props = mapOf(
            "id" to str("Mini app ID. Omit to list all mini apps."),
            "file" to str("Relative file path inside the mini app to read."),
        ),
    )

    override fun available(ctx: ToolContext): Boolean = ctx[MiniAppCapability.KEY] != null

    override suspend fun execute(args: Args, ctx: ToolContext): ToolExecution {
        val cap = ctx[MiniAppCapability.KEY] ?: return fail("miniapp_unavailable", "mini apps are not available")
        val id = args.str("id", min = 1, max = MAX_ID)
        val file = args.str("file", min = 1, max = MAX_PATH)
        if (id == null) {
            val apps = cap.port.list()
            cap.remember(apps)
            val lines = apps.joinToString("\n") { a ->
                val tag = if (a.foreign) " [imported]" else ""
                "- ${a.name} (${a.id})$tag" + if (a.forEzer.isNotBlank()) " · ${a.forEzer}" else ""
            }
            return ok {
                put("count", apps.size)
                put("apps", lines)
            }
        }
        cap.checkScope(id)?.let { return it }
        val imported = cap.port.list().firstOrNull { it.id == id }?.foreign ?: return noAppResult(id)
        if (file == null) {
            val card = cap.port.card(id) ?: return noAppResult(id)
            return ok {
                put("id", id)
                put("imported", imported)
                put("card", card)
            }
        }
        val text = cap.port.file(id, file)
            ?: return fail("miniapp_no_file", Feedback.format("miniapp.no_file", "id" to id, "path" to file))
        val (clipped, truncated) = clipToTokens(text, MAX_FILE_TOKENS)
        return ok {
            put("id", id)
            put("imported", imported)
            put("path", file)
            put("content", clipped)
            if (truncated) put("truncated", true)
        }
    }

    override fun logTarget(args: JsonObject, result: ToolExecution, ctx: ToolContext): String =
        (args["id"] as? JsonPrimitive)?.content ?: "list"
}

internal object MiniAppQuery : AgentTool {
    override val capability: String = MINIAPP
    override val verb: Verb = Verb.MiniAppQuery
    override val label: String = "Query mini app"
    override val risk: Risk = Risk.Read
    override val offScreen: Boolean = true
    override val concurrency: Concurrency = Concurrency.ParallelSafe

    override val def: ToolDef = ToolDef(
        name = "miniapp_query",
        description = "Run a declared query/aggregate action or a read-only SQL query against a mini app.",
        props = mapOf(
            "id" to str("Mini app ID."),
            "action" to str("Declared query or aggregate action name."),
            "sql" to str("Single read-only SELECT or WITH ... SELECT statement."),
            "params" to obj("Action parameters or {\"args\": [...]} for SQL placeholders."),
        ),
        required = listOf("id"),
    )

    override fun available(ctx: ToolContext): Boolean = ctx[MiniAppCapability.KEY] != null

    override suspend fun execute(args: Args, ctx: ToolContext): ToolExecution {
        val cap = ctx[MiniAppCapability.KEY] ?: return fail("miniapp_unavailable", "mini apps are not available")
        val id = args.str("id", min = 1, max = MAX_ID)!!
        cap.checkScope(id)?.let { return it }
        val action = args.str("action", min = 1, max = MAX_ACTION)
        val sql = args.str("sql", min = 1, max = MAX_SQL)
        val params = (args.o["params"] as? JsonObject) ?: JsonObject(emptyMap())
        if (sql != null) cap.note(id, "raw_sql")
        return when (val r = cap.port.query(id, action, sql, params, forModel = true)) {
            is ActionResult.Rows -> rowsResult(r)
            is ActionResult.Rejected -> rejectedResult(id, r)
            else -> fail("miniapp_query_failed", "unexpected query result")
        }
    }

    override fun logTarget(args: JsonObject, result: ToolExecution, ctx: ToolContext): String =
        (args["id"] as? JsonPrimitive)?.content.orEmpty()
}

internal object MiniAppRun : AgentTool {
    override val capability: String = MINIAPP
    override val verb: Verb = Verb.MiniAppRun
    override val label: String = "Run mini app action"
    override val risk: Risk = Risk.Write
    override val offScreen: Boolean = true
    override val logged: Boolean = true

    override val def: ToolDef = ToolDef(
        name = "miniapp_run",
        description = "Execute a declared action on a mini app.",
        props = mapOf(
            "id" to str("Mini app ID."),
            "action" to str("Action name declared in app.json."),
            "params" to obj("Parameters for the action."),
        ),
        required = listOf("id", "action"),
    )

    override fun available(ctx: ToolContext): Boolean {
        val cap = ctx[MiniAppCapability.KEY] ?: return false
        return !cap.spec.readOnly
    }

    override suspend fun execute(args: Args, ctx: ToolContext): ToolExecution {
        val cap = ctx[MiniAppCapability.KEY] ?: return fail("miniapp_unavailable", "mini apps are not available")
        val id = args.str("id", min = 1, max = MAX_ID)!!
        cap.checkScope(id)?.let { return it }
        val action = args.str("action", min = 1, max = MAX_ACTION)!!
        val params = (args.o["params"] as? JsonObject) ?: JsonObject(emptyMap())
        val r = cap.port.run(id, action, params, source = cap.writer, allowAsk = false)
        if (r is ActionResult.Rejected && r.code == "bad_params") {
            cap.note(id, "rejected_params")
        }
        return outcomeResult(cap, id, r)
    }

    override fun logTarget(args: JsonObject, result: ToolExecution, ctx: ToolContext): String =
        "${(args["id"] as? JsonPrimitive)?.content.orEmpty()}:${(args["action"] as? JsonPrimitive)?.content.orEmpty()}"
}

internal object MiniAppUndo : AgentTool {
    override val capability: String = MINIAPP
    override val verb: Verb = Verb.MiniAppUndo
    override val label: String = "Undo mini app batch"
    override val risk: Risk = Risk.Write
    override val offScreen: Boolean = true
    override val logged: Boolean = true

    override val def: ToolDef = ToolDef(
        name = "miniapp_undo",
        description = "Undo a previously written batch in a mini app.",
        props = mapOf(
            "id" to str("Mini app ID."),
            "batch" to int("Batch number to undo.", min = 1, max = Int.MAX_VALUE),
        ),
        required = listOf("id", "batch"),
    )

    override fun available(ctx: ToolContext): Boolean {
        val cap = ctx[MiniAppCapability.KEY] ?: return false
        return !cap.spec.readOnly
    }

    override suspend fun execute(args: Args, ctx: ToolContext): ToolExecution {
        val cap = ctx[MiniAppCapability.KEY] ?: return fail("miniapp_unavailable", "mini apps are not available")
        val id = args.str("id", min = 1, max = MAX_ID)!!
        cap.checkScope(id)?.let { return it }
        val batch = args.int("batch", min = 1, max = Int.MAX_VALUE)!!.toLong()
        val r = cap.port.undo(id, batch, source = cap.writer)
        return outcomeResult(cap, id, r)
    }

    override fun logTarget(args: JsonObject, result: ToolExecution, ctx: ToolContext): String =
        "${(args["id"] as? JsonPrimitive)?.content.orEmpty()}:batch=${(args["batch"] as? JsonPrimitive)?.content.orEmpty()}"
}

internal object MiniAppSave : AgentTool {
    override val capability: String = MINIAPP
    override val verb: Verb = Verb.MiniAppSave
    override val label: String = "Save mini app"
    override val risk: Risk = Risk.Write
    override val offScreen: Boolean = true
    override val logged: Boolean = true

    override val def: ToolDef = ToolDef(
        name = "miniapp_save",
        description = "Create a new mini app or save a new version of an existing mini app.",
        props = mapOf(
            "id" to str("Mini app ID to edit. Omit to create a new mini app."),
            "baseVersion" to int("Current version when editing.", min = 1, max = Int.MAX_VALUE),
            "manifest" to obj("Full app.json manifest."),
            "manifestPatch" to objArray("RFC 6902 patch operations for app.json.", max = MAX_ITEMS),
            "files" to objArray("File changes to apply.", max = MAX_ITEMS),
            "note" to str("Short version note describing the change."),
            "confirmDestructive" to bool("Confirm destructive schema changes after asking the user."),
        ),
        required = listOf("note"),
    )

    override fun available(ctx: ToolContext): Boolean {
        val cap = ctx[MiniAppCapability.KEY] ?: return false
        return !cap.spec.readOnly && cap.spec.miniappScope == null
    }

    override suspend fun execute(args: Args, ctx: ToolContext): ToolExecution {
        val cap = ctx[MiniAppCapability.KEY] ?: return fail("miniapp_unavailable", "mini apps are not available")
        val filesArr = args.o["files"] as? JsonArray
        val fileChanges = if (filesArr != null) {
            parseFileChanges(filesArr).getOrElse {
                return fail("miniapp_invalid", it.message ?: "invalid files")
            }
        } else {
            emptyList()
        }
        val askedConfirm = args.bool("confirmDestructive", default = false)
        val confirmAllowed = askedConfirm && cap.lossAgreed()
        val req = SaveRequest(
            id = args.str("id", min = 1, max = MAX_ID),
            baseVersion = args.int("baseVersion", min = 1, max = Int.MAX_VALUE),
            manifest = args.o["manifest"] as? JsonObject,
            manifestPatch = args.o["manifestPatch"] as? JsonArray,
            files = fileChanges,
            note = args.str("note", min = 1, max = MAX_NOTE)!!,
            confirmDestructive = confirmAllowed,
            conversationId = ctx.config.conversationId,
        )
        val outcome = cap.port.save(req)
        when (outcome) {
            is SaveOutcome.NeedsConfirm -> {
                cap.lossRefused()
                if (askedConfirm && !confirmAllowed) {
                    val base = MiniAppResults.save(outcome, cap.port)
                    val baseMsg = base["message"]?.let { (it as? JsonPrimitive)?.content }.orEmpty()
                    val msg = if (Feedback.has("miniapp.needs_confirm_unasked")) {
                        Feedback.format("miniapp.needs_confirm_unasked", "items" to baseMsg)
                    } else {
                        baseMsg
                    }
                    return ToolExecution(
                        buildJsonObject {
                            base.forEach { (k, v) -> put(k, v) }
                            put("message", msg)
                        },
                    )
                }
                return ToolExecution(MiniAppResults.save(outcome, cap.port))
            }
            is SaveOutcome.Saved -> {
                cap.lossSaved()
                cap.named(outcome.entry.id, outcome.entry.name, outcome.entry.origin != AppOrigin.Own)
                return ToolExecution(MiniAppResults.save(outcome, cap.port))
            }
            else -> return ToolExecution(MiniAppResults.save(outcome, cap.port))
        }
    }

    override fun logTarget(args: JsonObject, result: ToolExecution, ctx: ToolContext): String =
        (args["id"] as? JsonPrimitive)?.content ?: "new"
}

internal object MiniAppGroup {
    val tools: List<AgentTool> = listOf(MiniAppOpen, MiniAppQuery, MiniAppRun, MiniAppUndo, MiniAppSave)
}
