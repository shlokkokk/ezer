package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import com.shlok.ezer.core.miniapp.Destructive
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.Rename
import com.shlok.ezer.core.miniapp.SchemaPlan
import com.shlok.ezer.core.miniapp.SchemaStep
import com.shlok.ezer.core.miniapp.SqlDb
import com.shlok.ezer.core.miniapp.TableDecl
import java.time.ZoneId

/** Plans and applies SQLite schema migrations between mini app manifests. */
object SchemaDiff {
    fun plan(
        old: MiniAppManifest,
        new: MiniAppManifest,
        renames: List<Rename> = emptyList(),
        db: SqlDb? = null,
    ): SchemaPlan {
        val steps = mutableListOf<SchemaStep>()
        val destructive = mutableListOf<Destructive>()
        val renamesByTable = renames.groupBy { it.table }

        for ((name, table) in new.tables) {
            if (name !in old.tables) {
                steps += SchemaStep.AddTable(name, table)
            }
        }

        for ((name, oldTable) in old.tables) {
            if (name !in new.tables) {
                val rows = db?.let { countRows(it, name) } ?: 0
                destructive += Destructive("drop table $name", rows)
                steps += SchemaStep.DropTable(name)
                continue
            }
            val newTable = new.tables.getValue(name)
            val tableRenames = renamesByTable[name].orEmpty()
                .filter { it.from in oldTable.columns && it.to in newTable.columns && it.from != it.to }
            val renameFrom = tableRenames.map { it.from }.toSet()
            val renameTo = tableRenames.associate { it.to to it.from }
            val dropped = oldTable.columns.keys.filter { it !in newTable.columns && it !in renameFrom }
            val added = newTable.columns.keys.filter { it !in oldTable.columns && it !in renameTo }

            var needsRebuild = tableRenames.isNotEmpty() || dropped.isNotEmpty()
            for (d in dropped) {
                val rows = db?.let { countNonNull(it, name, d) } ?: 0
                destructive += Destructive("drop column $name.$d", rows)
            }
            for (r in tableRenames) {
                if (r.to in oldTable.columns) {
                    val rows = db?.let { countNonNull(it, name, r.to) } ?: 0
                    destructive += Destructive("overwrite column $name.${r.to} via rename from ${r.from}", rows)
                }
            }

            for ((colName, newCol) in newTable.columns) {
                val oldName = renameTo[colName] ?: colName
                val oldCol = oldTable.columns[oldName] ?: continue
                if (oldCol.type != newCol.type) {
                    needsRebuild = true
                    val rows = db?.let { countNonNull(it, name, oldName) } ?: 0
                    destructive += Destructive("change type of $name.$colName from ${oldCol.type} to ${newCol.type}", rows)
                } else if (oldCol.type == ColType.enum) {
                    val removed = oldCol.values.filter { it !in newCol.values }
                    if (removed.isNotEmpty()) {
                        val rows = db?.let { countValuesIn(it, name, oldName, removed) } ?: 0
                        destructive += Destructive("remove enum values ${removed.joinToString()} from $name.$colName", rows)
                    }
                }
            }

            if (needsRebuild) {
                steps += SchemaStep.Rebuild(name, newTable, tableRenames.associate { it.from to it.to }, dropped)
            } else {
                for (colName in added) {
                    steps += SchemaStep.AddColumn(name, colName, newTable.columns.getValue(colName))
                }
            }
        }
        return SchemaPlan(steps, destructive)
    }

    fun apply(db: SqlDb, plan: SchemaPlan, zone: ZoneId) {
        if (plan.steps.isEmpty()) return
        val nowMs = System.currentTimeMillis()
        db.tx {
            for (step in plan.steps) {
                when (step) {
                    is SchemaStep.AddTable -> db.exec(SchemaSql.createTable(step.name, step.decl))
                    is SchemaStep.AddColumn -> {
                        val tq = SchemaSql.quote(step.table)
                        val cq = SchemaSql.quote(step.column)
                        db.exec("ALTER TABLE $tq ADD COLUMN $cq ${SchemaSql.sqlType(step.decl.type)}")
                        backfillDefault(db, step.table, step.column, step.decl, nowMs, zone)
                    }
                    is SchemaStep.Rebuild -> rebuildTable(db, step, nowMs, zone)
                    is SchemaStep.DropTable -> {
                        val batchHigh = currentBatchHigh(db)
                        db.exec(
                            "INSERT OR REPLACE INTO ${SchemaSql.META_TABLE} (key, value) VALUES (?, ?)",
                            listOf("dropped-table:${step.name}", batchHigh.toString()),
                        )
                        db.exec("DROP TABLE IF EXISTS ${SchemaSql.quote(step.name)}")
                    }
                }
            }
            val currentSchema = db.query(
                "SELECT value FROM ${SchemaSql.META_TABLE} WHERE key = ?",
                listOf("schema_version"),
            ).rows.firstOrNull()?.firstOrNull()?.toString()?.toIntOrNull() ?: 1
            db.exec(
                "INSERT OR REPLACE INTO ${SchemaSql.META_TABLE} (key, value) VALUES (?, ?)",
                listOf("schema_version", (currentSchema + 1).toString()),
            )
        }
    }

