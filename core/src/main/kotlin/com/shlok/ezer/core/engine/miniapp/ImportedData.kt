package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.DataCheck
import com.shlok.ezer.core.miniapp.DataProblem
import com.shlok.ezer.core.miniapp.ImportedDataException
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.SqlDb
import com.shlok.ezer.core.miniapp.SqlOpener
import java.io.File

/** Validates and copies imported SQLite databases into mini app storage. */
object ImportedData {
    const val MAX_ID = (1L shl 53) - 1
    private const val CHECK_TIMEOUT_MS = 2_000L

    fun check(file: File, m: MiniAppManifest, opener: SqlOpener): DataCheck {
        if (!file.isFile) return DataCheck.Unusable(DataProblem.Unreadable, "file not found")
        return try {
            opener.open(file, true).use { db ->
                val quick = db.query("PRAGMA quick_check", timeoutMs = CHECK_TIMEOUT_MS)
                    .rows.firstOrNull()?.firstOrNull()?.toString()
                if (!quick.equals("ok", ignoreCase = true)) {
                    return DataCheck.Unusable(DataProblem.Damaged, "quick_check: $quick")
                }

                val master = db.query("SELECT name, type, sql FROM sqlite_master WHERE type IN ('table', 'view')").rows
                    .associateBy { it[0]?.toString().orEmpty() }

                val counts = LinkedHashMap<String, Int>()
                var totalNulled = 0
                var totalSkipped = 0

                for ((tableName, tableDecl) in m.tables) {
                    val info = master[tableName]
                        ?: return DataCheck.Unusable(DataProblem.MissingTable, "missing table \"$tableName\"")
                    val objType = info[1]?.toString().orEmpty()
                    val createSql = info[2]?.toString().orEmpty()
                    if (objType != "table" || createSql.uppercase().startsWith("CREATE VIRTUAL TABLE")) {
                        return DataCheck.Unusable(DataProblem.NotPlainTable, "\"$tableName\" is not a plain table")
                    }

                    val physCols = db.query("PRAGMA table_info(${SchemaSql.quote(tableName)})", timeoutMs = CHECK_TIMEOUT_MS)
                        .rows.associate { row ->
                            row[1].toString() to row[2].toString().uppercase()
                        }

                    for (internal in SchemaSql.INTERNAL_COLUMNS) {
                        if (internal !in physCols) {
                            return DataCheck.Unusable(DataProblem.ColumnMismatch, "$tableName missing $internal")
                        }
                    }
                    for ((colName, colDecl) in tableDecl.columns) {
                        val physType = physCols[colName]
                            ?: return DataCheck.Unusable(DataProblem.ColumnMismatch, "$tableName missing column $colName")
                        val wantType = SchemaSql.sqlType(colDecl.type)
                        if (physType.isNotEmpty() && physType != wantType) {
                            return DataCheck.Unusable(DataProblem.ColumnMismatch, "$tableName.$colName has type $physType, expected $wantType")
                        }
                    }

                    val allCols = listOf("_id", "_created", "_updated", "_source") + tableDecl.columns.keys
                    val sql = "SELECT ${allCols.joinToString(", ") { SchemaSql.quote(it) }} FROM ${SchemaSql.quote(tableName)}"
                    val rows = db.query(sql, timeoutMs = CHECK_TIMEOUT_MS).rows
                    val seenIds = HashSet<Long>()
                    var validRows = 0

                    for (row in rows) {
                        val idVal = (row[0] as? Number)?.toLong()
                            ?: return DataCheck.Unusable(DataProblem.WrongValue, "$tableName._id must be integer")
                        if (idVal !in 1..MAX_ID) {
                            return DataCheck.Unusable(DataProblem.WrongValue, "$tableName._id out of safe range: $idVal")
                        }
                        if (!seenIds.add(idVal)) {
                            return DataCheck.Unusable(DataProblem.RepeatedId, "$tableName has repeated _id $idVal")
                        }
                        var skip = false
                        var nulled = 0
                        tableDecl.columns.entries.forEachIndexed { i, (colName, colDecl) ->
                            val raw = row[i + 4]
                            val ok = runCatching { Values.fromStored(colName, colDecl, raw) }
                            if (ok.isFailure) {
                                if (colDecl.required) skip = true else nulled++
                            }
                        }
                        if (skip) {
                            totalSkipped++
                        } else {
                            totalNulled += nulled
                            validRows++
                        }
                    }
                    counts[tableName] = validRows
                }
                DataCheck.Usable(counts, totalNulled, totalSkipped)
            }
        } catch (e: Exception) {
            DataCheck.Unusable(DataProblem.Unreadable, e.message ?: "cannot read database")
        }
    }

    fun copy(source: File, target: File, m: MiniAppManifest, opener: SqlOpener): DataCheck.Usable {
        val checked = check(source, m, opener)
        if (checked is DataCheck.Unusable) {
            throw ImportedDataException(checked.problem, checked.detail)
        }
        target.parentFile?.mkdirs()
        opener.open(target, false).use { dst ->
            SchemaSql.init(dst, m)
            opener.open(source, true).use { src ->
                dst.tx {
                    var totalNulled = 0
                    var totalSkipped = 0
                    val counts = LinkedHashMap<String, Int>()
                    for ((tableName, tableDecl) in m.tables) {
                        val existing = dst.query("SELECT count(*) FROM ${SchemaSql.quote(tableName)}")
                            .rows.firstOrNull()?.firstOrNull()?.let { (it as? Number)?.toInt() ?: it.toString().toIntOrNull() } ?: 0
                        if (existing != 0) {
                            throw ImportedDataException(DataProblem.CopyFailed, "target table \"$tableName\" is not empty")
                        }
                        val allCols = listOf("_id", "_created", "_updated", "_source") + tableDecl.columns.keys
                        val selectSql = "SELECT ${allCols.joinToString(", ") { SchemaSql.quote(it) }} FROM ${SchemaSql.quote(tableName)}"
                        val insertSql = "INSERT INTO ${SchemaSql.quote(tableName)} (${allCols.joinToString(", ") { SchemaSql.quote(it) }}) VALUES (${allCols.joinToString(", ") { "?" }})"
                        val rows = src.query(selectSql, timeoutMs = CHECK_TIMEOUT_MS).rows
                        var copied = 0
                        for (row in rows) {
                            val values = mutableListOf<Any?>(row[0], row[1], row[2], "import")
                            var skip = false
                            var nulled = 0
                            tableDecl.columns.entries.forEachIndexed { i, (colName, colDecl) ->
                                val raw = row[i + 4]
                                val cleaned = runCatching { Values.fromStored(colName, colDecl, raw) }
                                if (cleaned.isSuccess) {
                                    values += cleaned.getOrNull()
                                } else if (colDecl.required) {
                                    skip = true
                                } else {
                                    values += null
                                    nulled++
                                }
                            }
                            if (skip) {
                                totalSkipped++
                            } else {
                                dst.exec(insertSql, values)
                                totalNulled += nulled
                                copied++
                            }
                        }
                        counts[tableName] = copied
                    }
                    DataCheck.Usable(counts, totalNulled, totalSkipped)
                }
            }
        }
        return checked as DataCheck.Usable
    }
}
