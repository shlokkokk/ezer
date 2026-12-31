package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionDecl
import com.shlok.ezer.core.miniapp.ActionKind
import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import com.shlok.ezer.core.miniapp.LogLine
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.SqlDb
import com.shlok.ezer.core.miniapp.TableDecl
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.ZoneId
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Stops what is being done to the database, and with it the transaction. */
internal class Rejection(val result: ActionResult.Rejected) : Exception(result.message, null, false, false)

internal fun reject(code: String, message: String): Nothing = throw Rejection(ActionResult.Rejected(code, message))

/** Runs the actions of a mini app on its database. All or nothing, and every write can be taken back. */
class ActionEngine(
    private val db: SqlDb,
    private val manifest: MiniAppManifest,
    private val clock: () -> Long,
    private val zone: ZoneId,
    private val onWrite: () -> Unit = {},
) {
    private val log = ChangeLog(db)
    private val rows = TableRows(db)

    private inline fun orRejected(run: () -> ActionResult): ActionResult = try { run() } catch (e: Rejection) { e.result }

    fun run(action: String, params: JsonObject, source: String): ActionResult = orRejected {
        val decl = named(action)
        when (decl.kind) {
            ActionKind.query -> query(decl, params)
            ActionKind.aggregate -> aggregate(decl, params)
            ActionKind.ask_ezer, ActionKind.ai, ActionKind.script -> ActionResult.Deferred(action, decl, params)
            in WRITES -> write(listOf(action to params), source)
            else -> error("no way to run ${decl.kind}")
        }
    }

    /** Several writes as one batch. */
    fun runBatch(writes: List<Pair<String, JsonObject>>, source: String): ActionResult = orRejected {
        if (writes.isEmpty()) reject("bad_params", "no writes")
        for ((action, _) in writes) if (named(action).kind !in WRITES) reject("not_write", "\"$action\" is not a write action")
        write(writes, source)
    }

    private fun named(action: String): ActionDecl = manifest.actions[action] ?: reject("no_action", "no action \"$action\"")

    fun undo(batch: Long, source: String): ActionResult = orRejected { db.tx { Undo(db, log).run(batch, source, clock()) }.also { onWrite() } }

    /** The batch that made a row, null when the log does not know any more. */
    fun insertBatch(table: String, row: Long): Long? = log.inserting(table, row)

    fun recent(limit: Int): List<LogLine> = log.recent(limit)

    fun undone(): Set<Long> = log.undone()

    fun counts(): Map<String, Int> = manifest.tables.keys.associateWith { (db.query("SELECT count(*) FROM ${SchemaSql.quote(it)}").rows.single().single() as Long).toInt() }

    private fun write(writes: List<Pair<String, JsonObject>>, source: String): ActionResult {
        val nowMs = clock()
        return db.tx {
            val batch = log.begin(nowMs, source)
            val ids = writes.mapIndexedTo(LinkedHashSet()) { at, (action, params) ->
                try {
                    change(manifest.actions.getValue(action), params, source, nowMs).also { batch.add(action, it) }.row
                } catch (e: Rejection) {
                    throw if (writes.size == 1) e else Rejection(e.result.copy(message = "#${at + 1} $action: ${e.result.message}"))
                }
            }
            batch.finish()
            ActionResult.Wrote(batch.number, writes.map { manifest.actions.getValue(it.first).kind.name }.distinct().singleOrNull() ?: "mixed", ids.toList())
        }.also { onWrite() }
    }

    private fun change(decl: ActionDecl, params: JsonObject, source: String, nowMs: Long): Change {
        val (table, t) = tableOf(decl)
        val insert = decl.kind == ActionKind.insert
        val accepted = if (decl.kind == ActionKind.delete) emptyList() else decl.params ?: t.columns.keys
        for (name in params.keys) when {
            name == ID && !insert -> Unit
            name in SchemaSql.INTERNAL_COLUMNS -> reject("bad_params", "parameter \"$name\" is filled in automatically")
            name !in accepted -> reject("bad_params", "unknown parameter \"$name\"")
        }
        if (insert) {
            val values = t.columns.mapValues { (name, c) -> needed(name, c, params[name]?.let { toDb(name, c, it, nowMs) } ?: if (name in params) null else default(name, c, nowMs)) }
            rows.insert(table, mapOf("_created" to nowMs, "_updated" to nowMs, "_source" to source) + values)
            val id = db.query("SELECT last_insert_rowid()").rows.single().single() as Long
            return Change(table, id, "insert", null, rows.read(table, id))
        }
        val id = params[ID] ?: reject("bad_params", "$ID is required")
        val row = (id as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull() ?: reject("bad_params", "$ID: expected an integer row id")
        if (decl.kind == ActionKind.delete) {
            val before = rows.read(table, row) ?: reject("no_row", "no row $row in $table")
            rows.delete(table, row)
            return Change(table, row, "delete", before, null)
        }
        val values = (params - ID).mapValues { (name, v) -> known(t, name).let { needed(name, it, toDb(name, it, v, nowMs)) } }
        if (values.isEmpty()) reject("bad_params", "nothing to update")
        val before = rows.read(table, row) ?: reject("no_row", "no row $row in $table")
        rows.update(table, row, values, nowMs)
        return Change(table, row, "update", before.only(values.keys), rows.read(table, row)?.only(values.keys))
    }

    private fun needed(name: String, c: ColumnDecl, v: Any?): Any? = if (v == null && c.required) reject("bad_params", "$name is required") else v

    private fun toDb(name: String, c: ColumnDecl, v: JsonElement, nowMs: Long): Any? = Values.toDb(name, c, v, nowMs, zone).getOrElse { reject("bad_params", it.message ?: "$name: bad value") }

    private fun default(name: String, c: ColumnDecl, nowMs: Long): Any? =
        try { Values.defaultOf(c, nowMs, zone) } catch (e: IllegalArgumentException) { reject("bad_manifest", "$name: bad default (${e.message})") }

    private fun tableOf(decl: ActionDecl): Pair<String, TableDecl> {
        val name = decl.table ?: reject("bad_manifest", "action has no table")
        return name to (manifest.tables[name] ?: reject("bad_manifest", "no table \"$name\""))
    }

    private fun known(t: TableDecl, column: String): ColumnDecl = t.columns[column] ?: OWN[column] ?: reject("bad_manifest", "no column \"$column\"")

    /** A column of the answer: its name, how to ask for it, and how to show it. */
    private class Output(val name: String, val sql: String, val show: (Any?) -> JsonElement)

    private fun column(t: TableDecl, name: String): Output = known(t, name).let { c -> Output(name, SchemaSql.quote(name)) { Values.fromDb(c, it) } }

    private fun query(decl: ActionDecl, params: JsonObject): ActionResult {
        val (table, t) = tableOf(decl)
        val order = decl.orderBy?.let { order(it, t) + ", " }.orEmpty() + ID
        return select(decl, table, (listOf(ID) + t.columns.keys + "_source").map { column(t, it) }, where(decl, t, params), " ORDER BY $order")
    }

    private fun aggregate(decl: ActionDecl, params: JsonObject): ActionResult {
        val (table, t) = tableOf(decl)
        fun of(function: String, columns: List<String>, sums: Boolean) = columns.map { name ->
            val c = known(t, name)
            Output("${function}_$name", "$function(${SchemaSql.quote(name)})") { if (!sums) Values.fromDb(c, it) else if (c.type == ColType.money) money(it) else TableRows.toJson(it) }
        }
        val where = where(decl, t, params)
        val outputs = decl.groupBy.map { column(t, it) } + (if (decl.count) listOf(Output("count", "count(*)", TableRows::toJson)) else emptyList()) +
            of("sum", decl.sum, true) + of("avg", decl.avg, true) + of("min", decl.min, false) + of("max", decl.max, false)
        if (outputs.isEmpty()) reject("bad_manifest", "aggregate has nothing to compute")
        if (decl.groupBy.isEmpty()) return select(decl, table, outputs, where, "")
        val groups = decl.groupBy.joinToString(", ") { SchemaSql.quote(it) }
        // Only what is grouped by has one value in each group.
        val order = decl.orderBy?.takeIf { it.trim().split(GAP).first() in decl.groupBy }?.let { order(it, t) } ?: groups
        return select(decl, table, outputs, where, " GROUP BY $groups ORDER BY $order")
    }

    private fun select(decl: ActionDecl, table: String, outputs: List<Output>, where: Pair<String, List<Any?>>, end: String): ActionResult {
        val found = db.query("SELECT ${outputs.joinToString(", ") { "${it.sql} AS ${SchemaSql.quote(it.name)}" }} FROM ${SchemaSql.quote(table)}${where.first}$end", where.second, maxRows = decl.limit ?: MOST_ROWS)
        return ActionResult.Rows(outputs.map { it.name }, found.rows.map { row -> outputs.zip(row) { output, v -> output.show(v) } }, found.total)
    }

    /** The filters that were given. One without a value does not filter. */
    private fun where(decl: ActionDecl, t: TableDecl, params: JsonObject): Pair<String, List<Any?>> {
        params.keys.firstOrNull { it !in decl.filters }?.let { reject("bad_params", "unknown parameter \"$it\"") }
        val nowMs = clock()
        val given = decl.filters.mapNotNull { (param, filter) ->
            val v = params[param]
            if (v == null || v is JsonNull) return@mapNotNull null
            val parts = filter.trim().split(GAP)
            val op = parts.getOrNull(1)?.lowercase()?.takeIf { parts.size == 2 && it in OPERATORS } ?: reject("bad_manifest", "filter \"$param\": bad expression \"$filter\"")
            "${SchemaSql.quote(parts[0])} ${op.uppercase()} ?" to operand(param, known(t, parts[0]), op, v, nowMs)
        }
        return (if (given.isEmpty()) "" else given.joinToString(" AND ", " WHERE ") { it.first }) to given.map { it.second }
    }

    private fun operand(param: String, c: ColumnDecl, op: String, v: JsonElement, nowMs: Long): Any? {
        if (op == "like") return (v as? JsonPrimitive)?.content ?: reject("bad_params", "$param: expected a string")
        // A day without a time is all of it: "until the 5th" has the 5th in it, and "after the 5th" does not.
        val day = if (c.type == ColType.time && op[0] in "<>") Values.dayOnly(v, nowMs, zone) else null
        if (day == null) return toDb(param, c, v, nowMs)
        val wholeDay = op == "<=" || op == ">"
        return (if (wholeDay) day.plusDays(1) else day).atStartOfDay(zone).toInstant().toEpochMilli() - if (wholeDay) 1 else 0
    }

    private fun order(by: String, t: TableDecl): String {
        val parts = by.trim().split(GAP)
        val direction = parts.getOrElse(1) { "asc" }.lowercase()
        if (parts.size > 2 || direction !in setOf("asc", "desc")) reject("bad_manifest", "bad orderBy \"$by\"")
        known(t, parts[0])
        return SchemaSql.quote(parts[0]) + if (direction == "desc") " DESC" else ""
    }

    private companion object {
        const val ID = "_id"
        const val MOST_ROWS = 200
        val GAP = Regex("\\s+")
        val WRITES = setOf(ActionKind.insert, ActionKind.update, ActionKind.delete)
        val OPERATORS = setOf("=", "!=", "<", "<=", ">", ">=", "like")
        val OWN = mapOf(ID to ColumnDecl(ColType.ref), "_created" to ColumnDecl(ColType.time), "_updated" to ColumnDecl(ColType.time), "_source" to ColumnDecl(ColType.text))

        /** The sum and the average of money, which is saved in hundredths. */
        fun money(v: Any?): JsonElement = if (v is Number) JsonPrimitive(BigDecimal(v.toString()).movePointLeft(2).setScale(2, RoundingMode.HALF_UP).toDouble()) else TableRows.toJson(v)
    }
}
