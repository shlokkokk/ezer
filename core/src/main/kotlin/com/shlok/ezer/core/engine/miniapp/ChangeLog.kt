package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.LogLine
import com.shlok.ezer.core.miniapp.MiniAppJson
import com.shlok.ezer.core.miniapp.SqlDb
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Change log persistence, pruning, and row serialization helpers for ActionEngine. */
internal class ChangeLog(
    private val db: SqlDb,
    private val clock: () -> Long,
) {
    fun nextBatch(): Long {
        val current = db.query("SELECT value FROM ${SchemaSql.META_TABLE} WHERE key = ?", listOf("batch_high"))
            .rows.firstOrNull()?.firstOrNull()?.toString()?.toLongOrNull() ?: 0L
        val next = current + 1L
        db.exec(
            "INSERT OR REPLACE INTO ${SchemaSql.META_TABLE} (key, value) VALUES (?, ?)",
            listOf("batch_high", next.toString()),
        )
        return next
    }

    fun record(
        batch: Long,
        seq: Int,
        at: Long,
        action: String,
        source: String,
        table: String,
        row: Long,
        op: String,
        oldJson: String?,
        newJson: String?,
    ) {
        db.exec(
            "INSERT INTO ${SchemaSql.LOG_TABLE} (batch, seq, at, action, source, tbl, row, op, old, new) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            listOf(batch, seq, at, action, source, table, row, op, oldJson, newJson),
        )
    }

    fun prune(currentBatch: Long) {
        val cutoffTime = clock() - KEEP_LOG_MS
        db.exec(
            "DELETE FROM ${SchemaSql.LOG_TABLE} WHERE at < ? AND batch < ?",
            listOf(cutoffTime, currentBatch),
        )
        val count = db.query("SELECT count(*) FROM ${SchemaSql.LOG_TABLE}")
            .rows.firstOrNull()?.firstOrNull()?.let { (it as? Number)?.toInt() ?: it.toString().toIntOrNull() } ?: 0
        if (count > KEEP_LOG_ROWS) {
            val cutoffBatch = db.query(
                "SELECT batch FROM ${SchemaSql.LOG_TABLE} ORDER BY batch DESC, seq DESC LIMIT 1 OFFSET ?",
                listOf(KEEP_LOG_ROWS),
            ).rows.firstOrNull()?.firstOrNull()?.let { (it as? Number)?.toLong() ?: it.toString().toLongOrNull() }
            if (cutoffBatch != null) {
                db.exec(
                    "DELETE FROM ${SchemaSql.LOG_TABLE} WHERE batch <= ? AND batch < ?",
                    listOf(cutoffBatch, currentBatch),
                )
            }
        }
        db.exec(
            "DELETE FROM ${SchemaSql.META_TABLE} WHERE key LIKE 'undone:%' AND CAST(substr(key, 8) AS INTEGER) NOT IN (SELECT DISTINCT batch FROM ${SchemaSql.LOG_TABLE})",
        )
    }

    fun recent(limit: Int = 50): List<LogLine> {
        val rows = db.query(
            "SELECT batch, at, source, action, op, tbl, row FROM ${SchemaSql.LOG_TABLE} ORDER BY batch DESC, seq DESC LIMIT ?",
            listOf(limit),
        ).rows
        return rows.map { r ->
            val batch = (r[0] as? Number)?.toLong() ?: r[0].toString().toLong()
            val at = (r[1] as? Number)?.toLong() ?: r[1].toString().toLong()
            val source = r[2]?.toString().orEmpty()
            val action = r[3]?.toString().orEmpty()
            val op = r[4]?.toString().orEmpty()
            val table = r[5]?.toString().orEmpty()
            val row = r[6]?.toString().orEmpty()
            LogLine(batch, at, source, action, op, table, "$op $table #$row")
        }
    }

    fun undone(): Set<Long> =
        db.query("SELECT key FROM ${SchemaSql.META_TABLE} WHERE key LIKE 'undone:%'")
            .rows.mapNotNull { it.firstOrNull()?.toString()?.removePrefix("undone:")?.toLongOrNull() }
            .toSet()

    fun isUndone(batch: Long): Boolean =
        db.query("SELECT value FROM ${SchemaSql.META_TABLE} WHERE key = ?", listOf("undone:$batch")).rows.isNotEmpty()

    fun markUndone(batch: Long, undoBatch: Long) {
        db.exec(
            "INSERT OR REPLACE INTO ${SchemaSql.META_TABLE} (key, value) VALUES (?, ?)",
            listOf("undone:$batch", undoBatch.toString()),
        )
    }

    fun entriesFor(batch: Long): List<List<Any?>> = db.query(
        "SELECT seq, action, tbl, row, op, old, new FROM ${SchemaSql.LOG_TABLE} WHERE batch = ? ORDER BY seq DESC",
        listOf(batch),
    ).rows

    fun isRowReused(table: String, rowId: Long, afterBatch: Long): Boolean = db.query(
        "SELECT 1 FROM ${SchemaSql.LOG_TABLE} WHERE tbl = ? AND row = ? AND batch > ? AND op = 'insert' AND action NOT LIKE 'undo:%' LIMIT 1",
        listOf(table, rowId, afterBatch),
    ).rows.isNotEmpty()

    fun lastTableDrop(table: String): Long? =
        db.query("SELECT value FROM ${SchemaSql.META_TABLE} WHERE key = ?", listOf("dropped-table:$table"))
            .rows.firstOrNull()?.firstOrNull()?.toString()?.toLongOrNull()

    fun fieldsEditedAfter(table: String, rowId: Long, afterBatch: Long, fields: Set<String>): Set<String> {
        val rows = db.query(
            "SELECT new FROM ${SchemaSql.LOG_TABLE} WHERE tbl = ? AND row = ? AND batch > ? AND op = 'update'",
            listOf(table, rowId, afterBatch),
        ).rows
        val touched = mutableSetOf<String>()
        for (r in rows) {
            val s = r.firstOrNull()?.toString() ?: continue
            parseJsonObj(s).keys.forEach { if (it in fields) touched += it }
        }
        return touched
    }

    fun encodeRaw(map: Map<String, Any?>): String =
        MiniAppJson.encodeToString(JsonObject.serializer(), JsonObject(map.mapValues { (_, v) -> rawToJson(v) }))

    fun parseJsonObj(text: String): JsonObject =
        runCatching { MiniAppJson.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())

    fun jsonToRaw(el: JsonElement): Any? = when (el) {
        is JsonNull -> null
        is JsonPrimitive -> when {
            el.isString -> el.content
            el.content == "true" -> 1L
            el.content == "false" -> 0L
            '.' in el.content || 'e' in el.content.lowercase() -> el.content.toDoubleOrNull() ?: el.content
            else -> el.content.toLongOrNull() ?: el.content.toDoubleOrNull() ?: el.content
        }
        is JsonArray, is JsonObject -> MiniAppJson.encodeToString(JsonElement.serializer(), el)
    }

    private fun rawToJson(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is Boolean -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is String -> JsonPrimitive(v)
        else -> JsonPrimitive(v.toString())
    }

    companion object {
        const val KEEP_LOG_MS = 30L * 24 * 60 * 60 * 1000L
        const val KEEP_LOG_ROWS = 5_000
    }
}
