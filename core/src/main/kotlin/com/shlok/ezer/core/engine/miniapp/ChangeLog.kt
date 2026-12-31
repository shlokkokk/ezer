package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.LogLine
import com.shlok.ezer.core.miniapp.SqlDb
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** One changed row: what was in it and what is in it now, the fields that changed only when it was there before and after. */
internal class Change(val table: String, val row: Long, val op: String, val old: JsonObject?, val new: JsonObject?)

/** What was changed in the database of a mini app, so that it can be taken back. What is written together is one batch with one number. */
internal class ChangeLog(private val db: SqlDb) {
    /** The highest number that was ever given. The log forgets old batches, and an older copy of the data may come back, so it is also kept apart. */
    fun highest(): Long = one("SELECT max(coalesce((SELECT max(batch) FROM $LOG), 0), coalesce((SELECT CAST(value AS INTEGER) FROM $META WHERE key = ?), 0))", HIGHEST) as Long

    fun keepHighest(batch: Long) = keep(HIGHEST, batch)

    /** Batches up to now cannot bring rows back into [table], as another one may get its name. */
    fun tableDropped(table: String) = keep(DROPPED + table, highest())

    fun droppedAt(table: String): Long = one("SELECT CAST(value AS INTEGER) FROM $META WHERE key = ?", DROPPED + table) as Long? ?: 0L

    private fun keep(key: String, batch: Long) { db.exec("INSERT OR REPLACE INTO $META (key, value) VALUES (?, ?)", listOf(key, batch.toString())) }

    private fun one(sql: String, vararg args: Any?): Any? = db.query(sql, args.asList()).rows.firstOrNull()?.first()

    fun begin(atMs: Long, source: String): Batch {
        val number = highest() + 1
        keepHighest(number)
        db.exec("DELETE FROM $META WHERE key = ?", listOf("$UNDONE$number"))
        return Batch(number, atMs, source)
    }

    inner class Batch(val number: Long, val atMs: Long, val source: String) {
        private var entries = 0L

        fun add(action: String, change: Change) {
            db.exec(
                "INSERT INTO $LOG (batch, seq, at, action, source, tbl, row, op, old, new) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                listOf(number, ++entries, atMs, action, source, change.table, change.row, change.op, change.old?.toString(), change.new?.toString()),
            )
        }

        /** Forgets what is too old or too much, never this batch. */
        fun finish() {
            db.exec("DELETE FROM $LOG WHERE at < ? AND batch < ?", listOf(atMs - KEEP_MS, number))
            val tooMuch = one("SELECT batch FROM $LOG ORDER BY batch DESC, seq DESC LIMIT 1 OFFSET ?", KEEP_ENTRIES)
            if (tooMuch != null) db.exec("DELETE FROM $LOG WHERE batch <= ? AND batch < ?", listOf(tooMuch, number))
            db.exec("DELETE FROM $META WHERE key LIKE '$UNDONE%' AND CAST(substr(key, ${UNDONE.length + 1}) AS INTEGER) NOT IN (SELECT DISTINCT batch FROM $LOG)")
        }
    }

    /** The last change first, the way it has to be taken back. */
    fun of(batch: Long): List<Change> = db.query("SELECT tbl, row, op, old, new FROM $LOG WHERE batch = ? ORDER BY seq DESC", listOf(batch)).rows
        .map { (table, row, op, old, new) -> Change(table as String, row as Long, op as String, parsed(old), parsed(new)) }

    private fun parsed(text: Any?): JsonObject? = (text as String?)?.let { Json.parseToJsonElement(it).jsonObject }

    /** Rows that got the number of a deleted one after [batch]. A row that an undo brought back is still the same one. */
    fun newRowsAfter(batch: Long): Set<Pair<String, Long>> =
        db.query("SELECT DISTINCT tbl, row FROM $LOG WHERE batch > ? AND op = 'insert' AND action NOT LIKE 'undo:%'", listOf(batch)).rows.mapTo(HashSet()) { (table, row) -> table as String to row as Long }

    fun isUndone(batch: Long): Boolean = one("SELECT 1 FROM $META WHERE key = ?", "$UNDONE$batch") != null

    fun markUndone(batch: Long, by: Long) = keep("$UNDONE$batch", by)

    fun undone(): Set<Long> = db.query("SELECT key FROM $META WHERE key LIKE '$UNDONE%'").rows.mapNotNullTo(LinkedHashSet()) { (it.first() as String).removePrefix(UNDONE).toLongOrNull() }

    fun inserting(table: String, row: Long): Long? = one("SELECT batch FROM $LOG WHERE tbl = ? AND row = ? AND op = 'insert' ORDER BY batch DESC LIMIT 1", table, row) as Long?

    /** One line for each action, table and kind of change of a batch, the newest batch first. */
    fun recent(limit: Int): List<LogLine> = db.query(
        "SELECT batch, max(at), min(source), coalesce(action, ''), op, tbl, count(DISTINCT row) FROM $LOG GROUP BY batch, action, tbl, op ORDER BY batch DESC, min(seq) LIMIT ?",
        listOf(limit.coerceAtLeast(0)),
    ).rows.map { line ->
        val op = line[4] as String
        val table = line[5] as String
        LogLine(line[0] as Long, line[1] as Long, line[2] as String, line[3] as String, op, table, "$table ${SIGNS[op] ?: "?"}${line[6]}")
    }

    private companion object {
        const val LOG = SchemaSql.LOG_TABLE
        const val META = SchemaSql.META_TABLE
        const val HIGHEST = "batch_high"
        const val DROPPED = "dropped-table:"
        const val UNDONE = "undone:"
        const val KEEP_MS = 30L * 24 * 60 * 60 * 1000
        const val KEEP_ENTRIES = 5_000
        val SIGNS = mapOf("insert" to "+", "update" to "~", "delete" to "-")
    }
}

/** Single rows of a table, as they go into the [ChangeLog]. */
internal class TableRows(private val db: SqlDb) {
    fun read(table: String, id: Long): JsonObject? {
        val found = db.query("SELECT * FROM ${SchemaSql.quote(table)} WHERE _id = ?", listOf(id))
        return found.rows.singleOrNull()?.let { row -> JsonObject(found.columns.zip(row.map(::toJson)).toMap()) }
    }

    fun insert(table: String, values: Map<String, Any?>) {
        db.exec("INSERT INTO ${SchemaSql.quote(table)} (${values.keys.joinToString(", ") { SchemaSql.quote(it) }}) VALUES (${values.keys.joinToString(", ") { "?" }})", values.values.toList())
    }

    fun update(table: String, id: Long, values: Map<String, Any?>, nowMs: Long) {
        val all = values + ("_updated" to nowMs)
        db.exec("UPDATE ${SchemaSql.quote(table)} SET ${all.keys.joinToString(", ") { SchemaSql.quote(it) + " = ?" }} WHERE _id = ?", all.values + id)
    }

    fun delete(table: String, id: Long) { db.exec("DELETE FROM ${SchemaSql.quote(table)} WHERE _id = ?", listOf(id)) }

    companion object {
        fun toJson(v: Any?): JsonElement = when (v) {
            null -> JsonNull
            is Long -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v.toDouble())
            else -> JsonPrimitive(v.toString())
        }

        fun fromJson(v: JsonElement): Any? = when {
            v is JsonNull -> null
            v !is JsonPrimitive -> v.toString()
            v.isString -> v.content
            else -> v.content.toLongOrNull() ?: v.content.toDouble()
        }
    }
}

internal fun JsonObject.only(names: Set<String>): JsonObject = JsonObject(filterKeys { it in names })
