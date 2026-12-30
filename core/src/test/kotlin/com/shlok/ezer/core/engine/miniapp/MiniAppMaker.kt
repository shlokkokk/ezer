package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionDecl
import com.shlok.ezer.core.miniapp.ActionKind
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import com.shlok.ezer.core.miniapp.FeedDecl
import com.shlok.ezer.core.miniapp.FeedOn
import com.shlok.ezer.core.miniapp.FileChange
import com.shlok.ezer.core.miniapp.FileEdit
import com.shlok.ezer.core.miniapp.MiniAppJson
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.NotificationOn
import com.shlok.ezer.core.miniapp.SaveRequest
import com.shlok.ezer.core.miniapp.ScheduleOn
import com.shlok.ezer.core.miniapp.TableDecl
import com.shlok.ezer.core.miniapp.WebCheckOn
import kotlin.random.Random
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** Makes up mini apps and what happens to them, the good and the bad. */
internal class MiniAppMaker(val r: Random) {
    fun chance(percent: Int) = r.nextInt(100) < percent

    private fun <T> pick(vararg of: T): T = of[r.nextInt(of.size)]

    private companion object {
        val NAMES = listOf("add", "edit", "del", "look", "sum", "x6", "x7", "x8", "x9")
        val KINDS = listOf(ActionKind.insert, ActionKind.update, ActionKind.delete, ActionKind.query, ActionKind.aggregate, ActionKind.ask_ezer, ActionKind.ai, ActionKind.script, ActionKind.insert)
    }

    private val columns = listOf("a", "b", "name", "at", "paid", "note")
    private val tables = listOf("t", "log", "u1")

    fun word(): String = pick("milk", "a|b", "", "  x ", "It's", "\"q\"", "ü😀", "two\nlines", "today", "now", "low", "high", "1", "0", "12.5", "-3", "true", "2026-02-30", "x/y.png", "../x", "a..b", "{\"a\": [1,2]}")

    fun value(): JsonElement = when (r.nextInt(14)) {
        0 -> JsonNull
        1 -> JsonPrimitive(r.nextBoolean())
        2 -> JsonPrimitive(r.nextInt(-3, 6))
        3 -> JsonPrimitive(r.nextLong())
        4 -> JsonPrimitive(r.nextInt(-100_000, 100_000) / 1000.0)
        5 -> JsonPrimitive(pick("99999999999999999999", "0.005", "1.005", "-0.005", "1e3", "1E-9", "92233720368547758.07", "NaN", "1.", ".5", "+7", " 8 ", "0x10"))
        6 -> JsonPrimitive(pick("2026-11-30", "2026-11-30T12:00", "2026-11-30 9:05", "2026-11-30T09:05:01.5", "2026-11-30T10:00Z", "2026-11-30T23:00+05:30", "2026-03-08T02:30", "24:00", "2026-1-1", "9999-12-31", "today", "now"))
        7 -> JsonArray(listOf(JsonPrimitive(1), JsonPrimitive("x")))
        8 -> JsonObject(mapOf("k" to JsonPrimitive(word())))
        else -> JsonPrimitive(word())
    }

    fun fitting(c: ColumnDecl): JsonElement = when (c.type) {
        ColType.text -> JsonPrimitive(word())
        ColType.number -> JsonPrimitive(r.nextInt(-50, 50) / 4.0)
        ColType.money -> JsonPrimitive(r.nextInt(-9999, 99999) / 100.0)
        ColType.bool -> JsonPrimitive(r.nextBoolean())
        ColType.time -> if (chance(50)) JsonPrimitive("now") else JsonPrimitive(1_800_000_000_000 + r.nextLong(200_000_000))
        ColType.date -> pick(JsonPrimitive("today"), JsonPrimitive("2027-01-0${r.nextInt(1, 9)}"))
        ColType.enum -> JsonPrimitive(c.values.randomOrNull(r) ?: "x")
        ColType.ref -> JsonPrimitive(r.nextInt(1, 6))
        ColType.json -> value()
        ColType.file -> JsonPrimitive("img/${r.nextInt(5)}.png")
    }

