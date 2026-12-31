package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionDecl
import com.shlok.ezer.core.miniapp.ActionKind
import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.FeedState
import com.shlok.ezer.core.miniapp.IndexApp
import com.shlok.ezer.core.miniapp.MiniAppHost
import com.shlok.ezer.core.miniapp.MiniAppPort
import com.shlok.ezer.core.miniapp.NoticeHit
import com.shlok.ezer.core.miniapp.PageCaller
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.SaveRequest
import com.shlok.ezer.core.miniapp.SqlTimeout
import com.shlok.ezer.core.miniapp.fillTemplate
import com.shlok.ezer.core.miniapp.templateParams
import com.shlok.ezer.core.engine.model.untilQuiet
import java.time.ZoneId
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** The mini apps on this phone, for the tools of Ezer and for the pages themselves. */
class LocalMiniAppPort(
    val store: MiniAppStore,
    private val saver: MiniAppSaver,
    private val host: MiniAppHost,
    private val zone: ZoneId,
    private val onSignals: (String, Set<String>) -> Unit = { _, _ -> },
) : MiniAppPort {
    /** The apps whose page waits for a model. */
    private val asking: MutableSet<String> = ConcurrentHashMap.newKeySet()

    override fun list(): List<IndexApp> = store.list().map { app ->
        // One that cannot be read still has its line.
        val (note, rows) = runCatching { store.manifest(app.id).forEzer to store.engine(app.id, zone).counts() }.getOrDefault("" to emptyMap())
        IndexApp(app.id, app.name, note, rows, app.usedMs, app.updatedMs, foreign = app.origin != AppOrigin.Own)
    }

    override fun card(id: String): String? {
        val app = store.entry(id) ?: return null
        val files = store.files(id)
        val outline = files.keys.filter { path -> PAGES.any(path::endsWith) }.associateWith { path -> store.read(id, path)?.let { MiniAppCard.outline(it.decodeToString()) }.orEmpty() }
        return MiniAppCard.render(app, store.manifest(id), store.engine(id, zone).counts(), files, outline, zone)
    }

    override fun file(id: String, path: String): String? = store.entry(id)?.let { store.read(id, path)?.decodeToString() }

    private inline fun inApp(id: String, run: () -> ActionResult): ActionResult = try {
        if (store.entry(id) == null) reject("no_app", "no mini app \"$id\"")
        run()
    } catch (e: Rejection) {
        e.result
    }

    override fun query(id: String, action: String?, sql: String?, params: JsonObject, forModel: Boolean): ActionResult = inApp(id) {
        used(id)
        val most = if (forModel) ROWS_FOR_MODEL else ROWS_FOR_PAGE
        if (action != null && sql == null) {
            val kind = store.manifest(id).actions[action]?.kind
            if (kind != null && kind != ActionKind.query && kind != ActionKind.aggregate) reject("not_query", "\"$action\" is a ${kind.name} action, not query or aggregate")
            store.engine(id, zone).run(action, params, "query").let { if (it is ActionResult.Rows) it.copy(rows = it.rows.take(most)) else it }
        } else if (sql != null && action == null) {
            select(id, sql, args(params) ?: reject("bad_params", "with sql, params may only be {\"args\": [values for each ?]}"), most)
        } else {
            reject("bad_params", "give either action or sql")
        }
    }

    override suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller?): ActionResult = inApp(id) {
        used(id)
        val result = store.engine(id, zone).run(action, params, source)
        if (result !is ActionResult.Deferred) return result
        val decl = result.decl
        val use = ManifestCheck.KIND_USES[decl.kind]
        if (use != null && use !in store.manifest(id).uses) reject("not_declared", "\"$action\" is ${decl.kind.name}; the manifest does not declare uses \"$use\"")
        when (decl.kind) {
            ActionKind.ask_ezer -> ask(id, decl, params, allowAsk, page)
            ActionKind.ai -> if (page == null) ai(id, action, decl, params) else {
                if (!asking.add(id)) reject("busy", "the previous ai action of this app is still running; try again when it is done")
                try { ai(id, action, decl, params) } finally { asking.remove(id) }
            }
            ActionKind.script -> script(id, action, decl, params)
            else -> error("not deferred: ${decl.kind}")
        }
    }

    /** Writes down a notification, null when the feed is not on any more. */
    fun runNoticeFeed(id: String, version: Int, state: FeedState, hit: NoticeHit): ActionResult? = store.runIfNoticeFeedCurrent(id, version, hit.feed, state) {
        used(id)
        store.engine(id, zone).run(hit.feed.then, hit.params, "feed:${hit.feed.id}")
    }

    override fun undo(id: String, batch: Long, source: String): ActionResult = inApp(id) { store.engine(id, zone).undo(batch, source) }

    override fun batchOf(id: String, table: String, row: Long): Long? = store.entry(id)?.let { store.engine(id, zone).insertBatch(table, row) }

    override suspend fun save(req: SaveRequest): SaveOutcome = saver.save(req)

    override fun boundTo(conversationId: String): String? = store.boundTo(conversationId)

    override fun signals(id: String, signals: Set<String>) = onSignals(id, signals)

    // Actions that need more than the database

    private suspend fun ask(id: String, decl: ActionDecl, params: JsonObject, allowAsk: Boolean, page: PageCaller?): ActionResult {
        if (!allowAsk) reject("ask_from_ezer", "you are Ezer; do the task yourself")
        // The description of an app cannot pass its own text off as a value, or the other way round.
        val goal = filled(PageValues.plain(decl.goal.orEmpty()), decl, params, PageValues::mark)
        // Checked last, so that a call that fails anyway does not use up the tap.
        if (page != null && !page.takeTouch()) reject("needs_gesture", "ask_ezer runs only right after the user taps the page; call it from a button (ezer-ask)")
        return said(fromHost("ask_failed") { host.askEzer(id, goal) })
    }

    private suspend fun ai(id: String, action: String, decl: ActionDecl, params: JsonObject): ActionResult {
        val prompt = filled(decl.prompt.orEmpty(), decl, params) { it }
        val quietMs = host.aiQuietMs(id)
        val reply = untilQuiet(quietMs) { fromHost("ai_failed") { host.ai(id, prompt) } } ?: reject("ai_timeout", "the model showed no progress for ${quietMs / 1000} s")
        val then = decl.then ?: return said(reply)
        val values = firstJsonObject(reply) ?: reject("ai_bad_output", "the model reply has no JSON object")
        val wrote = store.engine(id, zone).run(then, values, "ai:$action")
        return if (wrote is ActionResult.Rejected && wrote.code == "bad_params") ActionResult.Rejected("ai_bad_output", "$then: ${wrote.message}") else wrote
    }

    private suspend fun script(id: String, action: String, decl: ActionDecl, params: JsonObject): ActionResult {
        if (!host.scriptsAvailable()) reject("no_sandbox", "this phone cannot run script actions")
        decl.params?.let { known(params, it) }
        val inputs = decl.inputs.mapValues { (name, sql) ->
            val rows = try { select(id, sql, emptyList(), ROWS_FOR_PAGE) } catch (e: Rejection) { reject(e.result.code, "inputs.$name: ${e.result.message}") }
            JsonObject(mapOf("columns" to JsonArray(rows.columns.map(::JsonPrimitive)), "rows" to JsonArray(rows.rows.map(::JsonArray))))
        }
        val file = store.uiDir(id).resolve(decl.file ?: reject("bad_manifest", "script action has no file"))
        val printed = fromHost("script_failed") { host.script(id, file, JsonObject(mapOf("params" to params, "inputs" to JsonObject(inputs))).toString()) }
        val answer = printed.lines().lastOrNull { it.isNotBlank() }?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
        val writes = writes(answer) ?: reject("script_bad_output", "the last line of the script output must be {\"writes\":[{\"action\":…,\"params\":{…}}],\"message\":…}")
        val message = string((answer as JsonObject)["message"])
        for ((name, _) in writes) if (name !in decl.writes) reject("script_undeclared_write", "\"$name\" is not in the writes of $action; nothing was written")
        if (writes.isEmpty()) return said(message ?: "no writes")
        val wrote = store.engine(id, zone).runBatch(writes, "script:$action")
        return if (wrote is ActionResult.Wrote && message != null) wrote.copy(note = message) else wrote
    }

    /** Null when it is not what a script has to print. */
    private fun writes(answer: JsonElement?): List<Pair<String, JsonObject>>? {
        val writes = (answer as? JsonObject)?.get("writes") as? JsonArray ?: return null
        return writes.map { write ->
            val fields = write as? JsonObject ?: return null
            (string(fields["action"]) ?: return null) to ((fields["params"] ?: NOTHING) as? JsonObject ?: return null)
        }
    }

    private fun string(v: JsonElement?): String? = (v as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun known(params: JsonObject, accepted: List<String>) { params.keys.firstOrNull { it !in accepted }?.let { reject("bad_params", "unknown parameter \"$it\"") } }

    private fun filled(template: String, decl: ActionDecl, params: JsonObject, show: (String) -> String): String {
        known(params, decl.params.orEmpty())
        return fillTemplate(template, templateParams(template).associateWith { name ->
            val v = params[name]
            if (v == null || v is JsonNull) reject("bad_params", "$name is required")
            show((v as? JsonPrimitive)?.content ?: v.toString())
        })
    }

    private suspend fun fromHost(code: String, run: suspend () -> String): String =
        try { run() } catch (e: CancellationException) { throw e } catch (e: Exception) { reject(code, e.message ?: "$e") }

    private fun said(text: String) = ActionResult.Rows(listOf("text"), listOf(listOf(JsonPrimitive(text))), 1)

    /** Written down once a minute at most, as a page can ask many times in a second. */
    private fun used(id: String) {
        val now = store.clock()
        if (now - (store.entry(id)?.usedMs ?: 0L) >= USED_EVERY_MS) store.update(id) { it.copy(usedMs = now) }
    }

    // SQL

    private fun select(id: String, sql: String, args: List<Any?>, most: Int): ActionResult.Rows {
        ReadOnlySql.check(sql)?.let { reject(it, NOT_ALLOWED.getValue(it)) }
        val found = try {
            store.readDb(id).query(sql, args, maxRows = most, timeoutMs = QUERY_MS)
        } catch (_: SqlTimeout) {
            reject("timeout", "the query took longer than ${QUERY_MS / 1000} s; narrow it down or use an aggregate")
        } catch (e: Exception) {
            reject("sql_error", e.message?.lineSequence()?.first() ?: "$e")
        }
        return ActionResult.Rows(found.columns, found.rows.map { row -> row.map { if (it is ByteArray) JsonPrimitive(Base64.getEncoder().encodeToString(it)) else TableRows.toJson(it) } }, found.total)
    }

    /** The values for each `?`, null when it is not a plain list of them. */
    private fun args(params: JsonObject): List<Any?>? {
        if (params.isEmpty()) return emptyList()
        val list = params["args"] as? JsonArray ?: return null
        if (params.size > 1) return null
        return list.map { v ->
            when {
                v is JsonNull -> null
                v !is JsonPrimitive -> return null
                v.isString -> v.content
                else -> v.booleanOrNull?.let { if (it) 1L else 0L } ?: v.content.toLongOrNull() ?: v.content.toDoubleOrNull() ?: return null
            }
        }
    }

    private companion object {
        const val ROWS_FOR_MODEL = 50
        const val ROWS_FOR_PAGE = 1_000
        const val QUERY_MS = 2_000L
        const val USED_EVERY_MS = 60_000L
        val NOTHING = JsonObject(emptyMap())
        val PAGES = listOf(".html", ".htm", ".js", ".mjs")
        val NOT_ALLOWED = mapOf(
            "multiple_statements" to "only one statement is allowed",
            "not_select" to "only a single SELECT or WITH … SELECT is allowed",
            "forbidden_keyword" to "the query uses a keyword that is not allowed in read-only SQL",
            "internal_table" to "_ezer_ tables are internal and cannot be queried",
        )
    }
}
