package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.SqlDb
import com.shlok.ezer.core.miniapp.TableDecl

/** The tables of a mini app as SQL. */
object SchemaSql {
    const val LOG_TABLE: String = "_ezer_log"
    const val META_TABLE: String = "_ezer_meta"

    /** Columns every table has and Ezer fills. The names and their order are part of the databases that are saved already. */
    private val OWN = linkedMapOf("_id" to "INTEGER PRIMARY KEY AUTOINCREMENT", "_created" to "INTEGER", "_updated" to "INTEGER", "_source" to "TEXT")
    val INTERNAL_COLUMNS: Set<String> = OWN.keys

    fun sqlType(type: ColType): String = when (type) {
        ColType.number -> "REAL"
        ColType.money, ColType.bool, ColType.time, ColType.ref -> "INTEGER"
        ColType.text, ColType.date, ColType.enum, ColType.json, ColType.file -> "TEXT"
    }

    fun quote(name: String): String = '"' + name.replace("\"", "\"\"") + '"'

    fun createTable(name: String, t: TableDecl): String =
        (OWN.map { (column, type) -> "$column $type" } + t.columns.map { (column, c) -> "${quote(column)} ${sqlType(c.type)}" }).joinToString(", ", "CREATE TABLE ${quote(name)} (", ")")

    /** The log for undo, and the version of the schema. */
    fun internalTables(): List<String> = listOf(
        "CREATE TABLE IF NOT EXISTS $LOG_TABLE (batch INTEGER, seq INTEGER, at INTEGER, action TEXT, source TEXT, tbl TEXT, row INTEGER, op TEXT, old TEXT, new TEXT, PRIMARY KEY(batch, seq))",
        "CREATE TABLE IF NOT EXISTS $META_TABLE (key TEXT PRIMARY KEY, value TEXT)",
    )

    /** Creates what is missing. Tables that are there stay as they are. */
    fun init(db: SqlDb, m: MiniAppManifest): Unit = db.tx {
        internalTables().forEach { db.exec(it) }
        val there = db.query("SELECT name FROM sqlite_master WHERE type = 'table'").rows.mapTo(HashSet()) { it.first() }
        for ((name, t) in m.tables) if (name !in there) db.exec(createTable(name, t))
        db.exec("INSERT OR IGNORE INTO $META_TABLE (key, value) VALUES ('schema_version', '1')")
    }
}

/** The columns [table] really has with their types, empty when there is no such table. */
internal fun SqlDb.columnTypes(table: String): Map<String, String> {
    val info = query("PRAGMA table_info(${SchemaSql.quote(table)})")
    val name = info.columns.indexOf("name")
    val type = info.columns.indexOf("type")
    return info.rows.associate { it[name] as String to it[type] as String }
}