    private fun column(all: Collection<String>): ColumnDecl {
        val c = ColumnDecl(ColType.entries.random(r), required = chance(25), values = listOf("low", "mid", "high").filter { chance(80) }.ifEmpty { listOf("low") }, ref = all.random(r))
        val fit = c.copy(values = if (c.type == ColType.enum) c.values else emptyList(), ref = if (c.type == ColType.ref) c.ref else null)
        return if (chance(25)) fit.copy(default = if (chance(92)) fitting(fit) else value()) else fit
    }

    private fun table(all: Collection<String>) = TableDecl(columns.shuffled(r).take(r.nextInt(1, 5)).associateWith { column(all) })

    private fun action(m: MiniAppManifest, name: String): ActionDecl {
        val (table, t) = m.tables.entries.random(r)
        val names = t.columns.keys.toList()
        fun some(percent: Int) = names.filter { chance(percent) }
        return when (val kind = if (chance(85)) KINDS[NAMES.indexOf(name)] else ActionKind.entries.random(r)) {
            ActionKind.insert -> ActionDecl("Do", kind, table, params = if (chance(70)) null else names.filter { chance(60) || t.columns.getValue(it).let { c -> c.required && c.default == null } })
            ActionKind.update -> ActionDecl("Do", kind, table, params = if (chance(70)) null else some(70))
            ActionKind.delete -> ActionDecl("Do", kind, table)
            ActionKind.query -> ActionDecl("Do", kind, table, filters = filters(names), orderBy = order(names), limit = pick(null, 1, 3, 500))
            ActionKind.aggregate -> ActionDecl("Do", kind, table, filters = filters(names), orderBy = order(names), groupBy = some(25), count = true, sum = some(30), avg = some(20), min = some(20), max = some(20), limit = pick(null, null, 2))
            ActionKind.ask_ezer -> ActionDecl("Ask", kind, params = listOf("what"), goal = pick("find {{what}} now", "check {{ what }} and {{what}}", "no blanks"))
            ActionKind.ai -> ActionDecl("Think", kind, params = listOf("what"), prompt = "about {{what}}", then = m.actions.filterValues { it.kind == ActionKind.insert }.keys.randomOrNull(r))
            ActionKind.script -> ActionDecl("Run", kind, params = listOf("what"), file = "scripts/run.sh", inputs = if (chance(50)) mapOf("rows" to "SELECT * FROM \"$table\"") else emptyMap(), writes = m.actions.filterValues { it.kind == ActionKind.insert || it.kind == ActionKind.delete }.keys.toList())
        }.let { if (name == "x9") it.copy(title = "") else it }
    }

    private fun filters(names: List<String>) = names.filter { chance(40) }.associate { pick("p_$it", it) to "$it ${pick("=", "!=", "<", "<=", ">", ">=", "like")}" }

    private fun order(names: List<String>): String? = if (chance(50)) null else "${(names + "_created").random(r)}${pick("", " asc", " desc")}"

    fun manifest(): MiniAppManifest = finish(MiniAppManifest(name = pick("List", "Trips", "list ", "My 2nd app!", "买菜", "A"), description = pick("", "What to buy"), forEzer = pick("", "Add with add_item")).let { m ->
        val names = tables.shuffled(r).take(r.nextInt(1, 4))
        m.copy(tables = names.associateWith { table(names) })
    })

