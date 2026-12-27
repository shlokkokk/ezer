package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.FileChange
import com.shlok.ezer.core.miniapp.FileEdit
import com.shlok.ezer.core.miniapp.IndexApp
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.SaveRequest
import com.shlok.ezer.core.model.TokenEstimate
import com.shlok.ezer.core.model.takeWhole
import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.screen.observation.Untrusted
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ArgError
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
import kotlinx.serialization.json.put

private const val MAX_FILE_TOKENS = 8_000
private const val FOR_EZER_CHARS = 60
private const val CHARS_PER_TOKEN_EST = 4
private const val MAX_ID = 80
private const val MAX_PATH = 200
private const val MAX_ACTION = 40
private const val MAX_SQL = 4_000
private const val MAX_NOTE = 500
private const val MAX_ITEMS = 200

private fun untrusted(id: String): (String) -> String = { Untrusted.wrap(it, "miniapp:$id") }

private fun foreignWrap(cap: MiniAppCapability, id: String, text: String): String =
    if (cap.foreign(id)) Untrusted.wrap(text, "miniapp:$id") else text

private fun formatAppLine(app: IndexApp): String {
    val forEzer = app.forEzer.takeIf { it.isNotBlank() }?.let {
        if (it.length > FOR_EZER_CHARS) it.takeWhole(FOR_EZER_CHARS) + "…" else it
    }
    val tables = app.tables.entries.joinToString(", ") { (t, n) -> "$t $n" }.takeIf { it.isNotEmpty() }
    if (!app.foreign) return listOfNotNull(app.id, app.name, forEzer, tables).joinToString(" · ")
    return listOfNotNull(app.id, tables, "imported").joinToString(" · ") + "\n" +
        Untrusted.wrap(listOfNotNull(app.name, forEzer).joinToString(" · "), "miniapp:${app.id}")
}

private fun MiniAppCapability.checkScope(id: String): ToolExecution? {
    val scope = spec.miniappScope ?: return null
    if (id != scope) {
        return fail("miniapp_out_of_scope", Feedback.format("miniapp.out_of_scope", "scope" to scope, "id" to id))
    }
    return null
}

private fun noAppResult(id: String): ToolExecution =
    ToolExecution(MiniAppResults.noApp(id))

private fun rowsResult(id: String, r: ActionResult.Rows): ToolExecution =
    ToolExecution(MiniAppResults.rows(r, null, untrusted(id)))

private fun rejectedResult(id: String, r: ActionResult.Rejected): ToolExecution =
    ToolExecution(MiniAppResults.rejected(id, r))

