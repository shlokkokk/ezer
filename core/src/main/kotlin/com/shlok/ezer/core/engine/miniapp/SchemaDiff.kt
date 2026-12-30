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

/** Brings the database of a mini app to a new version of it, and knows beforehand which data would be lost. */
object SchemaDiff {
    /** No table of an app can have this name, as those start with a letter. */
    private const val REBUILT = "_ezer_rebuilt"

    fun plan(old: MiniAppManifest, new: MiniAppManifest, renames: List<Rename>, db: SqlDb): SchemaPlan {
        val renamed = renames.filter { it.from != it.to }.groupBy { it.table }
        for ((table, list) in renamed) check(old, new, table, list)
        val steps = ArrayList<SchemaStep>()
        val lost = ArrayList<Destructive>()
        for ((name, table) in new.tables) {
            val before = old.tables[name]
            val there = db.columnTypes(name).keys
            if (before != null) Columns(name, before, table, renamed[name].orEmpty(), there, db).plan(steps, lost)
            else steps += if (there.isEmpty()) SchemaStep.AddTable(name, table) else SchemaStep.Rebuild(name, table, emptyMap(), emptyList())
        }
        for (name in old.tables.keys - new.tables.keys) {
            steps += SchemaStep.DropTable(name)
            lost += Destructive(name, db.count(name, "1"))
        }
        return SchemaPlan(steps, lost)
    }

    private fun check(old: MiniAppManifest, new: MiniAppManifest, table: String, renames: List<Rename>) {
        val before = requireNotNull(old.tables[table]) { "rename: no table \"$table\" in the old manifest" }.columns
        val after = requireNotNull(new.tables[table]) { "rename: no table \"$table\" in the new manifest" }.columns
        for (r in renames) {
            require(r.from in before) { "rename $table.${r.from}: no such column in the old manifest" }
            require(r.to in after) { "rename $table.${r.to}: no such column in the new manifest" }
        }
        require(renames.distinctBy { it.from }.size == renames.size) { "rename $table: a column is renamed twice" }
        require(renames.distinctBy { it.to }.size == renames.size) { "rename $table: two columns renamed to the same name" }
    }

    /** The columns of one table. [there] is what the database really has: an older version can have left some behind. */
    private class Columns(private val table: String, before: TableDecl, private val after: TableDecl, renames: List<Rename>, private val there: Set<String>, private val db: SqlDb) {
        private val old = before.columns
        private val to = renames.associate { it.from to it.to }
        private val from = renames.associate { it.to to it.from }

        fun plan(steps: MutableList<SchemaStep>, lost: MutableList<Destructive>) {
            val sources = after.columns.keys.associateWith { from[it] ?: it.takeIf { name -> name in old && name !in to } }
            val changes = sources.mapNotNull { (name, source) -> source?.let { lostBy(name, it, old.getValue(it), after.columns.getValue(name)) } }
            val dropped = (old.keys - sources.values.filterNotNull().toSet()) + there.filter { it !in old && it in from }
            lost += changes + dropped.map { Destructive("$table.$it", filled(it)) }
            val added = sources.filterValues { it == null }.keys
            val typed = sources.any { (name, source) -> source != null && old.getValue(source).type != after.columns.getValue(name).type }
            if (to.isNotEmpty() || dropped.isNotEmpty() || typed || added.any { it in there }) steps += SchemaStep.Rebuild(table, after, to, dropped.toList())
            else for (name in added) steps += SchemaStep.AddColumn(table, name, after.columns.getValue(name))
        }

        private fun lostBy(name: String, source: String, was: ColumnDecl, now: ColumnDecl): Destructive? {
            if (was.type != now.type) return Destructive("$table.$name type ${was.type}→${now.type}", filled(source))
            val removed = if (now.type == ColType.enum) was.values - now.values.toSet() else emptyList()
            if (removed.isEmpty()) return null
            return Destructive("$table.$name values " + removed.joinToString(" ") { "-$it" }, db.count(table, "${SchemaSql.quote(source)} IN (${removed.joinToString(", ") { "?" }})", removed))
        }

