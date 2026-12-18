package com.shlok.ezer.core.miniapp

import kotlinx.coroutines.CancellationException
import com.shlok.ezer.core.model.untilQuiet
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.ZoneId
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

class LocalMiniAppPort(
    val store: MiniAppStore,
    private val saver: MiniAppSaver,
    private val host: MiniAppHost,
    private val zone: ZoneId,
    private val onSignals: (String, Set<String>) -> Unit = { _, _ -> },
) : MiniAppPort {
    
    private val pageAi: MutableSet<String> = ConcurrentHashMap.newKeySet()

    override fun list(): List<IndexApp> = store.list().map { e ->
        val (forEzer, tables) = runCatching { store.manifest(e.id).forEzer to store.engine(e.id, zone).counts() }
            .getOrElse { "" to emptyMap() }
        IndexApp(e.id, e.name, forEzer, tables, e.usedMs, e.updatedMs, foreign = e.origin != AppOrigin.Own)
    }

    override fun card(id: String): String? {
        val entry = store.entry(id) ?: return null
        val files = store.files(id)
        val outline = files.keys.filter { p -> OUTLINED.any { p.endsWith(it) } }
            .associateWith { p -> store.read(id, p)?.toString(Charsets.UTF_8)?.let(MiniAppCard::outline).orEmpty() }
        return MiniAppCard.render(entry, store.manifest(id), store.engine(id, zone).counts(), files, outline, zone)
    }

    override fun file(id: String, path: String): String? {
        if (store.entry(id) == null) return null
        return store.read(id, path)?.toString(Charsets.UTF_8)
    }

    override fun query(id: String, action: String?, sql: String?, params: JsonObject, forModel: Boolean): ActionResult {
        if (store.entry(id) == null) return noApp(id)
        touch(id)
        val cap = if (forModel) MODEL_ROWS else BRIDGE_ROWS
        return when {
            (action == null) == (sql == null) -> ActionResult.Rejected("bad_params", "give either action or sql")
            action != null -> {
                val kind = store.manifest(id).actions[action]?.kind
                if (kind != null && kind != ActionKind.query && kind != ActionKind.aggregate) {
                    return ActionResult.Rejected("not_query", "\"$action\" is a ${kind.name} action, not query or aggregate")
                }
                when (val r = store.engine(id, zone).run(action, params, "query")) {
                    is ActionResult.Rows -> r.copy(rows = r.rows.take(cap))
                    else -> r
                }
            }
            else -> {
                val args = sqlArgs(params) ?: return ActionResult.Rejected("bad_params", "with sql, params may only be {\"args\": [values for each ?]}")
                readOnly(id, sql!!, args, cap)
            }
        }
    }

    override suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller?): ActionResult {
        if (store.entry(id) == null) return noApp(id)
        touch(id)
        val r = store.engine(id, zone).run(action, params, source)
        if (r !is ActionResult.Deferred) return r
        ManifestCheck.KIND_USES[r.decl.kind]?.takeIf { it !in store.manifest(id).uses }?.let { use ->
            return ActionResult.Rejected("not_declared", "\"$action\" is ${r.decl.kind.name}; the manifest does not declare uses \"$use\"")
        }
        return try {
            when (r.decl.kind) {
                ActionKind.ask_ezer -> ask(id, r, allowAsk, page)
                ActionKind.ai -> if (page == null) ai(id, r) else pageAi(id, r)
                ActionKind.script -> script(id, r)
                else -> error("not deferred: ${r.decl.kind}")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Reject) {
            e.result
        }
    }

    
    fun runNoticeFeed(id: String, version: Int, state: FeedState, hit: NoticeHit): ActionResult? =
        store.runIfNoticeFeedCurrent(id, version, hit.feed, state) {
            touch(id)
            store.engine(id, zone).run(hit.feed.then, hit.params, "feed:${hit.feed.id}")
        }

    override fun undo(id: String, batch: Long, source: String): ActionResult {
        if (store.entry(id) == null) return noApp(id)
        return store.engine(id, zone).undo(batch, source)
    }

    override fun batchOf(id: String, table: String, row: Long): Long? {
        if (store.entry(id) == null) return null
        return store.engine(id, zone).insertBatch(table, row)
    }

    override suspend fun save(req: SaveRequest): SaveOutcome = saver.save(req)

    override fun boundTo(conversationId: String): String? = store.boundTo(conversationId)

    override fun signals(id: String, signals: Set<String>) = onSignals(id, signals)

    // ---- ask_ezer, ai, script ----

    
    private suspend fun ask(id: String, d: ActionResult.Deferred, allowAsk: Boolean, page: PageCaller?): ActionResult {
        if (!allowAsk) return ActionResult.Rejected("ask_from_ezer", "you are Ezer; do the task yourself")
        val goal = fill(PageValues.plain(d.decl.goal.orEmpty()), d, PageValues::mark)
        if (page != null && !page.takeTouch()) {
            return ActionResult.Rejected("needs_gesture", "ask_ezer runs only right after the user taps the page; call it from a button (ezer-ask)")
        }
        val reply = hostCall("ask_failed") { host.askEzer(id, goal) }
        return text(reply)
    }

    
    private suspend fun pageAi(id: String, d: ActionResult.Deferred): ActionResult {
        if (!pageAi.add(id)) return ActionResult.Rejected("busy", "the previous ai action of this app is still running; try again when it is done")
        return try {
            ai(id, d)
        } finally {
            pageAi.remove(id)
        }
    }

    
    private suspend fun ai(id: String, d: ActionResult.Deferred): ActionResult {
        val prompt = fill(d.decl.prompt.orEmpty(), d)
        val quiet = host.aiQuietMs(id)
        val reply = untilQuiet(quiet) { hostCall("ai_failed") { host.ai(id, prompt) } }
            ?: reject("ai_timeout", "the model showed no progress for ${quiet / 1000} s")
        val then = d.decl.then ?: return text(reply)
        val params = firstJsonObject(reply) ?: return ActionResult.Rejected("ai_bad_output", "the model reply has no JSON object")
        return when (val w = store.engine(id, zone).run(then, params, "ai:${d.action}")) {
            is ActionResult.Rejected -> if (w.code == "bad_params") ActionResult.Rejected("ai_bad_output", "$then: ${w.message}") else w
            else -> w
        }
    }

    
    private suspend fun script(id: String, d: ActionResult.Deferred): ActionResult {
        if (!host.scriptsAvailable()) return ActionResult.Rejected("no_sandbox", "this phone cannot run script actions")
        d.decl.params?.let { accepted -> d.params.keys.firstOrNull { it !in accepted }?.let { reject("bad_params", "unknown parameter \"$it\"") } }
        val inputs = buildJsonObject {
            d.decl.inputs.forEach { (name, sql) ->
                when (val r = readOnly(id, sql, emptyList(), BRIDGE_ROWS)) {
                    is ActionResult.Rows -> put(name, buildJsonObject {
                        put("columns", JsonArray(r.columns.map(::JsonPrimitive)))
                        put("rows", JsonArray(r.rows.map(::JsonArray)))
                    })
                    is ActionResult.Rejected -> reject(r.code, "inputs.$name: ${r.message}")
                    else -> error("unexpected $r")
                }
            }
        }
        val input = buildJsonObject {
            put("params", d.params)
            put("inputs", inputs)
        }
        val file = store.uiDir(id).resolve(d.decl.file ?: reject("bad_manifest", "script action has no file"))
        val out = hostCall("script_failed") { host.script(id, file, input.toString()) }
        val (writes, message) = parseScriptOutput(out)
        writes.firstOrNull { it.first !in d.decl.writes }?.let { (name, _) ->
            reject("script_undeclared_write", "\"$name\" is not in the writes of ${d.action}; nothing was written")
        }
        if (writes.isEmpty()) return text(message ?: "no writes")
        return when (val w = store.engine(id, zone).runBatch(writes, "script:${d.action}")) {
            is ActionResult.Wrote -> if (message != null) w.copy(note = message) else w
            else -> w
        }
    }

    
    private fun parseScriptOutput(out: String): Pair<List<Pair<String, JsonObject>>, String?> {
        val bad = "the last line of the script output must be {\"writes\":[{\"action\":…,\"params\":{…}}],\"message\":…}"
        val line = out.lines().lastOrNull { it.isNotBlank() } ?: reject("script_bad_output", bad)
        val obj = runCatching { Json.parseToJsonElement(line) }.getOrNull() as? JsonObject ?: reject("script_bad_output", bad)
        val writes = (obj["writes"] as? JsonArray ?: reject("script_bad_output", bad)).map { w ->
            val o = w as? JsonObject ?: reject("script_bad_output", bad)
            val action = (o["action"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: reject("script_bad_output", bad)
            val params = when (val p = o["params"]) {
                null -> JsonObject(emptyMap())
                is JsonObject -> p
                else -> reject("script_bad_output", bad)
            }
            action to params
        }
        val message = (obj["message"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return writes to message
    }

    
    private fun readOnly(id: String, sql: String, args: List<Any?>, cap: Int): ActionResult {
        ReadOnlySql.check(sql)?.let { return ActionResult.Rejected(it, SQL_MESSAGES.getValue(it)) }
        val r = try {
            store.readDb(id).query(sql, args, maxRows = cap, timeoutMs = SQL_TIMEOUT_MS)
        } catch (_: SqlTimeout) {
            return ActionResult.Rejected("timeout", "the query took longer than 2 s; narrow it down or use an aggregate")
        } catch (e: Exception) {
            return ActionResult.Rejected("sql_error", e.message?.lineSequence()?.first() ?: e.toString())
        }
        return ActionResult.Rows(r.columns, r.rows.map { row -> row.map(::cell) }, r.total)
    }

    
    private fun fill(template: String, d: ActionResult.Deferred, value: (String) -> String = { it }): String {
        val accepted = d.decl.params.orEmpty()
        d.params.keys.firstOrNull { it !in accepted }?.let { reject("bad_params", "unknown parameter \"$it\"") }
        val values = templateParams(template).associateWith { name ->
            when (val v = d.params[name]) {
                null, is JsonNull -> reject("bad_params", "$name is required")
                is JsonPrimitive -> v.content
                else -> v.toString()
            }
        }
        return fillTemplate(template, values.mapValues { (_, v) -> value(v) })
    }

    
    private suspend fun hostCall(code: String, block: suspend () -> String): String = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        reject(code, e.message ?: e.toString())
    }

    
    private fun touch(id: String) {
        val now = store.clock()
        if (now - (store.entry(id)?.usedMs ?: 0L) < TOUCH_EVERY_MS) return
        store.update(id) { it.copy(usedMs = now) }
    }

    private fun noApp(id: String) = ActionResult.Rejected("no_app", "no mini app \"$id\"")

    private fun text(s: String) = ActionResult.Rows(listOf("text"), listOf(listOf(JsonPrimitive(s))), 1)

    
    private class Reject(val result: ActionResult.Rejected) : Exception(result.message, null, false, false)

    private fun reject(code: String, message: String): Nothing = throw Reject(ActionResult.Rejected(code, message))

    companion object {
        private const val MODEL_ROWS = 50
        private const val BRIDGE_ROWS = 1_000
        private const val SQL_TIMEOUT_MS = 2_000L
        private const val TOUCH_EVERY_MS = 60_000L
        private val OUTLINED = listOf(".html", ".htm", ".js", ".mjs")

        private val SQL_MESSAGES = mapOf(
            "multiple_statements" to "only one statement is allowed",
            "not_select" to "only a single SELECT or WITH … SELECT is allowed",
            "forbidden_keyword" to "the query uses a keyword that is not allowed in read-only SQL",
            "internal_table" to "_ezer_ tables are internal and cannot be queried",
        )

        
        private fun sqlArgs(params: JsonObject): List<Any?>? {
            if (params.isEmpty()) return emptyList()
            if (params.keys != setOf("args")) return null
            val arr = params["args"] as? JsonArray ?: return null
            return arr.map { e ->
                when {
                    e is JsonNull -> null
                    e !is JsonPrimitive -> return null
                    e.isString -> e.content
                    else -> e.booleanOrNull?.let { if (it) 1L else 0L } ?: e.content.toLongOrNull() ?: e.content.toDoubleOrNull() ?: return null
                }
            }
        }

        
        private fun cell(v: Any?): JsonElement = when (v) {
            null -> JsonNull
            is Long -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v.toDouble())
            is String -> JsonPrimitive(v)
            is ByteArray -> JsonPrimitive(Base64.getEncoder().encodeToString(v))
            else -> JsonPrimitive(v.toString())
        }
    }
}

internal fun firstJsonObject(text: String): JsonObject? {
    var start = text.indexOf('{')
    while (start >= 0) {
        val end = matchingBrace(text, start)
        if (end > 0) {
            (runCatching { Json.parseToJsonElement(text.substring(start, end + 1)) }.getOrNull() as? JsonObject)?.let { return it }
        }
        start = text.indexOf('{', start + 1)
    }
    return null
}

private fun matchingBrace(text: String, start: Int): Int {
    var depth = 0
    var inString = false
    var i = start
    while (i < text.length) {
        val c = text[i]
        when {
            inString && c == '\\' -> i++
            c == '"' -> inString = !inString
            !inString && c == '{' -> depth++
            !inString && c == '}' -> if (--depth == 0) return i
        }
        i++
    }
    return -1
}
