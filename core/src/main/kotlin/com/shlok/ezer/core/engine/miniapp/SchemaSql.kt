package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.SqlDb
import com.shlok.ezer.core.miniapp.TableDecl

/** SQLite DDL helpers for mini app tables and internal metadata/log tables. */
object SchemaSql {
    const val LOG_TABLE = "_ezer_log"
    const val META_TABLE = "_ezer_meta"
    val INTERNAL_COLUMNS = setOf("_id", "_created", "_updated", "_source")

    fun sqlType(type: ColType): String = when (type) {
        ColType.text, ColType.date, ColType.enum, ColType.json, ColType.file -> "TEXT"
        ColType.number -> "REAL"
        ColType.money, ColType.bool, ColType.time, ColType.ref -> "INTEGER"
    }

    fun quote(name: String): String = "\"" + name.replace("\"", "\"\"") + "\""

    fun createTable(name: String, t: TableDecl): String {
        val cols = mutableListOf(
            "\"_id\" INTEGER PRIMARY KEY AUTOINCREMENT",
            "\"_created\" INTEGER",
            "\"_updated\" INTEGER",
            "\"_source\" TEXT",
        )
        t.columns.forEach { (colName, decl) ->
            cols += "${quote(colName)} ${sqlType(decl.type)}"
        }
        return "CREATE TABLE IF NOT EXISTS ${quote(name)} (${cols.joinToString(", ")})"
    }

    fun internalTables(): List<String> = listOf(
        "CREATE TABLE IF NOT EXISTS $LOG_TABLE (" +
            "batch INTEGER, seq INTEGER, at INTEGER, action TEXT, source TEXT, " +
            "tbl TEXT, row INTEGER, op TEXT, old TEXT, new TEXT, " +
            "PRIMARY KEY(batch, seq))",
        "CREATE TABLE IF NOT EXISTS $META_TABLE (key TEXT PRIMARY KEY, value TEXT)",
    )

    fun init(db: SqlDb, m: MiniAppManifest): Int {
        return db.tx {
            internalTables().forEach { db.exec(it) }
            m.tables.forEach { (name, decl) -> db.exec(createTable(name, decl)) }
            db.exec(
                "INSERT OR IGNORE INTO $META_TABLE (key, value) VALUES (?, ?)",
                listOf("schema_version", m.schema.toString()),
            )
            db.query("SELECT value FROM $META_TABLE WHERE key = ?", listOf("schema_version"))
                .rows.firstOrNull()?.firstOrNull()?.toString()?.toIntOrNull() ?: m.schema
        }
    }
}