        private fun filled(column: String) = db.count(table, "${SchemaSql.quote(column)} IS NOT NULL")
    }

    private fun SqlDb.count(table: String, where: String, args: List<Any?> = emptyList()): Int = (query("SELECT count(*) FROM ${SchemaSql.quote(table)} WHERE $where", args).rows.single().single() as Long).toInt()

    fun apply(db: SqlDb, plan: SchemaPlan, zone: ZoneId = ZoneId.systemDefault()) {
        if (plan.steps.isEmpty()) return
        db.tx {
            for (step in plan.steps) when (step) {
                is SchemaStep.AddTable -> db.exec(SchemaSql.createTable(step.name, step.decl))
                is SchemaStep.AddColumn -> {
                    val table = SchemaSql.quote(step.table)
                    db.exec("ALTER TABLE $table ADD COLUMN ${SchemaSql.quote(step.column)} ${SchemaSql.sqlType(step.decl.type)}")
                    forOldRows(step.decl, zone)?.let { db.exec("UPDATE $table SET ${SchemaSql.quote(step.column)} = ?", listOf(it)) }
                }
                is SchemaStep.DropTable -> {
                    ChangeLog(db).tableDropped(step.name)
                    db.exec("DROP TABLE ${SchemaSql.quote(step.name)}")
                }
                is SchemaStep.Rebuild -> rebuild(db, step, zone)
            }
            db.exec("UPDATE ${SchemaSql.META_TABLE} SET value = CAST(CAST(value AS INTEGER) + 1 AS TEXT) WHERE key = 'schema_version'")
        }
    }

    /** What rows that are there already get in a new column. Not "now" or "today", which would be a lie about them. */
    private fun forOldRows(c: ColumnDecl, zone: ZoneId): Any? = if (c.default == null || Values.defaultDependsOnNow(c, zone)) null else Values.defaultOf(c, 0L, zone)

    /** A new table takes over the rows, as SQLite cannot change a column. Columns nobody declares any more stay, for the way back. */
    private fun rebuild(db: SqlDb, step: SchemaStep.Rebuild, zone: ZoneId) {
        val there = db.columnTypes(step.table)
        val from = step.renames.entries.associate { (from, to) -> to to from }
        val columns = LinkedHashMap<String, String>()
        val args = ArrayList<Any?>()
        SchemaSql.INTERNAL_COLUMNS.associateWithTo(columns) { SchemaSql.quote(it) }
        val used = HashSet<String>()
        for ((name, c) in step.decl.columns) {
            val source = from[name] ?: name.takeIf { it in there && it !in step.renames }
            val type = SchemaSql.sqlType(c.type)
            columns[name] = when {
                source == null -> "?".also { args += forOldRows(c, zone) }
                there[source].equals(type, ignoreCase = true) -> SchemaSql.quote(source)
                else -> "CAST(${SchemaSql.quote(source)} AS $type)"
            }
            if (source != null) used += source
        }
        db.exec(SchemaSql.createTable(REBUILT, step.decl))
        for ((name, type) in there) if (name !in columns && name !in used && name !in step.dropped) {
            db.exec("ALTER TABLE $REBUILT ADD COLUMN ${SchemaSql.quote(name)} $type")
            columns[name] = SchemaSql.quote(name)
        }
        val table = SchemaSql.quote(step.table)
        db.exec("INSERT INTO $REBUILT (${columns.keys.joinToString(", ") { SchemaSql.quote(it) }}) SELECT ${columns.values.joinToString(", ")} FROM $table", args)
        // The next number comes along, so that a deleted row never gives its number to a new one.
        val next = db.query("SELECT seq FROM sqlite_sequence WHERE name = ?", listOf(step.table)).rows.firstOrNull()?.single()
        db.exec("DROP TABLE $table")
        db.exec("ALTER TABLE $REBUILT RENAME TO $table")
        if (next != null) {
            db.exec("DELETE FROM sqlite_sequence WHERE name = ?", listOf(step.table))
            db.exec("INSERT INTO sqlite_sequence (name, seq) VALUES (?, ?)", listOf(step.table, next))
        }
    }
}
