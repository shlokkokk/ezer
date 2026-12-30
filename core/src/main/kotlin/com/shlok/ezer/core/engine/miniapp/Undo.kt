package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.SqlDb
import com.shlok.ezer.core.miniapp.UNDO_REMOVED_EDITS
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

/** Takes back one batch as far as that is still possible, and says what it left out. Later edits of other fields stay. */
internal class Undo(private val db: SqlDb, private val log: ChangeLog) {
    private val rows = TableRows(db)

    fun run(batch: Long, source: String, nowMs: Long): ActionResult.Wrote {
        if (log.isUndone(batch)) reject("already_undone", "batch $batch was already undone")
        val changes = log.of(batch)
        if (changes.isEmpty()) reject("no_batch", "no batch $batch in the change log (it keeps 30 days)")
        val left = LeftOut(severalRows = changes.distinctBy { it.table to it.row }.size > 1)
        val dropped = changes.map { it.table }.distinct().filter { log.droppedAt(it) >= batch }
        val taken = log.newRowsAfter(batch)
        val undo = log.begin(nowMs, source)
        val done = LinkedHashSet<Long>()
        for (change in changes) {
            val columns = if (change.table in dropped) emptySet() else db.columnTypes(change.table).keys
            val row = "${change.table}#${change.row}"
            val back = when {
                columns.isEmpty() -> null.also { left.tables += change.table }
                (change.table to change.row) in taken -> null.also { left.gone += row }
                else -> takeBack(change, columns, row, left, nowMs)
            } ?: continue
            undo.add("undo:$batch", back)
            done += change.row
        }
        if (done.isEmpty()) reject("nothing_to_undo", "nothing left to undo in batch $batch: ${left.note()}")
        log.markUndone(batch, undo.number)
        undo.finish()
        return ActionResult.Wrote(undo.number, "undo", done.toList(), left.note())
    }

    /** The change that was made, null when none was. */
    private fun takeBack(change: Change, columns: Set<String>, row: String, left: LeftOut, nowMs: Long): Change? {
        val now = rows.read(change.table, change.row)
        val written = change.new.orEmpty()
        return when (change.op) {
            "insert" -> {
                if (now == null) return null.also { left.gone += row }
                left.removedEdits += written.filter { (field, v) -> field in columns && field !in SchemaSql.INTERNAL_COLUMNS && now[field] != v }.keys.map { left.name(row, it) }
                rows.delete(change.table, change.row)
                Change(change.table, change.row, "delete", now, null)
            }
            "delete" -> {
                if (now != null) return null.also { left.back += row }
                val (kept, lost) = (change.old ?: return null).entries.partition { it.key in columns }
                left.columns += lost.map { left.name(row, it.key) }
                rows.insert(change.table, kept.associate { (field, v) -> field to TableRows.fromJson(v) })
                Change(change.table, change.row, "insert", null, rows.read(change.table, change.row))
            }
            "update" -> {
                if (now == null) return null.also { left.gone += row }
                val before = change.old ?: return null
                val restored = LinkedHashMap<String, JsonElement>()
                for ((field, v) in written) when {
                    field !in columns -> left.columns += left.name(row, field)
                    now[field] != v -> left.laterEdits += left.name(row, field)
                    else -> restored[field] = before[field] ?: JsonNull
                }
                if (restored.isEmpty()) return null
                rows.update(change.table, change.row, restored.mapValues { TableRows.fromJson(it.value) }, nowMs)
                Change(change.table, change.row, "update", now.only(restored.keys), rows.read(change.table, change.row)?.only(restored.keys))
            }
            else -> null
        }
    }

    /** What could not be taken back. */
    private class LeftOut(private val severalRows: Boolean) {
        val laterEdits = LinkedHashSet<String>()
        val removedEdits = LinkedHashSet<String>()
        val columns = LinkedHashSet<String>()
        val tables = LinkedHashSet<String>()
        val gone = LinkedHashSet<String>()
        val back = LinkedHashSet<String>()

        fun name(row: String, field: String) = if (severalRows) "$row.$field" else field

        fun note(): String? = listOf(
            "skipped later edits" to laterEdits, UNDO_REMOVED_EDITS to removedEdits, "skipped removed columns" to columns,
            "skipped removed tables" to tables, "skipped rows no longer there" to gone, "skipped rows already back" to back,
        ).filter { it.second.isNotEmpty() }.joinToString("; ") { (what, names) -> "$what: ${names.joinToString(", ")}" }.ifEmpty { null }
    }
}