private fun outcomeResult(cap: MiniAppCapability, id: String, r: ActionResult): ToolExecution =
    when (r) {
        is ActionResult.Rows -> rowsResult(id, r)
        is ActionResult.Rejected -> rejectedResult(id, r)
        else -> ToolExecution(
            MiniAppResults.outcome(id, r, { cap.nameOf(id) }, untrusted(id)),
            committed = r is ActionResult.Wrote,
        )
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
        description = Prompts.tool("miniapp_open"),
        props = mapOf(
            "id" to str("Mini app id, e.g. ledger-3f9a (from miniapp_open without id). Leave out to list all mini apps."),
            "file" to str("Path of one file in the app to read in full, e.g. ui/index.html or app.json. Needs id."),
        ),
    )

    override fun available(ctx: ToolContext): Boolean = ctx[MiniAppCapability.KEY] != null

    override suspend fun execute(args: Args, ctx: ToolContext): ToolExecution {
        val cap = ctx[MiniAppCapability.KEY] ?: return fail("miniapp_unavailable", "mini apps are not available")
        val id = args.str("id", min = 1, max = MAX_ID)
        val file = args.str("file", min = 1, max = MAX_PATH)
        if (id == null) {
            if (file != null) throw ArgError("file", "needs id")
            val apps = cap.port.list().also(cap::remember).filter { cap.spec.miniappScope == null || it.id == cap.spec.miniappScope }
            return ok {
                put("count", apps.size)
                put("apps", apps.joinToString("\n", transform = ::formatAppLine))
                if (apps.isEmpty()) put("note", Feedback["miniapp.none"])
            }
        }
        cap.checkScope(id)?.let { return it }
        if (file == null) {
            val card = cap.port.card(id) ?: return noAppResult(id)
            return ok {
                put("id", id)
                put("card", foreignWrap(cap, id, card))
            }
        }
        val text = cap.port.file(id, file) ?: return if (cap.port.card(id) == null) {
            noAppResult(id)
        } else {
            fail("miniapp_no_file", Feedback.format("miniapp.no_file", "id" to id, "path" to file))
        }
        val (clipped, truncated) = clipToTokens(text, MAX_FILE_TOKENS)
        return ok {
            put("id", id)
            put("path", file)
            put("content", foreignWrap(cap, id, clipped))
            put("truncated", truncated)
            if (truncated) put("note", Feedback.format("miniapp.file_truncated", "shown" to clipped.length, "total" to text.length))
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
        description = Prompts.tool("miniapp_query"),
        props = mapOf(
            "id" to str("Mini app id, e.g. ledger-3f9a (from miniapp_open without id)."),
            "action" to str("A declared query or aggregate action. Give action or sql, not both."),
            "sql" to str("One read-only SELECT (or WITH … SELECT) on this app's tables. Give action or sql, not both."),
            "params" to obj("With action: the action's filter parameters. With sql: {\"args\": [values for each ?]}."),
        ),
        required = listOf("id"),
    )

    override fun available(ctx: ToolContext): Boolean = ctx[MiniAppCapability.KEY] != null

    override suspend fun execute(args: Args, ctx: ToolContext): ToolExecution {
        val cap = ctx[MiniAppCapability.KEY] ?: return fail("miniapp_unavailable", "mini apps are not available")
        val id = args.str("id", min = 1, max = MAX_ID)!!
        val action = args.str("action", min = 1, max = MAX_ACTION)
        val sql = args.str("sql", min = 1, max = MAX_SQL)
        if ((action == null) == (sql == null)) throw ArgError("action", "give either action or sql")
        val params = (args.o["params"] as? JsonObject) ?: JsonObject(emptyMap())
        cap.checkScope(id)?.let { return it }
        if (sql != null) cap.note(id, "raw_sql")
        return when (val r = cap.port.query(id, action, sql, params, forModel = true)) {
            is ActionResult.Rows -> rowsResult(id, r)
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
        description = Prompts.tool("miniapp_run"),
        props = mapOf(
            "id" to str("Mini app id, e.g. ledger-3f9a (from miniapp_open without id)."),
            "action" to str("Name of a declared action, as listed in the app's card."),
            "params" to obj("The action's parameters by name, e.g. {\"amount\": 30, \"note\": \"lunch\"}. Money in the main currency unit (12.5)."),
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
        description = Prompts.tool("miniapp_undo"),
        props = mapOf(
            "id" to str("Mini app id, e.g. ledger-3f9a (from miniapp_open without id)."),
            "batch" to int("Undo number (batch) returned by the write to undo.", min = 1, max = Int.MAX_VALUE),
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
        description = Prompts.tool("miniapp_save"),
        props = mapOf(
            "id" to str("Id of the mini app to change. Leave out to create a new one."),
            "baseVersion" to int("The version you opened (from the card); required when changing an app.", min = 1, max = Int.MAX_VALUE),
            "manifest" to obj("The whole app.json manifest. Required when creating; when changing, give this or manifestPatch."),
            "manifestPatch" to objArray("JSON Patch ops (add, replace, remove, move) on the opened app.json.", max = MAX_ITEMS),
            "files" to objArray("File changes: {path, content} for a new or rewritten file, {path, edits: [{find, replace, expect}]} for find-and-replace, {path, delete: true}.", max = MAX_ITEMS),
            "note" to str("One line saying what changed, shown in the version list."),
            "confirmDestructive" to bool("true only after the user agreed (via ask_user) to the data loss the previous save reported."),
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
            conversationId = cap.spec.threadId,
        )
        val outcome = cap.port.save(req)
        val result = ToolExecution(MiniAppResults.save(outcome, cap.port, claimed = askedConfirm))
        return when (outcome) {
            is SaveOutcome.NeedsConfirm -> result.also { cap.lossRefused() }
            is SaveOutcome.Saved -> result.committing().also {
                if (confirmAllowed) cap.lossSaved()
                cap.named(outcome.entry.id, outcome.entry.name, outcome.entry.origin != AppOrigin.Own)
            }
            else -> result
        }
    }

    override fun logTarget(args: JsonObject, result: ToolExecution, ctx: ToolContext): String =
        (args["id"] as? JsonPrimitive)?.content ?: "new"
}

internal object MiniAppGroup {
    val tools: List<AgentTool> = listOf(MiniAppOpen, MiniAppQuery, MiniAppRun, MiniAppUndo, MiniAppSave)
}
