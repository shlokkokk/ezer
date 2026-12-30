package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.DataCheck
import com.shlok.ezer.core.miniapp.DataProblem
import com.shlok.ezer.core.miniapp.ImportedDataException
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.SqlDb
import com.shlok.ezer.core.miniapp.SqlOpener
import com.shlok.ezer.core.miniapp.TableDecl
import java.io.File

/** The data that came with a mini app someone sent. It is read row by row and never used as it is. */
object ImportedData {
    /** Numbers up to here are exact in the JavaScript of a page. */
    const val MAX_ID: Long = (1L shl 53) - 1
    private const val QUERY_MS = 2_000L

    fun check(file: File, m: MiniAppManifest, opener: SqlOpener): DataCheck = try {
        read(file, m, opener).check
    } catch (e: ImportedDataException) {
        DataCheck.Unusable(e.problem, e.message.orEmpty())
    }

    /** Copies what is good into the empty tables of [target], and says how many rows that were. */
    fun copy(source: File, target: SqlDb, m: MiniAppManifest, opener: SqlOpener): Int {
        val good = read(source, m, opener)
        return target.tx {
            for ((table, rows) in good.tables) {
                if (target.query("SELECT 1 FROM ${SchemaSql.quote(table)} LIMIT 1").rows.isNotEmpty()) throw ImportedDataException(DataProblem.CopyFailed, "table $table of the new mini app is not empty")
                val columns = good.columns.getValue(table)
                val insert = "INSERT INTO ${SchemaSql.quote(table)} (${columns.joinToString("") { SchemaSql.quote(it) + ", " }}_source) VALUES (${"?, ".repeat(columns.size)}'import')"
                for (row in rows) target.exec(insert, row)
            }
            good.check.total
        }
    }

    private class Good(val columns: Map<String, List<String>>, val tables: Map<String, List<List<Any?>>>, nulled: Int, skipped: Int) {
        val check = DataCheck.Usable(tables.mapValues { it.value.size }, nulled, skipped)
    }

    private fun read(file: File, m: MiniAppManifest, opener: SqlOpener): Good = try {
        opener.open(file, false).use { Reader(it, m).read() }
    } catch (e: ImportedDataException) {
        throw e
    } catch (e: Exception) {
        throw ImportedDataException(DataProblem.Unreadable, "not a readable SQLite database: ${e.message ?: e.javaClass.simpleName}")
    }

    private class Reader(private val db: SqlDb, private val m: MiniAppManifest) {
        private var nulled = 0
        private var skipped = 0

        private fun ask(sql: String) = db.query(sql, timeoutMs = QUERY_MS)

        private fun bad(problem: DataProblem, detail: String): Nothing = throw ImportedDataException(problem, detail)

        fun read(): Good {
            if (ask("PRAGMA quick_check").rows.firstOrNull()?.firstOrNull() != "ok") bad(DataProblem.Damaged, "the database is damaged")
            val made = ask("SELECT name, type, sql FROM sqlite_master").rows.associate { (name, type, sql) -> name to (type to (sql as? String).orEmpty()) }
            val columns = m.tables.mapValues { (_, t) -> listOf("_id", "_created", "_updated") + t.columns.keys }
            return Good(columns, m.tables.mapValues { (name, t) -> table(name, t, made[name], columns.getValue(name)) }, nulled, skipped)
        }

        private fun table(name: String, t: TableDecl, made: Pair<Any?, String>?, columns: List<String>): List<List<Any?>> {
            val (type, sql) = made ?: bad(DataProblem.MissingTable, "table $name is missing")
            // A view or a virtual table could run something when it is read.
            if (type != "table" || sql.trimStart().startsWith("CREATE VIRTUAL", ignoreCase = true)) bad(DataProblem.NotPlainTable, "$name is not a plain table")
            val there = db.columnTypes(name)
            val wanted = mapOf("_id" to "INTEGER", "_created" to "INTEGER", "_updated" to "INTEGER", "_source" to "TEXT") + t.columns.mapValues { SchemaSql.sqlType(it.value.type) }
            for ((column, sqlType) in wanted) if (!there[column].equals(sqlType, ignoreCase = true)) bad(DataProblem.ColumnMismatch, "$name.$column is missing or is not $sqlType")
            val table = SchemaSql.quote(name)
            val (all, different) = ask("SELECT count(*), count(DISTINCT _id) FROM $table").rows.single()
            if (all != different) bad(DataProblem.RepeatedId, "$name has repeated _id values")
            return ask("SELECT ${columns.joinToString(", ") { SchemaSql.quote(it) }} FROM $table ORDER BY _id").rows.mapNotNull { row(name, t, columns, it) }
        }

        /** A value that does not fit is left out, and the row with it when the app needs that value. */
        private fun row(table: String, t: TableDecl, columns: List<String>, row: List<Any?>): List<Any?>? {
            var empty = 0
            var needed = false
            val out = columns.zip(row) { name, v ->
                val c = t.columns[name]
                val fits = when {
                    name == "_id" -> if (v is Long && v in 1..MAX_ID) v else bad(DataProblem.WrongValue, "$table._id $v is not an integer in 1..$MAX_ID")
                    c == null -> v as? Long
                    else -> Values.fromStored(name, c, v).getOrNull()
                }
                if (c != null && c.required && (fits == null && v != null)) needed = true else if (fits == null && v != null) empty++
                fits
            }
            if (needed) skipped++ else nulled += empty
            return out.takeUnless { needed }
        }
    }
}
