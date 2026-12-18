package com.shlok.ezer.core.miniapp

object SchemaSql {
    
    private const val INTERNAL_COLUMNS =
        "_id INTEGER PRIMARY KEY AUTOINCREMENT, _created INTEGER, _updated INTEGER, _source TEXT"

    
    fun sqlType(type: ColType): String = when (type) {
        ColType.text, ColType.date, ColType.enum, ColType.json, ColType.file -> "TEXT"
        ColType.number -> "REAL"
        ColType.money, ColType.bool, ColType.time, ColType.ref -> "INTEGER"
    }

    fun quote(name: String): String = "\"" + name.replace("\"", "\"\"") + "\""

    
    fun createTable(name: String, t: TableDecl): String {
        val cols = t.columns.entries.joinToString("") { (col, decl) -> ", ${quote(col)} ${sqlType(decl.type)}" }
        return "CREATE TABLE ${quote(name)} ($INTERNAL_COLUMNS$cols)"
    }

    
    fun internalTables(): List<String> = listOf(
        "CREATE TABLE IF NOT EXISTS _ezer_log (batch INTEGER, seq INTEGER, at INTEGER, action TEXT, source TEXT, " +
            "tbl TEXT, row INTEGER, op TEXT, old TEXT, new TEXT, PRIMARY KEY(batch, seq))",
        "CREATE TABLE IF NOT EXISTS _ezer_meta (key TEXT PRIMARY KEY, value TEXT)",
    )

    
    fun init(db: SqlDb, m: MiniAppManifest) = db.tx {
        internalTables().forEach { db.exec(it) }
        val existing = db.query("SELECT name FROM sqlite_master WHERE type = 'table'").rows.map { it.single() as String }.toSet()
        m.tables.filterKeys { it !in existing }.forEach { (name, t) -> db.exec(createTable(name, t)) }
        db.exec("INSERT OR IGNORE INTO _ezer_meta (key, value) VALUES ('schema_version', '1')")
    }
}
