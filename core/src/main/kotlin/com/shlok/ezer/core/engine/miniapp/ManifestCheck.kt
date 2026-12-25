package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionDecl
import com.shlok.ezer.core.miniapp.ActionKind
import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ComponentLib
import com.shlok.ezer.core.miniapp.FeedDecl
import com.shlok.ezer.core.miniapp.KNOWN_USES
import com.shlok.ezer.core.miniapp.MiniAppManifest
import kotlinx.serialization.json.JsonPrimitive
import java.time.ZoneOffset

/** Validates mini app manifests against schema, action, feed, and file constraints. */
object ManifestCheck {
    val ID = Regex("^[a-z][a-z0-9_]{0,39}$")
    val KIND_USES: Map<ActionKind, String> = mapOf(
        ActionKind.ai to "ai",
        ActionKind.ask_ezer to "task",
        ActionKind.script to "script",
    )
    private val FILTER_OPS = setOf("=", "!=", "<", "<=", ">", ">=", "like")
    private val TIME_HH_MM = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")
    private val NAMED_GROUP = Regex("\\(\\?<([a-zA-Z][a-zA-Z0-9]*)>")
    private val WRITE_KINDS = setOf(ActionKind.insert, ActionKind.update, ActionKind.delete)

    fun issues(m: MiniAppManifest, files: Set<String>): List<String> {
        val out = mutableListOf<String>()
        if (m.schema != 1) out += "schema must be 1"
        if (m.lib != ComponentLib.VERSION) out += "lib must be ${ComponentLib.VERSION}"
        if (m.name.isBlank()) out += "name must not be blank"
        m.uses.forEach { if (it !in KNOWN_USES) out += "unknown use \"$it\"" }
        if (m.ui !in files) out += "ui file \"${m.ui}\" is missing"

        m.tables.forEach { (tableName, table) ->
            if (!ID.matches(tableName)) out += "bad table name \"$tableName\""
            if (table.columns.isEmpty()) out += "table \"$tableName\" has no columns"
            table.columns.forEach { (colName, col) ->
                if (!ID.matches(colName)) out += "table \"$tableName\": bad column name \"$colName\""
                if (col.type == ColType.ref) {
                    val target = col.ref
                    if (target == null || target !in m.tables) {
                        out += "table \"$tableName\", column \"$colName\": ref \"$target\" does not exist"
                    }
                }
                if (col.type == ColType.enum) {
                    if (col.values.isEmpty()) {
                        out += "table \"$tableName\", column \"$colName\": enum needs values"
                    } else if (col.default != null) {
                        val def = col.default
                        if (def !is JsonPrimitive || !def.isString || def.content !in col.values) {
                            out += "table \"$tableName\", column \"$colName\": default must be one of ${col.values}"
                        }
                    }
                }
            }
        }

        m.actions.forEach { (actionName, action) ->
            checkAction(m, actionName, action, files, out)
        }

        val seenFeeds = mutableSetOf<String>()
        m.feeds.forEach { feed ->
            if (!seenFeeds.add(feed.id)) out += "duplicate feed id \"${feed.id}\""
            checkFeed(m, feed, out)
        }
        return out
    }

    private fun checkAction(
        m: MiniAppManifest,
        name: String,
        a: ActionDecl,
        files: Set<String>,
        out: MutableList<String>,
    ) {
        if (!ID.matches(name)) out += "bad action name \"$name\""
        KIND_USES[a.kind]?.let { use ->
            if (use !in m.uses) out += "action \"$name\" (${a.kind}) requires uses \"$use\""
        }
        a.limit?.let { if (it !in 1..1000) out += "action \"$name\": limit must be 1..1000" }

        when (a.kind) {
            ActionKind.insert, ActionKind.update, ActionKind.delete, ActionKind.query, ActionKind.aggregate -> {
                val tName = a.table
                val table = tName?.let { m.tables[it] }
                if (table == null) {
                    out += "action \"$name\": missing table \"$tName\""
                    return
                }
                if (a.kind == ActionKind.insert && a.params != null) {
                    table.columns.forEach { (colName, col) ->
                        if (col.required && col.default == null && colName !in a.params!!) {
                            out += "action \"$name\": required column \"$colName\" missing from params"
                        }
                    }
                }
                if (a.kind == ActionKind.aggregate) {
                    val hasOutput = a.groupBy.isNotEmpty() || a.count ||
                        a.sum.isNotEmpty() || a.avg.isNotEmpty() || a.min.isNotEmpty() || a.max.isNotEmpty()
                    if (!hasOutput) {
                        out += "action \"$name\": aggregate has nothing to compute"
                    }
                }
                a.filters.forEach { (param, expr) ->
                    val parts = expr.trim().split(Regex("\\s+"))
                    val op = parts.getOrNull(1)?.lowercase()
                    if (parts.size != 2 || op !in FILTER_OPS) {
                        out += "action \"$name\": filter \"$param\" has bad expression \"$expr\""
                    }
                }
                a.orderBy?.let { ob ->
                    val parts = ob.trim().split(Regex("\\s+"))
                    val dir = parts.getOrNull(1)?.lowercase()
                    if (parts.size !in 1..2 || (dir != null && dir != "asc" && dir != "desc")) {
                        out += "action \"$name\": bad orderBy \"$ob\""
                    }
                }
            }
            ActionKind.ask_ezer -> {
                val goal = a.goal
                if (goal.isNullOrBlank()) {
                    out += "action \"$name\": ask_ezer needs a goal"
                } else {
                    val declared = a.params?.toSet() ?: emptySet()
                    templateParams(goal).forEach { p ->
                        if (p !in declared) out += "action \"$name\": placeholder {{$p}} not in params"
                    }
                }
            }
            ActionKind.ai -> {
                val prompt = a.prompt
                if (prompt.isNullOrBlank()) {
                    out += "action \"$name\": ai needs a prompt"
                } else {
                    val declared = a.params?.toSet() ?: emptySet()
                    templateParams(prompt).forEach { p ->
                        if (p !in declared) out += "action \"$name\": placeholder {{$p}} not in params"
                    }
                }
                a.then?.let { checkWriteRef(m, name, "then", it, out) }
            }
            ActionKind.script -> {
                val f = a.file
                if (f.isNullOrBlank() || f !in files) {
                    out += "action \"$name\": script file \"$f\" is missing"
                }
                a.writes.forEach { checkWriteRef(m, name, "writes", it, out) }
            }
        }
    }

