package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.FileChange
import com.shlok.ezer.core.miniapp.IndexApp
import com.shlok.ezer.core.miniapp.MiniAppJson
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.SaveRequest
import com.shlok.ezer.core.engine.model.TokenEstimate
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.engine.screen.Untrusted
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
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
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** The tools of the mini apps. Everything an app of another author says reaches the model as untrusted text. */
internal object MiniAppGroup {
    val tools: List<AgentTool> = listOf(MiniAppOpen, MiniAppQuery, MiniAppRun, MiniAppUndo, MiniAppSave)
}

private const val APP_ID = "Mini app id, e.g. ledger-3f9a (from miniapp_open without id)."

internal sealed class MiniAppTool(
    name: String,
    final override val verb: Verb,
    final override val label: String,
    final override val risk: Risk,
    props: Map<String, JsonObject>,
    required: List<String> = emptyList(),
) : AgentTool {
    final override val capability get() = MINIAPP
    final override val offScreen = true
    final override val logged = risk != Risk.Read
    final override val concurrency = if (risk == Risk.Read) Concurrency.ParallelSafe else super.concurrency
    final override val def = ToolDef(name, Prompts.tool(name), props, required)

    override fun available(ctx: ToolContext): Boolean {
        val apps = ctx[MiniAppCapability.KEY] ?: return false
        return risk == Risk.Read || !apps.spec.readOnly
    }

    final override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution = run(a, ctx[MiniAppCapability.KEY]!!)

    protected abstract suspend fun run(a: Args, apps: MiniAppCapability): ToolExecution

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = (o["id"] as? JsonPrimitive)?.contentOrNull

    protected fun Args.appId(): String? = str("id", max = 80)

    /** A task that belongs to one app may not touch another. */
    protected fun MiniAppCapability.shut(id: String): ToolExecution? = spec.miniappScope?.takeIf { it != id }?.let {
        fail("miniapp_out_of_scope", Feedback.format("miniapp.out_of_scope", "scope" to it, "id" to id))
    }

    protected fun MiniAppCapability.done(id: String, r: ActionResult) =
        ToolExecution(MiniAppResults.outcome(id, r, { nameOf(id) }) { foreignText(id, it) }, committed = r is ActionResult.Wrote)

    protected fun foreignText(id: String, text: String) = Untrusted.wrap(text, "miniapp:$id")
}

internal object MiniAppOpen : MiniAppTool(
    "miniapp_open", Verb.MiniAppOpen, "Open mini app", Risk.Read,
    mapOf(
        "id" to str("$APP_ID Leave out to list all mini apps."),
        "file" to str("Path of one file in the app to read in full, e.g. ui/index.html or app.json. Needs id."),
    ),
) {
    private const val FILE_TOKENS = 8_000
    private const val PURPOSE_CHARS = 60

    override val entry = Entry.Opens

    override suspend fun run(a: Args, apps: MiniAppCapability): ToolExecution {
        val id = a.appId()
        val file = a.str("file", max = 200)
        if (id == null) {
            if (file != null) throw ArgError("file", "needs id")
            return overview(apps)
        }
        apps.shut(id)?.let { return it }
        fun own(text: String) = if (apps.foreign(id)) foreignText(id, text) else text
        val text = if (file == null) null else apps.port.file(id, file)
        if (text != null) {
            val shown = beginning(text)
            val cut = shown.length < text.length
            return ok {
                put("id", id)
                put("path", file)
                put("content", own(shown))
                put("truncated", cut)
                if (cut) put("note", Feedback.format("miniapp.file_truncated", "shown" to shown.length, "total" to text.length))
            }
        }
        val card = apps.port.card(id) ?: return ToolExecution(MiniAppResults.noApp(id))
        if (file != null) return fail("miniapp_no_file", Feedback.format("miniapp.no_file", "id" to id, "path" to file))
        return ok { put("id", id); put("card", own(card)) }
    }

    private fun overview(apps: MiniAppCapability): ToolExecution {
        val shown = apps.port.list().also(apps::remember).filter { apps.spec.miniappScope in listOf(null, it.id) }
        return ok {
            put("count", shown.size)
            put("apps", shown.joinToString("\n", transform = ::line))
            if (shown.isEmpty()) put("note", Feedback["miniapp.none"])
        }
    }

    private fun line(app: IndexApp): String {
        val purpose = app.forEzer.takeIf(String::isNotBlank)?.let { if (it.length > PURPOSE_CHARS) it.takeWhole(PURPOSE_CHARS) + "…" else it }
        val tables = app.tables.entries.joinToString(", ") { "${it.key} ${it.value}" }.ifEmpty { null }
        fun row(vararg parts: String?) = parts.filterNotNull().joinToString(" · ")
        return if (app.foreign) row(app.id, tables, "imported") + "\n" + foreignText(app.id, row(app.name, purpose))
        else row(app.id, app.name, purpose, tables)
    }

    /** As much from the start as fits. The estimate grows with the text, so halving finds the place. */
    private fun beginning(text: String): String {
        if (TokenEstimate.of(text) <= FILE_TOKENS) return text
        var fits = 0
        var tooLong = text.length
        while (tooLong - fits > 1) {
            val middle = (fits + tooLong) / 2
            if (TokenEstimate.of(text.substring(0, middle)) <= FILE_TOKENS) fits = middle else tooLong = middle
        }
        return text.takeWhole(fits)
    }
}