    /** Actions and feeds that go with the tables. */
    private fun finish(m: MiniAppManifest): MiniAppManifest {
        var out = m.copy(uses = setOf("ai", "task", "script", "net").filterTo(LinkedHashSet()) { chance(95) }, actions = emptyMap(), feeds = emptyList())
        for (name in NAMES.take(r.nextInt(3, 10))) out = out.copy(actions = out.actions + (name to action(out, name)))
        val writes = out.actions.filterValues { it.kind == ActionKind.insert || it.kind == ActionKind.update || it.kind == ActionKind.delete }.keys
        val feeds = List(r.nextInt(0, 3)) { i ->
            val then = writes.randomOrNull(r) ?: "add"
            val names = out.actions[then]?.let { a -> out.tables[a.table]?.columns?.keys }.orEmpty()
            val on = when (r.nextInt(4)) {
                0 -> FeedOn(schedule = ScheduleOn(pick(null, 15, 60), if (chance(50)) listOf("08:00", "7:30", "20:15").filter { chance(70) } else emptyList(), listOf(1, 5).filter { chance(50) }))
                1 -> FeedOn(webCheck = WebCheckOn("price below 5", pick(15, 60)))
                else -> FeedOn(notification = NotificationOn(listOf("com.a", "com.b").filter { chance(60) }, "(?<${(names + "a").first().filter { it.isLetter() }}>[a-z]+) (?<paid>\\d+)"))
            }
            FeedDecl("f$i", "Feed $i", on, then, goal = "look", fill = names.filter { chance(30) }.associateWith { value() } + (if (chance(40)) mapOf("_id" to JsonPrimitive(1)) else emptyMap()), ai = chance(50))
        }
        return out.copy(feeds = feeds)
    }

    fun filesFor(m: MiniAppManifest): Map<String, ByteArray> = mapOf(m.ui to "<ezer-list></ezer-list><script>function draw() {}</script>".toByteArray(), "scripts/run.sh" to "echo".toByteArray()) + if (chance(10)) mapOf(pick("ui/x.js", "../x", "ui//x") to "const f = (".toByteArray()) else emptyMap()

    fun changed(m: MiniAppManifest): MiniAppManifest {
        val next = m.tables.filterKeys { chance(92) }.mapValues { (_, t) ->
            TableDecl(t.columns.filterKeys { chance(85) }.mapValues { (_, c) -> if (chance(12)) column(m.tables.keys) else if (c.type == ColType.enum && chance(30)) c.copy(values = listOf("mid", "high")) else c } + if (chance(40)) mapOf(columns.random(r) to column(m.tables.keys)) else emptyMap())
        }.filterValues { it.columns.isNotEmpty() }.ifEmpty { m.tables }.toMutableMap()
        if (chance(15)) next[tables.random(r)] = table(m.tables.keys)
        val names = next.keys
        val fixed = next.mapValues { (_, t) -> TableDecl(t.columns.mapValues { (_, c) -> if (c.ref != null && c.ref !in names) c.copy(ref = names.random(r)) else c }) }
        return finish(m.copy(tables = fixed)).copy(name = pick(m.name, m.name, "Trips"))
    }

    private fun json(m: MiniAppManifest) = MiniAppJson.encodeToJsonElement(MiniAppManifest.serializer(), m).jsonObject

    fun whole(id: String, version: Int?, m: MiniAppManifest, confirm: Boolean) =
        SaveRequest(id, if (chance(97)) version else 99, json(m), null, listOf(FileChange("ui/index.html", "<b>${r.nextInt()}</b>")), "changed", confirm, null)

    fun request(id: String, version: Int?, m: MiniAppManifest, files: Set<String>): SaveRequest {
        val changes = List(r.nextInt(0, 3)) {
            val path = (files + "ui/new.js").random(r)
            when (r.nextInt(4)) {
                0 -> FileChange(path, "text ${r.nextInt()} text")
                1 -> FileChange(path, edits = listOf(FileEdit(pick("text", "<", ""), "more", r.nextInt(0, 3))))
                2 -> FileChange(path, delete = path != "ui/index.html")
                else -> FileChange(path, "both", delete = chance(50))
            }
        }
        return SaveRequest(id, version, if (chance(5)) json(m) else null, if (chance(80)) patch(m) else null, changes, "small", chance(70), null)
    }

