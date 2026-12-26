package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionDecl
import com.shlok.ezer.core.miniapp.ActionKind
import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.FeedState
import com.shlok.ezer.core.miniapp.IndexApp
import com.shlok.ezer.core.miniapp.MiniAppEntry
import com.shlok.ezer.core.miniapp.MiniAppHost
import com.shlok.ezer.core.miniapp.MiniAppJson
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.MiniAppPort
import com.shlok.ezer.core.miniapp.NoticeHit
import com.shlok.ezer.core.miniapp.PageCaller
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.SaveRequest
import com.shlok.ezer.core.miniapp.SqlTimeout
import com.shlok.ezer.core.model.ModelJson
import com.shlok.ezer.core.model.untilQuiet
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

/** Pure-JVM implementation of MiniAppPort backed by MiniAppStore, MiniAppSaver, and MiniAppHost. */
class LocalMiniAppPort(
    val store: MiniAppStore,
    private val saver: MiniAppSaver,
    private val host: MiniAppHost,
    private val zone: ZoneId,
    private val onSignals: (String, Set<String>) -> Unit = { _, _ -> },
) : MiniAppPort {
    private val pageAi = ConcurrentHashMap.newKeySet<String>()

    override fun list(): List<IndexApp> = store.list().map { entry ->
        val m = store.manifest(entry.id)
        val counts = if (m != null) runCatching { store.engine(entry.id, zone).counts() }.getOrDefault(emptyMap()) else emptyMap()
        IndexApp(
            id = entry.id,
            name = entry.name,
            forEzer = m?.forEzer.orEmpty(),
            tables = counts,
            usedMs = entry.usedMs,
            updatedMs = entry.updatedMs,
            foreign = entry.origin != com.shlok.ezer.core.miniapp.AppOrigin.Own,
        )
    }

    override fun card(id: String): String? {
        val entry = store.entry(id) ?: return null
        val m = store.manifest(id) ?: return null
        val counts = runCatching { store.engine(id, zone).counts() }.getOrDefault(emptyMap())
        val sizes = store.files(id)
        val html = store.read(id, m.ui)?.toString(Charsets.UTF_8).orEmpty()
        val outlines = if (html.isNotEmpty()) mapOf(m.ui to MiniAppCard.outline(html)) else emptyMap()
        return MiniAppCard.render(entry, m, counts, sizes, outlines, zone)
    }

    override fun file(id: String, path: String): String? = store.read(id, path)?.toString(Charsets.UTF_8)

    override fun query(
        id: String,
        action: String?,
        sql: String?,
        params: JsonObject,
        forModel: Boolean,
    ): ActionResult {
        val entry = store.entry(id) ?: return ActionResult.Rejected("no_app", "no mini app \"$id\"")
        touchUsed(entry)
        val m = store.manifest(id) ?: return ActionResult.Rejected("bad_manifest", "cannot read manifest")
        if ((action == null) == (sql == null)) {
            return ActionResult.Rejected("bad_params", "give either action or sql")
        }
        val maxRows = if (forModel) MODEL_MAX_ROWS else BRIDGE_MAX_ROWS
        if (sql != null) {
            if (params.keys.any { it != "args" }) {
                return ActionResult.Rejected("bad_params", "with sql, params may only be {\"args\": [values for each ?]}")
            }
            val args = extractSqlArgs(params)
                ?: return ActionResult.Rejected("bad_params", "with sql, params may only be {\"args\": [values for each ?]}")
            val checkErr = ReadOnlySql.check(sql)
            if (checkErr != null) return sqlRejection(checkErr)
            return runCatching {
                val rows = store.readDb(id).query(sql, args, maxRows = maxRows, timeoutMs = SQL_TIMEOUT_MS)
                ActionResult.Rows(
                    rows.columns,
                    rows.rows.map { r -> r.map(::rawToJson) },
                    rows.total,
                )
            }.getOrElse { e ->
                if (e is SqlTimeout) {
                    ActionResult.Rejected("timeout", "the query took longer than 2 s; narrow it down or use an aggregate")
                } else {
                    ActionResult.Rejected("sql_error", firstLine(e.message))
                }
            }
        }

        val decl = m.actions[action]
            ?: return ActionResult.Rejected("no_action", "no action \"$action\"")
        if (decl.kind != ActionKind.query && decl.kind != ActionKind.aggregate) {
            return ActionResult.Rejected("not_query", "\"$action\" is a ${decl.kind} action, not query or aggregate")
        }
        return runCatching {
            val res = ActionEngine(store.readDb(id), m, store.clock, zone)
                .run(action!!, params, source = "query", timeoutMs = SQL_TIMEOUT_MS)
            if (res is ActionResult.Rows && res.rows.size > maxRows) {
                ActionResult.Rows(res.columns, res.rows.take(maxRows), res.total)
            } else {
                res
            }
        }.getOrElse { e ->
            if (e is SqlTimeout) {
                ActionResult.Rejected("timeout", "the query took longer than 2 s; narrow it down or use an aggregate")
            } else {
                ActionResult.Rejected("sql_error", firstLine(e.message))
            }
        }
    }

    override suspend fun run(
        id: String,
        action: String,
        params: JsonObject,
        source: String,
        allowAsk: Boolean,
        page: PageCaller?,
    ): ActionResult {
        val entry = store.entry(id) ?: return ActionResult.Rejected("no_app", "no mini app \"$id\"")
        touchUsed(entry)
        val m = store.manifest(id) ?: return ActionResult.Rejected("bad_manifest", "cannot read manifest")
        val decl = m.actions[action] ?: return ActionResult.Rejected("no_action", "no action \"$action\"")

        ManifestCheck.KIND_USES[decl.kind]?.let { use ->
            if (use !in m.uses) {
                return ActionResult.Rejected("not_declared", "\"$action\" is ${decl.kind}; the manifest does not declare uses \"$use\"")
            }
        }

        return when (decl.kind) {
            ActionKind.ask_ezer -> runAskEzer(id, action, decl, params, allowAsk, page)
            ActionKind.ai -> runAi(id, action, m, decl, params, page)
            ActionKind.script -> runScript(id, action, m, decl, params)
            else -> store.engine(id, zone).run(action, params, source)
        }
    }

    override fun undo(id: String, batch: Long, source: String): ActionResult {
        val entry = store.entry(id) ?: return ActionResult.Rejected("no_app", "no mini app \"$id\"")
        touchUsed(entry)
        return store.engine(id, zone).undo(batch, source)
    }

    override fun batchOf(id: String, table: String, row: Long): Long? {
        store.entry(id) ?: return null
        return runCatching {
            store.readDb(id).query(
                "SELECT batch FROM ${SchemaSql.LOG_TABLE} WHERE tbl = ? AND row = ? ORDER BY batch DESC, seq DESC LIMIT 1",
                listOf(table, row),
            ).rows.firstOrNull()?.firstOrNull()?.let { (it as? Number)?.toLong() ?: it.toString().toLongOrNull() }
        }.getOrNull()
    }

    override suspend fun save(req: SaveRequest): SaveOutcome = saver.save(req)

    override fun boundTo(conversationId: String): String? = store.boundTo(conversationId)

    override fun signals(id: String, signals: Set<String>) {
        if (signals.isNotEmpty()) onSignals(id, signals)
    }

    fun runNoticeFeed(id: String, version: Int, state: FeedState, hit: NoticeHit): ActionResult? =
        store.runIfNoticeFeedCurrent(id, version, hit.feed.id, state) { m ->
            ActionEngine(store.db(id), m, store.clock, zone) { store.bumpDataVersion(id) }
                .run(hit.feed.then, hit.params, source = "notice:${hit.feed.id}")
        }

    private suspend fun runAskEzer(
        id: String,
        action: String,
        decl: ActionDecl,
        params: JsonObject,
        allowAsk: Boolean,
        page: PageCaller?,
    ): ActionResult {
        if (!allowAsk) {
            return ActionResult.Rejected("ask_from_ezer", "you are Ezer; do the task yourself")
        }
        val goalTemplate = decl.goal
            ?: return ActionResult.Rejected("bad_manifest", "action has no goal")
        val paramErr = validateDeclaredParams(decl, params)
        if (paramErr != null) return paramErr
        if (page != null && !page.takeTouch()) {
            return ActionResult.Rejected("needs_gesture", "ask_ezer runs only right after the user taps the page; call it from a button (ezer-ask)")
        }
        val marked = params.mapValues { (_, v) ->
            val raw = (v as? JsonPrimitive)?.content ?: v.toString()
            PageValues.mark(raw)
        }
        val goal = fillTemplate(goalTemplate, marked)
        val reply = hostCall("ask_failed") { host.askEzer(id, goal) }
        return reply.fold(
            onSuccess = { text -> ActionResult.Rows(listOf("reply"), listOf(listOf(JsonPrimitive(text))), 1) },
            onFailure = { ActionResult.Rejected("ask_failed", firstLine(it.message)) },
        )
    }

    private suspend fun runAi(
        id: String,
        action: String,
        m: MiniAppManifest,
        decl: ActionDecl,
        params: JsonObject,
        page: PageCaller?,
    ): ActionResult {
        val promptTemplate = decl.prompt
            ?: return ActionResult.Rejected("bad_manifest", "action has no prompt")
        val paramErr = validateDeclaredParams(decl, params)
        if (paramErr != null) return paramErr

        val acquired = if (page != null) pageAi.add(id) else true
        if (!acquired) {
            return ActionResult.Rejected("busy", "the previous ai action of this app is still running; try again when it is done")
        }
        return try {
            val values = params.mapValues { (_, v) ->
                val raw = (v as? JsonPrimitive)?.content ?: v.toString()
                if (page != null) PageValues.mark(raw) else raw
            }
            val prompt = fillTemplate(promptTemplate, values)
            val quietMs = host.aiQuietMs(id)
            val reply = try {
                untilQuiet(quietMs) { host.ai(id, prompt) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                return ActionResult.Rejected("ai_failed", firstLine(e.message))
            } ?: return ActionResult.Rejected("ai_timeout", "the model showed no progress for ${quietMs / 1000} s")

            val thenAction = decl.then
            if (thenAction == null) {
                ActionResult.Rows(listOf("text"), listOf(listOf(JsonPrimitive(reply))), 1)
            } else {
                val obj = ModelJson.firstObject(reply)
                    ?: return ActionResult.Rejected("ai_bad_output", "the model reply has no JSON object")
                val res = store.engine(id, zone).run(thenAction, obj, source = "ai:$action")
                if (res is ActionResult.Rejected) {
                    ActionResult.Rejected("ai_bad_output", "$thenAction: ${res.message}")
                } else {
                    res
                }
            }
        } finally {
            if (page != null) pageAi.remove(id)
        }
    }

    private suspend fun runScript(
        id: String,
        action: String,
        m: MiniAppManifest,
        decl: ActionDecl,
        params: JsonObject,
    ): ActionResult {
        if (!host.scriptsAvailable()) {
            return ActionResult.Rejected("no_sandbox", "this phone cannot run script actions")
        }
        val scriptPath = decl.file ?: return ActionResult.Rejected("bad_manifest", "script action has no file")
        val paramErr = validateDeclaredParams(decl, params)
        if (paramErr != null) return paramErr

        val scriptBytes = store.read(id, scriptPath)
            ?: return ActionResult.Rejected("bad_manifest", "script file \"$scriptPath\" is missing")
        val tmpScript = File.createTempFile("ezer-script-", ".sh")
        try {
            tmpScript.writeBytes(scriptBytes)
            val inputsMap = LinkedHashMap<String, JsonElement>()
            for ((k, sql) in decl.inputs) {
                val err = ReadOnlySql.check(sql)
                if (err != null) return sqlRejection(err)
                val rows = runCatching {
                    store.readDb(id).query(sql, maxRows = BRIDGE_MAX_ROWS, timeoutMs = SQL_TIMEOUT_MS)
                }.getOrElse { e ->
                    return if (e is SqlTimeout) {
                        ActionResult.Rejected("timeout", "the query took longer than 2 s; narrow it down or use an aggregate")
                    } else {
                        ActionResult.Rejected("sql_error", firstLine(e.message))
                    }
                }
                inputsMap[k] = JsonArray(rows.rows.map { r -> JsonArray(r.map(::rawToJson)) })
            }
            val inputJson = buildJsonObject {
                put("params", params)
                put("inputs", JsonObject(inputsMap))
            }.toString()

            val output = try {
                host.script(id, tmpScript, inputJson)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                return ActionResult.Rejected("script_failed", firstLine(e.message))
            }

            val lastLine = output.lines().lastOrNull { it.isNotBlank() }
                ?: return ActionResult.Rejected("script_bad_output", BAD_SCRIPT_OUTPUT)
            val parsed = runCatching { MiniAppJson.parseToJsonElement(lastLine) as? JsonObject }.getOrNull()
                ?: return ActionResult.Rejected("script_bad_output", BAD_SCRIPT_OUTPUT)

            val writesEl = parsed["writes"]
                ?: return ActionResult.Rejected("script_bad_output", BAD_SCRIPT_OUTPUT)
            val writesArr = writesEl as? JsonArray
                ?: return ActionResult.Rejected("script_bad_output", BAD_SCRIPT_OUTPUT)
            val writes = mutableListOf<Pair<String, JsonObject>>()
            for (el in writesArr) {
                val obj = el as? JsonObject ?: return ActionResult.Rejected("script_bad_output", BAD_SCRIPT_OUTPUT)
                val wAction = (obj["action"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    ?: return ActionResult.Rejected("script_bad_output", BAD_SCRIPT_OUTPUT)
                if (wAction !in decl.writes) {
                    return ActionResult.Rejected("script_undeclared_write", "\"$wAction\" is not in the writes of $action; nothing was written")
                }
                val wParams = (obj["params"] as? JsonObject) ?: JsonObject(emptyMap())
                writes += wAction to wParams
            }
            val message = (parsed["message"] as? JsonPrimitive)?.content
            if (writes.isEmpty()) {
                return ActionResult.Rows(listOf("message"), listOf(listOf(JsonPrimitive(message.orEmpty()))), 1)
            }
            val res = store.engine(id, zone).runBatch(writes, source = "script:$action")
            return if (res is ActionResult.Wrote && message != null) {
                res.copy(note = message)
            } else {
                res
            }
        } finally {
            tmpScript.delete()
        }
    }

    private fun validateDeclaredParams(decl: ActionDecl, params: JsonObject): ActionResult.Rejected? {
        val allowed = decl.params?.toSet() ?: return null
        val unknown = params.keys.firstOrNull { it !in allowed } ?: return null
        return ActionResult.Rejected("bad_params", "unknown parameter \"$unknown\"")
    }

    private suspend fun <T> hostCall(code: String, block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

    private fun touchUsed(entry: MiniAppEntry) {
        val now = store.clock()
        if (now - entry.usedMs >= TOUCH_INTERVAL_MS) {
            store.update(entry.id) { it.copy(usedMs = now) }
        }
    }

    private fun extractSqlArgs(params: JsonObject): List<Any?>? {
        val raw = params["args"] ?: return emptyList()
        if (raw is JsonNull) return emptyList()
        val arr = raw as? JsonArray ?: return null
        return arr.map { el ->
            when (el) {
                is JsonNull -> null
                is JsonPrimitive -> when {
                    el.isString -> el.content
                    el.content == "true" -> 1L
                    el.content == "false" -> 0L
                    '.' in el.content || 'e' in el.content.lowercase() -> el.content.toDoubleOrNull() ?: el.content
                    else -> el.content.toLongOrNull() ?: el.content.toDoubleOrNull() ?: el.content
                }
                else -> el.toString()
            }
        }
    }

    private fun rawToJson(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is Boolean -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        else -> JsonPrimitive(v.toString())
    }

    private fun sqlRejection(code: String): ActionResult.Rejected = when (code) {
        "multiple_statements" -> ActionResult.Rejected(code, "only one statement is allowed")
        "not_select" -> ActionResult.Rejected(code, "only a single SELECT or WITH ... SELECT is allowed")
        "forbidden_keyword" -> ActionResult.Rejected(code, "the query uses a keyword that is not allowed in read-only SQL")
        "internal_table" -> ActionResult.Rejected(code, "_ezer_ tables are internal and cannot be queried")
        else -> ActionResult.Rejected(code, code)
    }

    private fun firstLine(msg: String?): String = msg?.lineSequence()?.firstOrNull()?.trim().orEmpty().ifEmpty { "error" }

    companion object {
        const val MODEL_MAX_ROWS = 50
        const val BRIDGE_MAX_ROWS = 1_000
        const val SQL_TIMEOUT_MS = 2_000L
        private const val TOUCH_INTERVAL_MS = 60_000L
        private const val BAD_SCRIPT_OUTPUT =
            "the last line of the script output must be {\"writes\":[{\"action\":...,\"params\":{...}}],\"message\":...}"
    }
}