internal object MiniAppQuery : MiniAppTool(
    "miniapp_query", Verb.MiniAppQuery, "Query mini app", Risk.Read,
    mapOf(
        "id" to str(APP_ID),
        "action" to str("A declared query or aggregate action. Give action or sql, not both."),
        "sql" to str("One read-only SELECT (or WITH … SELECT) on this app's tables. Give action or sql, not both."),
        "params" to obj("With action: the action's filter parameters. With sql: {\"args\": [values for each ?]}."),
    ),
    listOf("id"),
) {
    override suspend fun run(a: Args, apps: MiniAppCapability): ToolExecution {
        val id = a.appId()!!
        val action = a.str("action", max = 40)
        val sql = a.str("sql", max = 4_000)
        if ((action == null) == (sql == null)) throw ArgError("action", "give either action or sql")
        val params = a.obj("params") ?: JsonObject(emptyMap())
        apps.shut(id)?.let { return it }
        if (sql != null) apps.note(id, "raw_sql")
        return when (val r = apps.port.query(id, action, sql, params, forModel = true)) {
            is ActionResult.Rows -> ToolExecution(MiniAppResults.rows(r) { foreignText(id, it) })
            is ActionResult.Rejected -> ToolExecution(MiniAppResults.rejected(id, r))
            is ActionResult.Wrote, is ActionResult.Deferred -> error("a query returned $r")
        }
    }
}

internal object MiniAppRun : MiniAppTool(
    "miniapp_run", Verb.MiniAppRun, "Use mini app", Risk.Write,
    mapOf(
        "id" to str(APP_ID),
        "action" to str("Name of a declared action, as listed in the app's card."),
        "params" to obj("The action's parameters by name, e.g. {\"amount\": 30, \"note\": \"lunch\"}. Money in the main currency unit (12.5)."),
    ),
    listOf("id", "action"),
) {
    override suspend fun run(a: Args, apps: MiniAppCapability): ToolExecution {
        val id = a.appId()!!
        val action = a.str("action", max = 40)!!
        val params = a.obj("params") ?: JsonObject(emptyMap())
        apps.shut(id)?.let { return it }
        val r = apps.port.run(id, action, params, apps.writer, allowAsk = false)
        if ((r as? ActionResult.Rejected)?.code == "bad_params") apps.note(id, "rejected_params")
        return apps.done(id, r)
    }
}

internal object MiniAppUndo : MiniAppTool(
    "miniapp_undo", Verb.MiniAppUndo, "Undo mini app change", Risk.Write,
    mapOf(
        "id" to str(APP_ID),
        "batch" to int("Undo number (batch) returned by the write to undo.", 1),
    ),
    listOf("id", "batch"),
) {
    override suspend fun run(a: Args, apps: MiniAppCapability): ToolExecution {
        val id = a.appId()!!
        val batch = a.int("batch", 1, Int.MAX_VALUE)!!.toLong()
        return apps.shut(id) ?: apps.done(id, apps.port.undo(id, batch, apps.writer))
    }
}

internal object MiniAppSave : MiniAppTool(
    "miniapp_save", Verb.MiniAppSave, "Save mini app", Risk.Write,
    mapOf(
        "id" to str("Id of the mini app to change. Leave out to create a new one."),
        "baseVersion" to int("The version you opened (from the card); required when changing an app.", 1),
        "manifest" to obj("The whole app.json manifest. Required when creating; when changing, give this or manifestPatch."),
        "manifestPatch" to objArray("JSON Patch ops (add, replace, remove, move) on the opened app.json.", 200),
        "files" to objArray("File changes: {path, content} for a new or rewritten file, {path, edits: [{find, replace, expect}]} for find-and-replace, {path, delete: true}.", 200),
        "note" to str("One line saying what changed, shown in the version list."),
        "confirmDestructive" to bool("true only after the user agreed (via ask_user) to the data loss the previous save reported."),
    ),
    listOf("note"),
) {
    override fun available(ctx: ToolContext) = super.available(ctx) && ctx[MiniAppCapability.KEY]?.spec?.miniappScope == null

    override suspend fun run(a: Args, apps: MiniAppCapability): ToolExecution {
        val claimed = a.bool("confirmDestructive", false)
        val agreed = claimed && apps.lossAgreed()
        val outcome = apps.port.save(
            SaveRequest(
                id = a.appId(),
                baseVersion = a.int("baseVersion", 1, Int.MAX_VALUE),
                manifest = a.obj("manifest"),
                manifestPatch = a.arr("manifestPatch"),
                files = a.arr("files")?.let(::fileChanges).orEmpty(),
                note = a.str("note", max = 500)!!,
                confirmDestructive = agreed,
                conversationId = apps.spec.threadId,
            ),
        )
        if (outcome is SaveOutcome.NeedsConfirm) apps.lossRefused()
        val answer = ToolExecution(MiniAppResults.save(outcome, apps.port, claimed))
        if (outcome !is SaveOutcome.Saved) return answer
        apps.named(outcome.entry.id, outcome.entry.name, foreign = outcome.entry.origin != AppOrigin.Own)
        if (agreed) apps.lossSaved()
        return answer.committing()
    }

    /** A new app has its id only after it was saved. */
    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) =
        super.logTarget(o, r, ctx) ?: (r.content["id"] as? JsonPrimitive)?.contentOrNull

    /** Unknown or wrong fields are refused by the reader, so no change of a file is dropped unseen. */
    private fun fileChanges(all: JsonArray): List<FileChange> = all.mapIndexed { i, one ->
        try {
            MiniAppJson.decodeFromJsonElement(FileChange.serializer(), one)
        } catch (e: IllegalArgumentException) {
            throw ArgError("files", "item $i: ${e.message?.lineSequence()?.first() ?: "cannot be read"}")
        }
    }
}