    private fun checkWriteRef(m: MiniAppManifest, owner: String, field: String, target: String, out: MutableList<String>) {
        val decl = m.actions[target]
        if (decl == null || decl.kind !in WRITE_KINDS) {
            out += "action \"$owner\": $field \"$target\" must name a write action"
        }
    }

    private fun checkFeed(m: MiniAppManifest, feed: FeedDecl, out: MutableList<String>) {
        if (!ID.matches(feed.id)) out += "bad feed id \"${feed.id}\""
        val kinds = listOfNotNull(feed.on.schedule, feed.on.webCheck, feed.on.notification)
        if (kinds.size != 1) {
            out += "feed \"${feed.id}\": must specify exactly one of schedule, webCheck, notification"
            return
        }
        val thenAction = m.actions[feed.then]
        if (thenAction == null || thenAction.kind !in WRITE_KINDS) {
            out += "feed \"${feed.id}\": then \"${feed.then}\" must name a write action"
        }

        feed.on.schedule?.let { s ->
            val hasEvery = s.everyMinutes != null
            val hasDaily = s.dailyAt.isNotEmpty()
            if (!hasEvery && !hasDaily) out += "feed \"${feed.id}\": schedule needs everyMinutes or dailyAt"
            s.everyMinutes?.let { if (it < 15) out += "feed \"${feed.id}\": everyMinutes must be >= 15" }
            s.dailyAt.forEach { t ->
                if (!TIME_HH_MM.matches(t)) out += "feed \"${feed.id}\": bad dailyAt \"$t\""
            }
            s.weekdays.forEach { d ->
                if (d !in 1..7) out += "feed \"${feed.id}\": weekday $d must be 1..7"
            }
            if (feed.goal.isNullOrBlank()) out += "feed \"${feed.id}\": needs a goal"
        }

        feed.on.webCheck?.let { w ->
            if (w.everyMinutes < 15) out += "feed \"${feed.id}\": webCheck everyMinutes must be >= 15"
            if (feed.goal.isNullOrBlank()) out += "feed \"${feed.id}\": needs a goal"
        }

        val notice = feed.on.notification
        val capturedGroups = if (notice != null) {
            val compiled = runCatching { Regex(notice.match) }.getOrNull()
            if (compiled == null) {
                out += "feed \"${feed.id}\": invalid notification regex"
                emptySet()
            } else {
                NAMED_GROUP.findAll(notice.match).map { it.groupValues[1] }.toSet()
            }
        } else {
            emptySet()
        }

        if (notice != null && feed.ai && "ai" !in m.uses) {
            out += "feed \"${feed.id}\": ai requires uses \"ai\""
        }

        val table = thenAction?.table?.let { m.tables[it] }
        feed.fill.forEach { (k, v) ->
            if (k in SchemaSql.INTERNAL_COLUMNS) {
                if (!(k == "_id" && (thenAction?.kind == ActionKind.update || thenAction?.kind == ActionKind.delete))) {
                    out += "feed \"${feed.id}\": fill cannot set internal column \"$k\""
                }
                return@forEach
            }
            val col = table?.columns?.get(k) ?: return@forEach
            val isTemplate = v is JsonPrimitive && v.isString && templateParams(v.content).isNotEmpty()
            if (!isTemplate && k !in capturedGroups && !(notice != null && feed.ai)) {
                runCatching { Values.toDb(k, col, v, 0L, ZoneOffset.UTC) }.onFailure { e ->
                    out += "feed \"${feed.id}\": fill \"$k\": ${e.message}"
                }
            }
        }

        if (notice != null && thenAction != null) {
            if ((thenAction.kind == ActionKind.update || thenAction.kind == ActionKind.delete) && "_id" !in feed.fill) {
                out += "feed \"${feed.id}\": ${thenAction.kind} feed requires _id in fill"
            }
            if (table != null && thenAction.kind == ActionKind.insert) {
                val allowed = thenAction.params?.toSet() ?: table.columns.keys
                table.columns.forEach { (colName, col) ->
                    if (colName in allowed && col.required && col.default == null &&
                        colName !in feed.fill && colName !in capturedGroups && !feed.ai
                    ) {
                        out += "feed \"${feed.id}\": required param \"$colName\" missing"
                    }
                }
            }
        }
    }
}