    private fun rebuildTable(db: SqlDb, step: SchemaStep.Rebuild, nowMs: Long, zone: ZoneId) {
        val oldPhysical = physicalColumns(db, step.table)
        val seq = sqliteSequence(db, step.table)
        val tmpName = "${step.table}__ezer_tmp"
        val droppedSet = step.dropped.toSet()
        val renameToFrom = step.renames.entries.associate { (from, to) -> to to from }

        // Preserve leftover physical columns unless explicitly dropped or reused by target schema.
        val targetCols = LinkedHashMap<String, ColumnDecl>()
        targetCols.putAll(step.decl.columns)
        val extraCols = oldPhysical.filter { (name, _) ->
            name !in SchemaSql.INTERNAL_COLUMNS && name !in targetCols && name !in droppedSet && name !in renameToFrom.values
        }

        val colDefs = mutableListOf(
            "\"_id\" INTEGER PRIMARY KEY AUTOINCREMENT",
            "\"_created\" INTEGER",
            "\"_updated\" INTEGER",
            "\"_source\" TEXT",
        )
        targetCols.forEach { (c, decl) -> colDefs += "${SchemaSql.quote(c)} ${SchemaSql.sqlType(decl.type)}" }
        extraCols.forEach { (c, type) -> colDefs += "${SchemaSql.quote(c)} $type" }

        db.exec("DROP TABLE IF EXISTS ${SchemaSql.quote(tmpName)}")
        db.exec("CREATE TABLE ${SchemaSql.quote(tmpName)} (${colDefs.joinToString(", ")})")

        val physicalNames = oldPhysical.map { it.first }.toSet()
        val dstNames = mutableListOf("_id", "_created", "_updated", "_source")
        val srcExprs = mutableListOf("\"_id\"", "\"_created\"", "\"_updated\"", "\"_source\"")

        for ((c, _) in targetCols) {
            val fromName = renameToFrom[c] ?: c
            if (fromName in physicalNames) {
                dstNames += c
                srcExprs += SchemaSql.quote(fromName)
            }
        }
        for ((c, _) in extraCols) {
            if (c in physicalNames) {
                dstNames += c
                srcExprs += SchemaSql.quote(c)
            }
        }

        val dstSql = dstNames.joinToString(", ") { SchemaSql.quote(it) }
        val srcSql = srcExprs.joinToString(", ")
        db.exec("INSERT INTO ${SchemaSql.quote(tmpName)} ($dstSql) SELECT $srcSql FROM ${SchemaSql.quote(step.table)}")
        db.exec("DROP TABLE ${SchemaSql.quote(step.table)}")
        db.exec("ALTER TABLE ${SchemaSql.quote(tmpName)} RENAME TO ${SchemaSql.quote(step.table)}")

        for ((c, decl) in targetCols) {
            val fromName = renameToFrom[c] ?: c
            if (fromName !in physicalNames) {
                backfillDefault(db, step.table, c, decl, nowMs, zone)
            }
        }

        if (seq != null) {
            runCatching {
                db.exec("DELETE FROM sqlite_sequence WHERE name = ?", listOf(step.table))
                db.exec("INSERT INTO sqlite_sequence (name, seq) VALUES (?, ?)", listOf(step.table, seq))
            }
        }
    }

    private fun backfillDefault(db: SqlDb, table: String, col: String, decl: ColumnDecl, nowMs: Long, zone: ZoneId) {
        if (decl.default == null || Values.defaultDependsOnNow(decl, zone)) return
        val value = runCatching { Values.defaultOf(decl, nowMs, zone) }.getOrNull() ?: return
        db.exec(
            "UPDATE ${SchemaSql.quote(table)} SET ${SchemaSql.quote(col)} = ? WHERE ${SchemaSql.quote(col)} IS NULL",
            listOf(value),
        )
    }

    private fun physicalColumns(db: SqlDb, table: String): List<Pair<String, String>> =
        db.query("PRAGMA table_info(${SchemaSql.quote(table)})").rows.mapNotNull { row ->
            val name = row.getOrNull(1)?.toString() ?: return@mapNotNull null
            val type = row.getOrNull(2)?.toString().orEmpty().ifBlank { "TEXT" }
            name to type
        }

    private fun sqliteSequence(db: SqlDb, table: String): Long? =
        runCatching {
            db.query("SELECT seq FROM sqlite_sequence WHERE name = ?", listOf(table))
                .rows.firstOrNull()?.firstOrNull()?.toString()?.toLongOrNull()
        }.getOrNull()

    private fun currentBatchHigh(db: SqlDb): Long =
        db.query("SELECT value FROM ${SchemaSql.META_TABLE} WHERE key = ?", listOf("batch_high"))
            .rows.firstOrNull()?.firstOrNull()?.toString()?.toLongOrNull() ?: 0L

    private fun countRows(db: SqlDb, table: String): Int =
        runCatching {
            db.query("SELECT count(*) FROM ${SchemaSql.quote(table)}")
                .rows.firstOrNull()?.firstOrNull()?.let { (it as? Number)?.toInt() ?: it.toString().toIntOrNull() } ?: 0
        }.getOrDefault(0)

    private fun countNonNull(db: SqlDb, table: String, col: String): Int =
        runCatching {
            db.query("SELECT count(*) FROM ${SchemaSql.quote(table)} WHERE ${SchemaSql.quote(col)} IS NOT NULL")
                .rows.firstOrNull()?.firstOrNull()?.let { (it as? Number)?.toInt() ?: it.toString().toIntOrNull() } ?: 0
        }.getOrDefault(0)

    private fun countValuesIn(db: SqlDb, table: String, col: String, values: List<String>): Int {
        if (values.isEmpty()) return 0
        val placeholders = values.joinToString(", ") { "?" }
        return runCatching {
            db.query(
                "SELECT count(*) FROM ${SchemaSql.quote(table)} WHERE ${SchemaSql.quote(col)} IN ($placeholders)",
                values,
            ).rows.firstOrNull()?.firstOrNull()?.let { (it as? Number)?.toInt() ?: it.toString().toIntOrNull() } ?: 0
        }.getOrDefault(0)
    }
}
