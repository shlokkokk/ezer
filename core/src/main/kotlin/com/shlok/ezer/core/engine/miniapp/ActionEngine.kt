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
import com.shlok.ezer.core.miniapp.UNDO_REMOVED_EDITS
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.ZoneId

/** Executes declared table actions, transactional batches, and undoable change logs. */
class ActionEngine(
    private val db: SqlDb,
    private val manifest: MiniAppManifest,
    private val clock: () -> Long,
    private val zone: ZoneId,
    private val onWrite: () -> Unit = {},
) {
    private val log = ChangeLog(db, clock)
    private val writeKinds = setOf(ActionKind.insert, ActionKind.update, ActionKind.delete)

    fun run(
        action: String,
        params: JsonObject = JsonObject(emptyMap()),
        source: String = "ui",
        timeoutMs: Long? = null,
    ): ActionResult {
        val decl = manifest.actions[action]
            ?: return ActionResult.Rejected("no_action", "no action \"$action\"")
        return when (decl.kind) {
            ActionKind.ask_ezer, ActionKind.ai, ActionKind.script ->
                ActionResult.Deferred(action, decl, params)
            ActionKind.query -> runQuery(decl, params, timeoutMs)
            ActionKind.aggregate -> runAggregate(decl, params, timeoutMs)
            ActionKind.insert, ActionKind.update, ActionKind.delete -> {
                try {
                    val res = db.tx {
                        val batch = log.nextBatch()
                        val seq = SeqCounter()
                        val outcome = execWrite(batch, seq, action, decl, params, source)
                        if (outcome is ActionResult.Rejected) throw RollbackTx(outcome)
                        log.prune(batch)
                        outcome
                    }
                    if (res is ActionResult.Wrote) onWrite()
                    res
                } catch (e: RollbackTx) {
                    e.result
                }
            }
        }
    }

    fun runBatch(writes: List<Pair<String, JsonObject>>, source: String): ActionResult {
        if (writes.isEmpty()) return ActionResult.Rejected("bad_params", "no writes")
        return try {
            val res = db.tx {
                val batch = log.nextBatch()
                val seq = SeqCounter()
                val allRows = mutableListOf<Long>()
                val ops = mutableSetOf<String>()
                for ((idx, pair) in writes.withIndex()) {
                    val (action, params) = pair
                    val decl = manifest.actions[action]
                        ?: throw RollbackTx(ActionResult.Rejected("no_action", "#${idx + 1} $action: no action \"$action\""))
                    if (decl.kind !in writeKinds) {
                        throw RollbackTx(ActionResult.Rejected("not_write", "#${idx + 1} $action: \"$action\" is not a write action"))
                    }
                    val step = execWrite(batch, seq, action, decl, params, source)
                    if (step is ActionResult.Rejected) {
                        throw RollbackTx(ActionResult.Rejected(step.code, "#${idx + 1} $action: ${step.message}"))
                    }
                    if (step is ActionResult.Wrote) {
                        allRows += step.rows
                        ops += step.op
                    }
                }
                log.prune(batch)
                ActionResult.Wrote(batch, ops.singleOrNull() ?: "batch", allRows)
            }
            onWrite()
            res
        } catch (e: RollbackTx) {
            e.result
        }
    }

    fun insertBatch(action: String, batch: Long): Long? {
        val decl = manifest.actions[action] ?: return null
        val tName = decl.table ?: return null
        val rows = db.query(
            "SELECT row FROM ${SchemaSql.LOG_TABLE} WHERE batch = ? AND tbl = ? AND op = 'insert' ORDER BY seq ASC LIMIT 1",
            listOf(batch, tName),
        ).rows
        return rows.firstOrNull()?.firstOrNull()?.let { (it as? Number)?.toLong() ?: it.toString().toLongOrNull() }
    }

    fun undo(batch: Long, source: String = "ui"): ActionResult = try {
        val res = db.tx {
            val entries = log.entriesFor(batch)
            if (entries.isEmpty()) {
                throw RollbackTx(ActionResult.Rejected("no_batch", "no batch $batch in the change log (it keeps 30 days)"))
            }
            if (log.isUndone(batch)) {
                throw RollbackTx(ActionResult.Rejected("already_undone", "batch $batch was already undone"))
            }

            val newBatch = log.nextBatch()
            val seq = SeqCounter()
            val affectedRows = mutableListOf<Long>()
            val notes = mutableListOf<String>()
            val nowMs = clock()
            var undoneCount = 0

            for (entry in entries) {
                val origAction = entry[1]?.toString().orEmpty()
                val table = entry[2]?.toString().orEmpty()
                val rowId = (entry[3] as? Number)?.toLong() ?: entry[3]?.toString()?.toLongOrNull() ?: continue
                val op = entry[4]?.toString().orEmpty()
                val oldJson = entry[5]?.toString()
                val newJson = entry[6]?.toString()

                val physCols = tableColumns(table) ?: continue
                val dropBatch = log.lastTableDrop(table)
                if (dropBatch != null && dropBatch >= batch) continue
                if (log.isRowReused(table, rowId, batch)) continue

                when (op) {
                    "insert" -> {
                        val current = readRowRaw(table, rowId, physCols) ?: continue
                        val laterEdited = newJson?.let {
                            log.fieldsEditedAfter(table, rowId, batch, log.parseJsonObj(it).keys)
                        }.orEmpty()
                        db.exec("DELETE FROM ${SchemaSql.quote(table)} WHERE \"_id\" = ?", listOf(rowId))
                        log.record(newBatch, seq.next(), nowMs, "undo:$origAction", source, table, rowId, "delete", log.encodeRaw(current), null)
                        affectedRows += rowId
                        undoneCount++
                        if (laterEdited.isNotEmpty()) {
                            notes += "$UNDO_REMOVED_EDITS: ${laterEdited.sorted().joinToString()}"
                        }
                    }
                    "update" -> {
                        val current = readRowRaw(table, rowId, physCols) ?: continue
                        val oldMap = oldJson?.let(log::parseJsonObj) ?: continue
                        val laterFields = log.fieldsEditedAfter(table, rowId, batch, oldMap.keys)
                        val skipped = mutableListOf<String>()
                        val revert = LinkedHashMap<String, Any?>()
                        val prev = LinkedHashMap<String, Any?>()
                        for ((k, v) in oldMap) {
                            if (k !in physCols) continue
                            if (k in laterFields) {
                                skipped += k
                                continue
                            }
                            revert[k] = log.jsonToRaw(v)
                            prev[k] = current[k]
                        }
                        if (skipped.isNotEmpty()) notes += "skipped later edits: ${skipped.distinct().joinToString()}"
                        if (revert.isEmpty()) continue
                        val setSql = revert.keys.joinToString(", ") { "${SchemaSql.quote(it)} = ?" } + ", \"_updated\" = ?"
                        db.exec("UPDATE ${SchemaSql.quote(table)} SET $setSql WHERE \"_id\" = ?", revert.values.toList() + nowMs + rowId)
                        log.record(newBatch, seq.next(), nowMs, "undo:$origAction", source, table, rowId, "update", log.encodeRaw(prev), log.encodeRaw(revert))
                        affectedRows += rowId
                        undoneCount++
                    }
                    "delete" -> {
                        if (readRowRaw(table, rowId, physCols) != null) continue
                        val oldMap = oldJson?.let(log::parseJsonObj) ?: continue
                        val colsToInsert = LinkedHashMap<String, Any?>()
                        colsToInsert["_id"] = rowId
                        for ((k, v) in oldMap) {
                            if (k in physCols && k != "_id") colsToInsert[k] = log.jsonToRaw(v)
                        }
                        colsToInsert.putIfAbsent("_created", nowMs)
                        colsToInsert.putIfAbsent("_updated", nowMs)
                        val colSql = colsToInsert.keys.joinToString(", ") { SchemaSql.quote(it) }
                        val phSql = colsToInsert.keys.joinToString(", ") { "?" }
                        db.exec("INSERT INTO ${SchemaSql.quote(table)} ($colSql) VALUES ($phSql)", colsToInsert.values.toList())
                        log.record(newBatch, seq.next(), nowMs, "undo:$origAction", source, table, rowId, "insert", null, log.encodeRaw(colsToInsert))
                        affectedRows += rowId
                        undoneCount++
                    }
                }
            }

            if (undoneCount == 0) {
                val detail = notes.distinct().joinToString("; ").ifBlank { "rows changed or removed" }
                throw RollbackTx(ActionResult.Rejected("nothing_to_undo", "nothing left to undo in batch $batch: $detail"))
            }
            log.markUndone(batch, newBatch)
            log.prune(newBatch)
            ActionResult.Wrote(newBatch, "undo", affectedRows, notes.distinct().joinToString("; ").ifBlank { null })
        }
        onWrite()
        res
    } catch (e: RollbackTx) {
        e.result
    }

    fun recent(limit: Int = 50): List<LogLine> = log.recent(limit)

    fun undone(): Set<Long> = log.undone()

    fun counts(): Map<String, Int> = manifest.tables.keys.associateWith { t ->
        runCatching {
            db.query("SELECT count(*) FROM ${SchemaSql.quote(t)}")
                .rows.firstOrNull()?.firstOrNull()?.let { (it as? Number)?.toInt() ?: it.toString().toIntOrNull() } ?: 0
        }.getOrDefault(0)
    }

    private fun execWrite(
        batch: Long,
        seq: SeqCounter,
        action: String,
        decl: ActionDecl,
        params: JsonObject,
        source: String,
    ): ActionResult {
        val tName = decl.table ?: return ActionResult.Rejected("bad_manifest", "action has no table")
        val table = manifest.tables[tName] ?: return ActionResult.Rejected("bad_manifest", "no table \"$tName\"")
        return when (decl.kind) {
            ActionKind.insert -> execInsert(batch, seq, action, tName, table, decl, params, source)
            ActionKind.update -> execUpdate(batch, seq, action, tName, table, decl, params, source)
            ActionKind.delete -> execDelete(batch, seq, action, tName, params, source)
            else -> ActionResult.Rejected("not_write", "\"$action\" is not a write action")
        }
    }

    private fun execInsert(
        batch: Long,
        seq: SeqCounter,
        action: String,
        tName: String,
        table: TableDecl,
        decl: ActionDecl,
        params: JsonObject,
        source: String,
    ): ActionResult {
        val allowed = decl.params?.toSet() ?: table.columns.keys
        for (k in params.keys) {
            if (k in SchemaSql.INTERNAL_COLUMNS || k !in allowed || k !in table.columns) {
                return ActionResult.Rejected("bad_params", "unknown parameter \"$k\"")
            }
        }
        val nowMs = clock()
        val values = LinkedHashMap<String, Any?>()
        for ((colName, col) in table.columns) {
            val rawEl = params[colName]
            if (rawEl != null && rawEl !is JsonNull) {
                val converted = Values.toDb(colName, col, rawEl, nowMs, zone).getOrElse {
                    return ActionResult.Rejected("bad_params", it.message ?: "$colName: invalid value")
                }
                values[colName] = converted
            } else if (col.default != null) {
                val defVal = runCatching { Values.defaultOf(col, nowMs, zone) }.getOrElse {
                    return ActionResult.Rejected("bad_manifest", "$colName: bad default (${it.message})")
                }
                values[colName] = defVal
            } else if (col.required) {
                return ActionResult.Rejected("bad_params", "$colName is required")
            } else {
                values[colName] = null
            }
        }
        values["_created"] = nowMs
        values["_updated"] = nowMs
        values["_source"] = source

        val colSql = values.keys.joinToString(", ") { SchemaSql.quote(it) }
        val phSql = values.keys.joinToString(", ") { "?" }
        db.exec("INSERT INTO ${SchemaSql.quote(tName)} ($colSql) VALUES ($phSql)", values.values.toList())
        val rowId = db.query("SELECT last_insert_rowid()").rows.first().first().let {
            (it as? Number)?.toLong() ?: it.toString().toLong()
        }
        val logged = LinkedHashMap(values).apply { put("_id", rowId) }
        log.record(batch, seq.next(), nowMs, action, source, tName, rowId, "insert", null, log.encodeRaw(logged))
        return ActionResult.Wrote(batch, "insert", listOf(rowId))
    }

    private fun execUpdate(
        batch: Long,
        seq: SeqCounter,
        action: String,
        tName: String,
        table: TableDecl,
        decl: ActionDecl,
        params: JsonObject,
        source: String,
    ): ActionResult {
        val rowId = parseRowId(params) ?: return ActionResult.Rejected(
            "bad_params",
            if ("_id" !in params) "_id is required" else "_id: expected an integer row id",
        )
        val allowed = (decl.params?.toSet() ?: table.columns.keys) + "_id"
        val fields = params.keys.filter { it != "_id" }
        if (fields.isEmpty()) return ActionResult.Rejected("bad_params", "nothing to update")
        for (k in fields) {
            if (k in SchemaSql.INTERNAL_COLUMNS || k !in allowed || k !in table.columns) {
                return ActionResult.Rejected("bad_params", "unknown parameter \"$k\"")
            }
        }
        val physCols = tableColumns(tName) ?: return ActionResult.Rejected("bad_manifest", "no table \"$tName\"")
        val current = readRowRaw(tName, rowId, physCols) ?: return ActionResult.Rejected("no_row", "no row $rowId in $tName")

        val nowMs = clock()
        val updates = LinkedHashMap<String, Any?>()
        val oldDiff = LinkedHashMap<String, Any?>()
        val newDiff = LinkedHashMap<String, Any?>()

        for (k in fields) {
            val col = table.columns.getValue(k)
            val converted = Values.toDb(k, col, params.getValue(k), nowMs, zone).getOrElse {
                return ActionResult.Rejected("bad_params", it.message ?: "$k: invalid value")
            }
            updates[k] = converted
            if (!sameDbValue(current[k], converted)) {
                oldDiff[k] = current[k]
                newDiff[k] = converted
            }
        }
        val setSql = updates.keys.joinToString(", ") { "${SchemaSql.quote(it)} = ?" } + ", \"_updated\" = ?"
        db.exec("UPDATE ${SchemaSql.quote(tName)} SET $setSql WHERE \"_id\" = ?", updates.values.toList() + nowMs + rowId)
        log.record(batch, seq.next(), nowMs, action, source, tName, rowId, "update", log.encodeRaw(oldDiff), log.encodeRaw(newDiff))
        return ActionResult.Wrote(batch, "update", listOf(rowId))
    }

    private fun execDelete(
        batch: Long,
        seq: SeqCounter,
        action: String,
        tName: String,
        params: JsonObject,
        source: String,
    ): ActionResult {
        val rowId = parseRowId(params) ?: return ActionResult.Rejected(
            "bad_params",
            if ("_id" !in params) "_id is required" else "_id: expected an integer row id",
        )
        for (k in params.keys) {
            if (k != "_id") return ActionResult.Rejected("bad_params", "unknown parameter \"$k\"")
        }
        val physCols = tableColumns(tName) ?: return ActionResult.Rejected("bad_manifest", "no table \"$tName\"")
        val current = readRowRaw(tName, rowId, physCols) ?: return ActionResult.Rejected("no_row", "no row $rowId in $tName")
        val nowMs = clock()
        db.exec("DELETE FROM ${SchemaSql.quote(tName)} WHERE \"_id\" = ?", listOf(rowId))
        log.record(batch, seq.next(), nowMs, action, source, tName, rowId, "delete", log.encodeRaw(current), null)
        return ActionResult.Wrote(batch, "delete", listOf(rowId))
    }

    private fun runQuery(decl: ActionDecl, params: JsonObject, timeoutMs: Long?): ActionResult {
        val tName = decl.table ?: return ActionResult.Rejected("bad_manifest", "action has no table")
        val table = manifest.tables[tName] ?: return ActionResult.Rejected("bad_manifest", "no table \"$tName\"")
        val filterRes = buildFilters(decl, table, params)
        if (filterRes is FilterResult.Err) return filterRes.rejected
        val (whereSql, args) = filterRes as FilterResult.Ok

        val colNames = listOf("_id") + table.columns.keys + listOf("_source")
        val selectCols = colNames.joinToString(", ") { SchemaSql.quote(it) }
        val orderSql = buildOrderBy(decl.orderBy, table)
            ?: return ActionResult.Rejected("bad_manifest", "bad orderBy \"${decl.orderBy}\"")
        val limit = (decl.limit ?: 200).coerceIn(1, 1000)
        val sql = "SELECT $selectCols FROM ${SchemaSql.quote(tName)}$whereSql ORDER BY $orderSql LIMIT ?"

        val rows = db.query(sql, args + limit, maxRows = limit, timeoutMs = timeoutMs)
        val jsonRows = rows.rows.map { r ->
            colNames.mapIndexed { idx, colName -> Values.fromDb(columnDeclOrInternal(table, colName), r.getOrNull(idx)) }
        }
        return ActionResult.Rows(colNames, jsonRows, rows.total)
    }

    private fun runAggregate(decl: ActionDecl, params: JsonObject, timeoutMs: Long?): ActionResult {
        val tName = decl.table ?: return ActionResult.Rejected("bad_manifest", "action has no table")
        val table = manifest.tables[tName] ?: return ActionResult.Rejected("bad_manifest", "no table \"$tName\"")
        val hasOutput = decl.groupBy.isNotEmpty() || decl.count ||
            decl.sum.isNotEmpty() || decl.avg.isNotEmpty() || decl.min.isNotEmpty() || decl.max.isNotEmpty()
        if (!hasOutput) return ActionResult.Rejected("bad_manifest", "aggregate has nothing to compute")

        val filterRes = buildFilters(decl, table, params)
        if (filterRes is FilterResult.Err) return filterRes.rejected
        val (whereSql, args) = filterRes as FilterResult.Ok

        val selectParts = mutableListOf<String>()
        val outCols = mutableListOf<String>()
        val moneyCols = mutableSetOf<Int>()

        for (g in decl.groupBy) {
            if (g !in table.columns && g !in SchemaSql.INTERNAL_COLUMNS) {
                return ActionResult.Rejected("bad_manifest", "no column \"$g\"")
            }
            selectParts += SchemaSql.quote(g)
            outCols += g
        }
        if (decl.count) {
            selectParts += "count(*)"
            outCols += "count"
        }
        fun addAgg(fn: String, prefix: String, cols: List<String>): ActionResult.Rejected? {
            for (c in cols) {
                if (c !in table.columns) return ActionResult.Rejected("bad_manifest", "no column \"$c\"")
                if (table.columns.getValue(c).type == ColType.money) moneyCols += outCols.size
                selectParts += "$fn(${SchemaSql.quote(c)})"
                outCols += "${prefix}_$c"
            }
            return null
        }
        addAgg("SUM", "sum", decl.sum)?.let { return it }
        addAgg("AVG", "avg", decl.avg)?.let { return it }
        addAgg("MIN", "min", decl.min)?.let { return it }
        addAgg("MAX", "max", decl.max)?.let { return it }

        val groupSql = if (decl.groupBy.isEmpty()) "" else " GROUP BY ${decl.groupBy.joinToString(", ") { SchemaSql.quote(it) }}"
        val orderSql = if (decl.orderBy != null) {
            val ob = decl.orderBy.orEmpty()
            val parts = ob.trim().split(Regex("\\s+"))
            if (parts.size !in 1..2) return ActionResult.Rejected("bad_manifest", "bad orderBy \"$ob\"")
            val col = parts[0]
            if (col !in outCols && col !in table.columns && col !in SchemaSql.INTERNAL_COLUMNS) {
                return ActionResult.Rejected("bad_manifest", "bad orderBy \"$ob\"")
            }
            val dir = parts.getOrNull(1)?.uppercase() ?: "ASC"
            if (dir != "ASC" && dir != "DESC") {
                return ActionResult.Rejected("bad_manifest", "bad orderBy \"$ob\"")
            }
            " ORDER BY ${SchemaSql.quote(col)} $dir"
        } else {
            ""
        }
        val limit = (decl.limit ?: 200).coerceIn(1, 1000)
        val sql = "SELECT ${selectParts.joinToString(", ")} FROM ${SchemaSql.quote(tName)}$whereSql$groupSql$orderSql LIMIT ?"
        val rows = db.query(sql, args + limit, maxRows = limit, timeoutMs = timeoutMs)
        val jsonRows = rows.rows.map { r ->
            r.mapIndexed { idx, v ->
                when {
                    v == null -> JsonNull
                    idx in moneyCols -> JsonPrimitive(centsToMajor(v))
                    idx < decl.groupBy.size -> Values.fromDb(columnDeclOrInternal(table, outCols[idx]), v)
                    v is Number -> JsonPrimitive(v.toDouble().let { if (it == Math.rint(it) && it >= Long.MIN_VALUE && it <= Long.MAX_VALUE) it.toLong() else it })
                    else -> JsonPrimitive(v.toString())
                }
            }
        }
        return ActionResult.Rows(outCols, jsonRows, rows.total)
    }

    private fun centsToMajor(v: Any): Double =
        runCatching { BigDecimal(v.toString()) }.getOrDefault(BigDecimal.ZERO)
            .movePointLeft(2).setScale(2, RoundingMode.HALF_UP).toDouble()

    private sealed class FilterResult {
        data class Ok(val sql: String, val args: List<Any?>) : FilterResult()
        class Err(val rejected: ActionResult.Rejected) : FilterResult()
    }

    private fun buildFilters(decl: ActionDecl, table: TableDecl, params: JsonObject): FilterResult {
        val allowedOps = setOf("=", "!=", "<", "<=", ">", ">=", "like")
        val clauses = mutableListOf<String>()
        val args = mutableListOf<Any?>()
        val nowMs = clock()

        for (k in params.keys) {
            if (k !in decl.filters) return FilterResult.Err(ActionResult.Rejected("bad_params", "unknown parameter \"$k\""))
        }
        for ((param, expr) in decl.filters) {
            val parts = expr.trim().split(Regex("\\s+"))
            val colName = parts.getOrNull(0)
            val op = parts.getOrNull(1)?.lowercase()
            if (parts.size != 2 || colName == null || op == null || op !in allowedOps) {
                return FilterResult.Err(ActionResult.Rejected("bad_manifest", "filter \"$param\": bad expression \"$expr\""))
            }
            if (colName !in table.columns && colName !in SchemaSql.INTERNAL_COLUMNS) {
                return FilterResult.Err(ActionResult.Rejected("bad_manifest", "no column \"$colName\""))
            }
            val rawVal = params[param] ?: continue
            if (rawVal is JsonNull) continue
            val col = columnDeclOrInternal(table, colName)
            val dayDate = if (col.type == ColType.time) Values.dayOnly(rawVal, nowMs, zone) else null
            val dbVal: Any? = if (dayDate != null) {
                val start = dayDate.atStartOfDay(zone).toInstant().toEpochMilli()
                val end = dayDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                when (op) {
                    "<" -> start
                    "<=" -> end - 1L
                    ">" -> end - 1L
                    ">=" -> start
                    else -> start
                }
            } else {
                Values.toDb(param, col, rawVal, nowMs, zone).getOrElse {
                    return FilterResult.Err(ActionResult.Rejected("bad_params", it.message ?: "$param: invalid value"))
                }
            }
            val sqlOp = if (op == "like") "LIKE" else op
            clauses += "${SchemaSql.quote(colName)} $sqlOp ?"
            args += dbVal
        }
        val whereSql = if (clauses.isEmpty()) "" else " WHERE ${clauses.joinToString(" AND ")}"
        return FilterResult.Ok(whereSql, args)
    }

    private fun buildOrderBy(orderBy: String?, table: TableDecl): String? {
        if (orderBy == null) return "\"_id\""
        val parts = orderBy.trim().split(Regex("\\s+"))
        if (parts.size !in 1..2) return null
        val col = parts[0]
        if (col !in table.columns && col !in SchemaSql.INTERNAL_COLUMNS) return null
        val dir = parts.getOrNull(1)?.uppercase() ?: "ASC"
        if (dir != "ASC" && dir != "DESC") return null
        return if (col == "_id") "\"_id\" $dir" else "${SchemaSql.quote(col)} $dir, \"_id\""
    }

    private fun columnDeclOrInternal(table: TableDecl, name: String): ColumnDecl = when (name) {
        "_id" -> ColumnDecl(ColType.ref)
        "_created", "_updated" -> ColumnDecl(ColType.time)
        "_source" -> ColumnDecl(ColType.text)
        else -> table.columns.getValue(name)
    }

    private fun sameDbValue(a: Any?, b: Any?): Boolean {
        if (a === b) return true
        if (a == null || b == null) return false
        if (a is Number && b is Number) {
            val ba = runCatching { BigDecimal(a.toString()) }.getOrNull()
            val bb = runCatching { BigDecimal(b.toString()) }.getOrNull()
            if (ba != null && bb != null) return ba.compareTo(bb) == 0
        }
        return a == b
    }

    private fun parseRowId(params: JsonObject): Long? {
        val p = params["_id"] as? JsonPrimitive ?: return null
        if (p.isString) return null
        val bd = runCatching { BigDecimal(p.content.trim()) }.getOrNull() ?: return null
        return runCatching { bd.longValueExact() }.getOrNull()
    }

    private fun tableColumns(table: String): Set<String>? {
        val rows = db.query("PRAGMA table_info(${SchemaSql.quote(table)})").rows
        if (rows.isEmpty()) return null
        return rows.mapNotNull { it.getOrNull(1)?.toString() }.toSet()
    }

    private fun readRowRaw(table: String, rowId: Long, cols: Set<String>): Map<String, Any?>? {
        val list = cols.toList()
        val sql = "SELECT ${list.joinToString(", ") { SchemaSql.quote(it) }} FROM ${SchemaSql.quote(table)} WHERE \"_id\" = ?"
        val r = db.query(sql, listOf(rowId)).rows.firstOrNull() ?: return null
        return list.mapIndexed { idx, name -> name to r.getOrNull(idx) }.toMap(LinkedHashMap())
    }

    private class SeqCounter {
        private var n = 0
        fun next(): Int = ++n
    }

    private class RollbackTx(val result: ActionResult.Rejected) : RuntimeException()

    companion object {
        const val DEFAULT_LIMIT = 200
        const val LOG_KEEP_MS = ChangeLog.KEEP_LOG_MS
        const val LOG_KEEP_ENTRIES = ChangeLog.KEEP_LOG_ROWS
        const val KEEP_LOG_MS = ChangeLog.KEEP_LOG_MS
        const val KEEP_LOG_ROWS = ChangeLog.KEEP_LOG_ROWS
    }
}