    fun patch(m: MiniAppManifest) = JsonArray(List(r.nextInt(0, 4)) {
        fun column(): String { val (t, d) = m.tables.entries.random(r); return "/tables/$t/columns/${(d.columns.keys + "n${r.nextInt(3)}").random(r)}" }
        val path = pick(column(), column(), column(), "/feeds/${pick("0", "-", "1", "01", "x")}", "/description", "/tables/${tables.random(r)}", "/actions/add/title", "/a~1b/c", "nowhere", "/")
        val op = pick("add", "replace", "remove", "move", "move", "move", "test")
        val v = if ("columns" in path) MiniAppJson.encodeToJsonElement(ColumnDecl.serializer(), column(m.tables.keys)) else JsonPrimitive("text")
        val fields = mapOf("op" to JsonPrimitive(op), "path" to JsonPrimitive(path), "value" to v, "from" to JsonPrimitive(pick(column(), column(), path.substringBeforeLast('/'), "/description")))
        if (chance(95)) JsonObject(fields) else pick(JsonPrimitive(1), JsonObject(fields - fields.keys.random(r)))
    })

    fun params(m: MiniAppManifest, action: String): JsonObject {
        val a = m.actions.getValue(action)
        val t = m.tables[a.table]
        val names = when (a.kind) {
            ActionKind.insert -> t!!.columns.filter { (_, c) -> c.required || chance(70) }.keys.filter { a.params == null || it in a.params }
            ActionKind.update -> t!!.columns.keys.filter { (a.params == null || it in a.params) && chance(40) } + "_id"
            ActionKind.delete -> listOf("_id")
            ActionKind.query, ActionKind.aggregate -> a.filters.keys.filter { chance(50) }
            else -> listOf("what").filter { chance(90) }
        } + listOf("_id", "_source", "zzz", "a").filter { chance(2) }
        return JsonObject(names.associateWith { name ->
            val c = t?.columns?.get(name) ?: t?.columns?.get(a.filters[name]?.substringBefore(' '))
            if (name == "_id") pick(JsonPrimitive(r.nextInt(1, 7)), JsonPrimitive(r.nextInt(1, 7)), JsonPrimitive(r.nextInt(1, 7)), JsonPrimitive("1").takeIf { chance(5) } ?: JsonPrimitive(1)) else if (c != null && chance(90)) fitting(c) else value()
        })
    }

    fun sql(m: MiniAppManifest): String {
        val (table, t) = m.tables.entries.random(r)
        val c = t.columns.keys.random(r)
        return pick("SELECT * FROM $table", "SELECT $c, count(*) FROM $table WHERE $c > ? GROUP BY 1", "select x'0102' as b, 1.5, null, 'it''s'", "SELECT nothing FROM $table", "DELETE FROM $table", "SELECT * FROM _ezer_log", "WITH q AS (SELECT 1) SELECT * FROM q;", "SELECT 1; SELECT 2", "SELECT $c FROM $table -- drop", "SELECT ? AS v, ? AS w")
    }

    fun sqlArgs(): JsonObject = pick(JsonObject(emptyMap()), JsonObject(mapOf("args" to JsonArray(List(r.nextInt(0, 3)) { value() }))), JsonObject(mapOf("args" to JsonPrimitive(1))), JsonObject(mapOf("args" to JsonArray(emptyList()), "x" to JsonNull)))

    fun reply(prompt: String): String = pick("fine", "Here: {\"a\": 1, \"name\": \"${prompt.length}\"} ok", "{\"a\": \"x\"", "{}", "{ no } {\"b\": true}", extractedText())

    private fun extractedText() = JsonObject(columns.filter { chance(40) }.associateWith { value() }).toString()

    fun printed(): String = pick("", "done", "log\n{\"writes\":[],\"message\":\"nothing\"}\n\n", "{\"writes\":[{\"action\":\"add\",\"params\":${extractedText()}}]}", "{\"writes\":[{\"action\":\"del\",\"params\":{\"_id\":${r.nextInt(1, 5)}}},{\"action\":\"add\"}],\"message\":\"two\"}", "{\"writes\":[{\"action\":1}]}", "{\"writes\":[{\"action\":\"add\",\"params\":2}]}", "{\"writes\":[],\"message\":4}")

    fun notice(): String = pick("paid 12", "milk 3 and tea 4", "nothing", "x 999999999999999999999")

    fun extracted(m: MiniAppManifest): JsonObject = JsonObject((m.tables.values.flatMap { it.columns.entries }.filter { chance(60) }.associate { it.key to if (chance(80)) fitting(it.value) else value() }))
}
