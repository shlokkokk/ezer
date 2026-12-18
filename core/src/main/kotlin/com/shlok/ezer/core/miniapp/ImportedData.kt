package com.shlok.ezer.core.miniapp

import java.io.File

enum class DataProblem {
    
    Unreadable,

    
    Damaged,

    
    MissingTable,

    
    NotPlainTable,

    
    ColumnMismatch,

    
    WrongValue,

    
    RepeatedId,

    
    CopyFailed,
}

sealed interface DataCheck {
    
    data class Usable(val rows: Map<String, Int>, val nulled: Int = 0, val skipped: Int = 0) : DataCheck {
        val total: Int get() = rows.values.sum()
    }

    
    data class Unusable(val problem: DataProblem, val detail: String) : DataCheck
}

class ImportedDataException(val problem: DataProblem, detail: String) : IllegalArgumentException(detail)

object ImportedData {
    
    private const val TIMEOUT_MS = 2_000L

    
    const val MAX_ID = (1L shl 53) - 1

    
    private val INTERNAL = linkedMapOf("_id" to "INTEGER", "_created" to "INTEGER", "_updated" to "INTEGER", "_source" to "TEXT")

    
    private class Read(val check: DataCheck, val rows: Map<String, SqlRows> = emptyMap())

    
    fun check(file: File, m: MiniAppManifest, opener: SqlOpener): DataCheck = read(file, m, opener).check

    
    fun copy(source: File, target: SqlDb, m: MiniAppManifest, opener: SqlOpener): Int {
        val read = read(source, m, opener)
        (read.check as? DataCheck.Unusable)?.let { throw ImportedDataException(it.problem, it.detail) }
        return target.tx {
            read.rows.entries.sumOf { (t, r) ->
                val left = target.query("SELECT count(*) FROM ${SchemaSql.quote(t)}").rows.single().single() as Long
                if (left != 0L) throw ImportedDataException(DataProblem.CopyFailed, "table $t of the new mini app is not empty")
                val cols = r.columns + "_source"
                val insert = "INSERT INTO ${SchemaSql.quote(t)} (${cols.joinToString(", ") { SchemaSql.quote(it) }}) " +
                    "VALUES (${r.columns.joinToString(", ") { "?" }}, 'import')"
                r.rows.forEach { target.exec(insert, it) }
                r.rows.size
            }
        }
    }

    private fun read(file: File, m: MiniAppManifest, opener: SqlOpener): Read = try {
        opener.open(file, false).use { inspect(it, m) }
    } catch (e: ImportedDataException) {
        Read(DataCheck.Unusable(e.problem, e.message.orEmpty()))
    } catch (e: Exception) {
        Read(DataCheck.Unusable(DataProblem.Unreadable, "not a readable SQLite database: ${e.message ?: e.javaClass.simpleName}"))
    }

    
    private fun select(table: String, decl: TableDecl): String {
        val cols = INTERNAL.keys.filter { it != "_source" } + decl.columns.keys
        return "SELECT ${cols.joinToString(", ") { SchemaSql.quote(it) }} FROM ${SchemaSql.quote(table)} ORDER BY _id"
    }

    private fun inspect(db: SqlDb, m: MiniAppManifest): Read {
        fun bad(p: DataProblem, detail: String) = Read(DataCheck.Unusable(p, detail))
        val ok = db.query("PRAGMA quick_check", timeoutMs = TIMEOUT_MS).rows.firstOrNull()?.firstOrNull()
        if (ok != "ok") return bad(DataProblem.Damaged, "the database is damaged")
        val master = db.query("SELECT name, type, sql FROM sqlite_master", timeoutMs = TIMEOUT_MS).rows
            .associate { (it[0] as? String) to (it[1] as? String to it[2] as? String) }
        val counts = LinkedHashMap<String, Int>()
        val rows = LinkedHashMap<String, SqlRows>()
        val tally = Tally()
        for ((table, decl) in m.tables) {
            val (type, sql) = master[table] ?: return bad(DataProblem.MissingTable, "table $table is missing")
            if (type != "table" || sql.orEmpty().trimStart().startsWith("CREATE VIRTUAL", ignoreCase = true)) {
                return bad(DataProblem.NotPlainTable, "$table is not a plain table")
            }
            val q = SchemaSql.quote(table)
            val physical = db.query("PRAGMA table_info($q)", timeoutMs = TIMEOUT_MS).let { r ->
                val name = r.columns.indexOf("name")
                val ty = r.columns.indexOf("type")
                r.rows.associate { it[name] as String to (it[ty] as? String).orEmpty() }
            }
            val wanted = INTERNAL + decl.columns.mapValues { SchemaSql.sqlType(it.value.type) }
            wanted.forEach { (col, ty) ->
                if (!physical[col].equals(ty, ignoreCase = true)) return bad(DataProblem.ColumnMismatch, "$table.$col is missing or is not $ty")
            }
            val n = db.query("SELECT count(*), count(DISTINCT _id) FROM $q", timeoutMs = TIMEOUT_MS).rows.single()
            if (n[0] != n[1]) return bad(DataProblem.RepeatedId, "$table has repeated _id values")
            val r = db.query(select(table, decl), timeoutMs = TIMEOUT_MS)
            val kept = r.rows.mapNotNull { clean(table, decl, r.columns, it, tally) }
            rows[table] = r.copy(rows = kept)
            counts[table] = kept.size
        }
        return Read(DataCheck.Usable(counts, tally.nulled, tally.skipped), rows)
    }

    
    private class Tally {
        var nulled = 0
        var skipped = 0
    }

    
    private fun clean(table: String, decl: TableDecl, columns: List<String>, row: List<Any?>, tally: Tally): List<Any?>? {
        var nulled = 0
        var skip = false
        val out = columns.mapIndexed { i, col ->
            val v = row[i]
            when (col) {
                "_id" -> (v as? Long)?.takeIf { it in 1..MAX_ID }
                    ?: throw ImportedDataException(DataProblem.WrongValue, "$table._id $v is not an integer in 1..$MAX_ID")
                "_created", "_updated" -> if (v == null || v is Long) v else null.also { nulled++ }
                else -> {
                    val d = decl.columns.getValue(col)
                    Values.fromStored(col, d, v).getOrElse {
                        if (d.required) skip = true else nulled++
                        null
                    }
                }
            }
        }
        if (skip) {
            tally.skipped++
            return null
        }
        tally.nulled += nulled
        return out
    }
}
