package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionDecl
import com.shlok.ezer.core.miniapp.ActionKind
import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import com.shlok.ezer.core.miniapp.ComponentLib
import com.shlok.ezer.core.miniapp.FeedDecl
import com.shlok.ezer.core.miniapp.KNOWN_USES
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.ScheduleOn
import com.shlok.ezer.core.miniapp.TableDecl
import com.shlok.ezer.core.miniapp.templateParams
import java.time.ZoneOffset
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/** Everything that is wrong with the description of a mini app, so that the model can repair it before the app is saved. Each line starts with the place in the file. */
object ManifestCheck {
    private const val SCHEMA = 1
    private const val SHORTEST_INTERVAL_MIN = 15
    private const val MOST_ROWS = 1000
    private const val OPERATORS = "= != < <= > >= like"
    private val NAME = Regex("[a-z][a-z0-9_]{0,39}")
    private val CLOCK = Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]")
    private val GAP = Regex("\\s+")
    private val WRITES = setOf(ActionKind.insert, ActionKind.update, ActionKind.delete)
    private val ON_A_TABLE = WRITES + ActionKind.query + ActionKind.aggregate

    /** What an app has to declare before it may have actions of a kind. */
    internal val KIND_USES: Map<ActionKind, String> = mapOf(ActionKind.ai to "ai", ActionKind.ask_ezer to "task", ActionKind.script to "script")

    fun issues(m: MiniAppManifest, files: Set<String>): List<String> = Check(m, files).run()

    private class Check(private val m: MiniAppManifest, private val files: Set<String>) {
        private val found = ArrayList<String>()

        private fun wrong(at: String, what: String) { found += "$at: $what" }

        fun run(): List<String> {
            if (m.schema != SCHEMA) wrong("schema", "unsupported ${m.schema}")
            if (m.name.isBlank()) wrong("name", "empty")
            if (m.lib != ComponentLib.VERSION) wrong("lib", "unsupported ${m.lib}")
            for (use in m.uses - KNOWN_USES) wrong("uses", "unknown \"$use\"")
            if (m.ui !in files) wrong("ui", "missing ${m.ui}")
            for ((name, t) in m.tables) table("tables.$name", name, t)
            for ((name, a) in m.actions) action("actions.$name", name, a)
            val seen = HashSet<String>()
            for (f in m.feeds) {
                feed("feeds.${f.id}", f)
                if (!seen.add(f.id)) wrong("feeds.${f.id}.id", "duplicate")
            }
            return found
        }

        private fun table(at: String, name: String, t: TableDecl) {
            if (!NAME.matches(name)) wrong(at, "bad name")
            if (t.columns.isEmpty()) wrong("$at.columns", "no columns")
            for ((name, c) in t.columns) column("$at.columns.$name", name, c)
        }

        private fun column(at: String, name: String, c: ColumnDecl) {
            if (!NAME.matches(name)) wrong(at, "bad name")
            when (c.type) {
                ColType.ref -> if (c.ref == null) wrong("$at.ref", "required for ref") else if (c.ref !in m.tables) wrong("$at.ref", "no table \"${c.ref}\"")
                ColType.enum -> if (c.values.isEmpty()) wrong("$at.values", "enum needs values")
                    else if (c.default != null && (c.default as? JsonPrimitive)?.takeIf { it.isString }?.content !in c.values) wrong("$at.default", "not one of values")
                else -> Unit
            }
        }

        private fun tableOf(a: ActionDecl): TableDecl? = m.tables[a.table]

        private fun action(at: String, name: String, a: ActionDecl) {
            if (!NAME.matches(name)) wrong(at, "bad name")
            KIND_USES[a.kind]?.let { if (it !in m.uses) wrong("$at.kind", "needs uses \"$it\"") }
            if (a.kind in ON_A_TABLE) {
                val t = tableOf(a)
                if (a.table == null) wrong("$at.table", "required for ${a.kind}")
                else if (t == null) wrong("$at.table", "no table \"${a.table}\"")
                else columnsOf(at, a, t.columns.keys + SchemaSql.INTERNAL_COLUMNS)
            }
            val given = a.params
            if (a.kind == ActionKind.insert && given != null) for ((column, c) in tableOf(a)?.columns.orEmpty()) {
                if (c.required && c.default == null && column !in given) wrong("$at.params", "required column \"$column\" has no default and is not a param")
            }
            if (a.kind == ActionKind.aggregate && !a.count && listOf(a.groupBy, a.sum, a.avg, a.min, a.max).all { it.isEmpty() }) wrong(at, "aggregate needs count, groupBy, sum, avg, min or max")
            if (a.limit != null && a.limit !in 1..MOST_ROWS) wrong("$at.limit", "must be 1..$MOST_ROWS")
            if (a.kind == ActionKind.ask_ezer) text("$at.goal", name, a, a.goal)
            if (a.kind == ActionKind.ai) text("$at.prompt", name, a, a.prompt)
            a.then?.let { notAWrite(it) }?.let { wrong("$at.then", it) }
            if (a.kind == ActionKind.script) if (a.file == null) wrong("$at.file", "required for script") else if (a.file !in files) wrong("$at.file", "missing ${a.file}")
            for (target in a.writes) if (notAWrite(target) != null) wrong("$at.writes", "\"$target\" is not a write action")
        }

        /** A text for Ezer or the model, with the params it names. */
        private fun text(at: String, name: String, a: ActionDecl, words: String?) {
            if (words.isNullOrBlank()) wrong(at, "required for ${a.kind}")
            for (param in templateParams(words.orEmpty())) if (param !in a.params.orEmpty()) wrong(at, "placeholder {{$param}} is not a declared param of $name")
        }

        private fun columnsOf(at: String, a: ActionDecl, known: Set<String>) {
            fun named(field: String, columns: List<String>) { for (c in columns) if (c !in known) wrong("$at.$field", "no column \"$c\"") }
            named("params", a.params.orEmpty())
            for ((param, filter) in a.filters) {
                val parts = filter.trim().split(GAP)
                if (parts.size != 2 || parts[1].lowercase() !in OPERATORS.split(' ')) wrong("$at.filters.$param", "expected \"<column> <op>\" with op one of $OPERATORS")
                else named("filters.$param", parts.take(1))
            }
            a.orderBy?.let { order ->
                val parts = order.trim().split(GAP)
                if (parts.size > 2 || parts.size == 2 && parts[1].lowercase() !in setOf("asc", "desc")) wrong("$at.orderBy", "expected \"<column> [asc|desc]\"")
                else named("orderBy", parts.take(1))
            }
            named("groupBy", a.groupBy); named("sum", a.sum); named("avg", a.avg); named("min", a.min); named("max", a.max)
        }

        private fun notAWrite(action: String): String? = m.actions[action].let { if (it == null) "no action \"$action\"" else if (it.kind !in WRITES) "not a write action" else null }

        private fun feed(at: String, f: FeedDecl) {
            if (!NAME.matches(f.id)) wrong("$at.id", "bad name")
            val (schedule, web, notice) = f.on
            if (listOfNotNull(schedule, web, notice).size != 1) wrong("$at.on", "needs exactly one of schedule, webCheck, notification")
            if (schedule != null) times("$at.on.schedule", schedule)
            if (web != null && web.everyMinutes < SHORTEST_INTERVAL_MIN) wrong("$at.on.webCheck.everyMinutes", "must be at least $SHORTEST_INTERVAL_MIN")
            if (notice != null && runCatching { Regex(notice.match) }.isFailure) wrong("$at.on.notification.match", "bad regex")
            for (kind in listOfNotNull("schedule".takeIf { schedule != null }, "webCheck".takeIf { web != null })) if (f.goal.isNullOrBlank()) wrong("$at.goal", "required for $kind")
            val issue = notAWrite(f.then)
            if (issue != null) wrong("$at.then", issue) else values("$at.fill", f, m.actions.getValue(f.then))
            if (f.ai && "ai" !in m.uses) wrong("$at.ai", "needs uses \"ai\"")
        }

        private fun times(at: String, s: ScheduleOn) {
            if (s.everyMinutes == null && s.dailyAt.isEmpty()) wrong(at, "needs everyMinutes or dailyAt")
            if (s.everyMinutes != null && s.everyMinutes < SHORTEST_INTERVAL_MIN) wrong("$at.everyMinutes", "must be at least $SHORTEST_INTERVAL_MIN")
            for (clock in s.dailyAt) if (!CLOCK.matches(clock)) wrong("$at.dailyAt", "\"$clock\" is not HH:mm")
            for (day in s.weekdays) if (day !in 1..7) wrong("$at.weekdays", "$day is not 1..7")
        }

        /** What a feed writes: the fixed values have to fit, and for a notification each needed one has to come from somewhere. */
        private fun values(at: String, f: FeedDecl, then: ActionDecl) {
            val captured = f.on.notification?.let { Feeds.groupNames(it.match).toSet() }
            val accepted = Feeds.acceptedColumns(then, m).toSet()
            tableOf(then)?.let { t ->
                for ((key, value) in f.fill) {
                    val leftToModel = f.ai && key in accepted && !Feeds.present(value)
                    val issue = notFilled(f.then, then, t, key) ?: if (captured == null || key in captured || leftToModel) null else notFitting(t, key, value)
                    issue?.let { wrong(at, it) }
                }
            }
            if (captured != null) for (param in Feeds.requiredParams(then, m)) {
                val fromNotice = param in accepted && (param in captured || f.ai)
                if (param in f.fill || fromNotice || param !in accepted && then.kind == ActionKind.insert) continue
                wrong(at, if (param == ROW) "${then.kind} action \"${f.then}\" needs \"$ROW\" in fill: a notification can only ${then.kind} one fixed row; to record each notification, use an insert action"
                    else "required param \"$param\" of ${f.then} has no source: put it in fill, capture it with a named group (?<$param>…) in match, or set \"ai\": true")
            }
        }

        private fun notFilled(name: String, then: ActionDecl, t: TableDecl, key: String): String? = when {
            key == ROW && then.kind != ActionKind.insert -> null
            key in SchemaSql.INTERNAL_COLUMNS -> "\"$key\" is filled in automatically"
            key !in t.columns -> "no column \"$key\""
            then.kind == ActionKind.delete || key !in (then.params ?: t.columns.keys) -> "\"$key\" is not a param of $name"
            else -> null
        }

        private fun notFitting(t: TableDecl, key: String, value: JsonElement): String? =
            if (key == ROW) "$ROW: expected an integer row id".takeIf { (value as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull() == null }
            else Values.toDb(key, t.columns.getValue(key), value, 0L, ZoneOffset.UTC).exceptionOrNull()?.message
    }

    private const val ROW = "_id"
}
