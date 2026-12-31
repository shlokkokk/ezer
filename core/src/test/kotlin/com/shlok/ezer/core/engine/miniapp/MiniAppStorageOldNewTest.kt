package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import com.shlok.ezer.core.miniapp.FeedOn
import com.shlok.ezer.core.miniapp.IndexApp
import com.shlok.ezer.core.miniapp.JdbcOpener
import com.shlok.ezer.core.miniapp.ManifestCheck as OldManifestCheck
import com.shlok.ezer.core.miniapp.MiniAppCard as OldMiniAppCard
import com.shlok.ezer.core.miniapp.MiniAppEntry
import com.shlok.ezer.core.miniapp.MiniAppIndex as OldMiniAppIndex
import com.shlok.ezer.core.miniapp.MiniAppPackage as OldMiniAppPackage
import com.shlok.ezer.core.miniapp.Feeds as OldFeeds
import com.shlok.ezer.core.miniapp.PackagePatch as OldPackagePatch
import com.shlok.ezer.core.miniapp.PageValues as OldPageValues
import com.shlok.ezer.core.miniapp.ReadOnlySql as OldReadOnlySql
import com.shlok.ezer.core.miniapp.Suggestion
import com.shlok.ezer.core.miniapp.Suggestions as OldSuggestions
import com.shlok.ezer.core.miniapp.Values as OldValues
import com.shlok.ezer.core.miniapp.miniAppLife as oldMiniAppLife
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The storage of mini apps next to the one before it, with the same made-up apps and the same luck. */
class MiniAppStorageOldNewTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zones = listOf("Asia/Kolkata", "America/New_York", "Pacific/Apia", "UTC").map { ZoneId.of(it) }
    private val now = 1_800_000_000_000L

    private fun result(run: () -> Any?): String = try { "${run()}" } catch (e: Exception) { "${e.javaClass.simpleName} ${e.message}" }

    private fun same(what: String, old: () -> Any?, new: () -> Any?) = assertEquals(what, result(old), result(new))

    private fun many(count: Int, run: (Int, MiniAppMaker) -> Unit) { for (seed in 0 until count) run(seed, MiniAppMaker(Random(seed))) }

    @Test fun aPhoneFullOfMiniApps() {
        var saved = 0
        for (seed in 0 until LIVES) {
            val old = oldMiniAppLife(seed, STEPS, tmp.newFolder("old-$seed", "apps"), JdbcOpener)
            val new = miniAppLife(seed, STEPS, tmp.newFolder("new-$seed", "apps"), JdbcOpener)
            old.zip(new).forEachIndexed { i, (a, b) -> assertEquals("seed $seed line $i after ${old.subList(maxOf(0, i - 3), i).map { it.take(200) }}", a.replace("old-$seed", "x"), withoutOrigin(b).replace("new-$seed", "x")) }
            assertEquals("seed $seed", old.size, new.size)
            saved += old.count { it.startsWith("save") && "-> Saved" in it }
        }
        assertTrue("only $saved saved", saved > LIVES)
    }

    /** The notes of the versions now say where the app is from, for the case that the list is lost. */
    private fun withoutOrigin(line: String) = line.replace(Regex("(\"note\":\"[a-z]*\"),\"origin\":\"[A-Za-z]+\""), "$1")

    @Test fun values() = many(20_000) { seed, make ->
        val c = ColumnDecl(ColType.entries[seed % ColType.entries.size], values = listOf("low", "mid", "1"))
        val zone = zones[seed % zones.size]
        val v = if (make.chance(40)) make.fitting(c) else make.value()
        same("$c $v", { OldValues.toDb("x", c, v, now, zone) }, { Values.toDb("x", c, v, now, zone) })
        same("$c $v day", { OldValues.dayOnly(v, now, zone) }, { Values.dayOnly(v, now, zone) })
        same("$c $v default", { OldValues.defaultDependsOnNow(c.copy(default = v), zone) }, { Values.defaultDependsOnNow(c.copy(default = v), zone) })
        val stored = listOf(null, 0L, 1L, -5L, 12_345L, 9_007_199_254_740_991L, 1.5, "x", "", "low", "2026-11-30", "2026-1-1", "{\"a\": 1}", "{", "a/b", "/a", byteArrayOf(1)).random(make.r)
        same("$c $stored shown", { OldValues.fromDb(c, stored) }, { Values.fromDb(c, stored) })
        same("$c $stored checked", { OldValues.fromStored("x", c, stored) }, { Values.fromStored("x", c, stored) })
    }

    @Test fun sql() = many(20_000) { _, make ->
        val pieces = listOf("SELECT", "select", "WITH", "(", ")", " ", "\n", "'", "\"", "''", "--", "/*", "*/", ";", "DROP", "drop_x", "\$update", "_ezer_", "_EZER_log", "'_ezer_'", "a", "*", "-", "/", "PRAGMA", "replace", "\uD83D\uDE00", "é", "deleted", "1")
        val sql = listOf("SELECT ", "with ", " \n select ", "").random(make.r) + List(make.r.nextInt(0, 9)) { pieces.random(make.r) }.joinToString(listOf("", " ").random(make.r))
        same(sql, { OldReadOnlySql.check(sql) }, { ReadOnlySql.check(sql) })
    }

    @Test fun rowsInWords() = many(2_000) { _, make ->
        val rows = ActionResult.Rows(listOf("a", "b"), List(make.r.nextInt(0, 80)) { listOf(make.value(), if (make.chance(10)) JsonPrimitive("\uD83D\uDE00x".repeat(make.r.nextInt(60, 90)) + "\r\n\r") else make.value()) }, make.r.nextInt(0, 90))
        val most = make.r.nextInt(0, 60); val tokens = make.r.nextInt(0, 900)
        same("rows", { OldReadOnlySql.render(rows, most, tokens) }, { ReadOnlySql.render(rows, most, tokens) })
    }

    @Test fun pageValues() = many(20_000) { _, make ->
        val pieces = listOf("\u2064", "\u2062", "\u2064milk\u2062", "\u2064\u2062", "call ", "milk", "12", " ", "<untrusted>", "</untrusted>", "<untrusted source=\"x\">", "<", "\uD83D\uDE00", "\n")
        fun text() = List(make.r.nextInt(0, 8)) { pieces.random(make.r) }.joinToString("")
        val text = text(); val part = listOf("milk", "", "ll m", "k1", "12").random(make.r); val ours = make.chance(50)
        same("plain $text", { OldPageValues.plain(text) }, { PageValues.plain(text) })
        same("mark $text", { OldPageValues.mark(text) }, { PageValues.mark(text) })
        same("own $text", { OldPageValues.ownWords(text) }, { PageValues.ownWords(text) })
        same("model $text", { OldPageValues.forModel(text) }, { PageValues.forModel(text) })
        same("excerpt $text", { OldPageValues.excerpt(text, part) }, { PageValues.excerpt(text, part) })
        val regex = Regex(listOf("[0-9]+", "l", "milk", "ll.m", "x*").random(make.r))
        same("replace $text", { OldPageValues.replace(text, regex, ours) { "[" + it.value.take(1) + "]" } }, { PageValues.replace(text, regex, ours) { "[" + it.value.take(1) + "]" } })
        val size = OldPageValues.plain(text).length
        val spans = if (size < 4) emptyList() else listOf(size - 1..size - 1 to "end", 0..1 to "", 2..1 to "none")
        same("spans $text", { OldPageValues.replaceSpans(text, spans, ours) }, { PageValues.replaceSpans(text, spans, ours) })
    }

    @Test fun descriptions() = many(6_000) { seed, make ->
        var m = make.manifest()
        if (make.chance(70)) m = make.changed(m)
        if (make.chance(50)) m = broken(m, make)
        val files = make.filesFor(m).keys.filter { make.chance(95) }.toSet()
        same("seed $seed $m", { OldManifestCheck.issues(m, files) }, { ManifestCheck.issues(m, files) })
        val states = m.feeds.associate { it.id to com.shlok.ezer.core.miniapp.FeedState(make.chance(50)) }
        val entry = MiniAppEntry("a-0001", m.name, 3, 1, now, 0, AppOrigin.entries.random(make.r), feeds = states)
        val html = "<ezer-list x><ezer-a1><script>function f1(){} const g = async (x) => {}; const h=1; function f1(){}"
        same("outline", { OldMiniAppCard.outline(html) }, { MiniAppCard.outline(html) })
        val outline = mapOf("ui/index.html" to MiniAppCard.outline(html), "x" to emptyList())
        same("card $m", { OldMiniAppCard.render(entry, m, mapOf("t" to 3), mapOf("ui/index.html" to 5L, "x" to 0L), outline, zones[seed % 4]) }, { MiniAppCard.render(entry, m, mapOf("t" to 3), mapOf("ui/index.html" to 5L, "x" to 0L), outline, zones[seed % 4]) })
        for (feed in m.feeds) {
            same("plan $feed", { OldFeeds.trigger("a-0001", feed, "th", "id", now + seed * 977_000L, zones[seed % 4]) }, { Feeds.trigger("a-0001", feed, "th", "id", now + seed * 977_000L, zones[seed % 4]) })
            val goal = result { OldFeeds.goal("a-0001", feed) }
            same("title $goal", { listOf(OldFeeds.ownGoal(goal), OldFeeds.runTitle("a-0001", m, goal), OldFeeds.runTitle("b", m, goal), OldFeeds.runTitle("b", null, "x")) }, { listOf(Feeds.ownGoal(goal), Feeds.runTitle("a-0001", m, goal), Feeds.runTitle("b", m, goal), Feeds.runTitle("b", null, "x")) })
        }
        val patch = make.patch(m)
        val json = com.shlok.ezer.core.miniapp.MiniAppJson.encodeToJsonElement(com.shlok.ezer.core.miniapp.MiniAppManifest.serializer(), m) as kotlinx.serialization.json.JsonObject
        same("patch $patch", { OldPackagePatch.manifest(json, patch) }, { PackagePatch.manifest(json, patch) })
    }

    private fun broken(m: com.shlok.ezer.core.miniapp.MiniAppManifest, make: MiniAppMaker) = when (make.r.nextInt(8)) {
        0 -> m.copy(schema = 2, lib = 3, name = " ", ui = "ui/none.html", uses = m.uses + "magic")
        1 -> m.copy(tables = m.tables + ("Bad" to com.shlok.ezer.core.miniapp.TableDecl(emptyMap())))
        2 -> m.copy(tables = m.tables.mapValues { (_, t) -> t.copy(columns = t.columns.mapValues { (_, c) -> c.copy(type = listOf(ColType.enum, ColType.ref).random(make.r)) } + ("B" to ColumnDecl(ColType.text))) })
        3 -> m.copy(actions = m.actions.mapValues { (_, a) -> a.copy(table = listOf(null, "no", a.table).random(make.r), limit = 0) })
        4 -> m.copy(actions = m.actions.mapValues { (_, a) -> a.copy(goal = " ", prompt = null, file = listOf(null, "no").random(make.r), writes = listOf("no", "look"), then = "look") } + ("Bad" to m.actions.values.first()))
        5 -> m.copy(actions = m.actions.mapValues { (_, a) -> a.copy(params = listOf("no", "a"), orderBy = listOf("no", "a up", "a b c", "").random(make.r), filters = mapOf("p" to listOf("a", "no =", "a is", "a = b").random(make.r)), groupBy = listOf("no")) })
        6 -> m.copy(feeds = m.feeds + m.feeds.map { it.copy(goal = null, then = listOf("no", "look", it.then).random(make.r), ai = true) } + m.feeds.map { it.copy(id = "Bad", on = FeedOn()) })
        else -> m.copy(feeds = m.feeds.map { f -> f.copy(on = f.on.copy(schedule = com.shlok.ezer.core.miniapp.ScheduleOn(5, listOf("25:00"), listOf(8)), notification = com.shlok.ezer.core.miniapp.NotificationOn(match = listOf("(", "\\(?<a>x", "(?<a>x)").random(make.r)))) }, uses = emptySet())
    }

    @Test fun indexAndIdeas() = many(3_000) { _, make ->
        val apps = List(make.r.nextInt(0, 40)) { i -> IndexApp("a-${(1000 + i * 7919 % 1000)}", listOf("List", "Trips ", "", "a\n b").random(make.r) + make.r.nextInt(3), "\uD83D\uDE00 note  ".repeat(make.r.nextInt(0, 12)), if (make.chance(50)) mapOf("t" to i) else emptyMap(), now - make.r.nextLong(0, 1_000_000_000) * make.r.nextInt(0, 2), make.r.nextLong(5), make.chance(30)) }
        val said = listOf("open trips 1", "list", "", "\u2064List\u20620").random(make.r); val budget = make.r.nextInt(0, 700)
        same("index", { OldMiniAppIndex.render(apps, said, now, budget) { "<$it>" } }, { MiniAppIndex.render(apps, said, now, budget) { "<$it>" } })
        same("desk", { OldMiniAppIndex.desk(apps, said, now, budget) }, { MiniAppIndex.desk(apps, said, now, budget) })
        val entry = MiniAppEntry("a-0001", "x", 1, 1, 1, 1, AppOrigin.Own, suggestions = List(make.r.nextInt(0, 4)) { Suggestion("s$it", "t", "g", listOf("p", "q").random(make.r), now - make.r.nextLong(0, 1_200_000_000)) }, drafted = mapOf("q" to now - make.r.nextLong(0, 1_200_000_000)))
        same("draft", { OldSuggestions.shouldDraft(entry, setOf("p", "q", "z"), now) }, { Suggestions.shouldDraft(entry, setOf("p", "q", "z"), now) })
        val s = Suggestion("s${make.r.nextInt(4)}", "t", "g", listOf("p", "q").random(make.r), now - make.r.nextLong(0, 1_200_000_000))
        same("add", { OldSuggestions.add(entry, s) }, { Suggestions.add(entry, s) })
        val reply = listOf("{\"text\":\" a \",\"goal\":\"b\"}", "x {\"text\":\"${"t".repeat(make.r.nextInt(38, 43))}\",\"goal\":\"b\"}", "{\"text\":1,\"goal\":\"b\"}", "{}", make.reply("p"), "{\"a\":\"}\"} {\"text\":\"a\"").random(make.r)
        same("idea $reply", { OldSuggestions.parse(reply, "p", now, "i") }, { Suggestions.parse(reply, "p", now, "i") })
    }

    @Test fun packages() = many(3_000) { _, make ->
        val names = listOf("app.json", "meta.json", "icon.png", "data.db", "ui/index.html", "ui/", "scripts/", "scripts/a.sh", "ui/../x", "/ui/x", "x.txt", "ui/a/", "lib/", "ui", "note.json", "ui/app.json")
        val zip = ByteArrayOutputStream()
        ZipOutputStream(zip).use { out ->
            for (name in listOf("app.json", "meta.json", "ui/index.html").filter { make.chance(95) } + List(make.r.nextInt(0, 3)) { names.random(make.r) }.distinct().filter { it != "app.json" && it != "meta.json" && it != "ui/index.html" }) {
                out.putNextEntry(ZipEntry(name))
                if (name == "app.json") out.write((if (make.chance(95)) "{\"name\":\"x\"}" else "{\"nam\":1}").toByteArray())
                else if (name == "meta.json") out.write("{\"format\":${listOf("1", "1", "1", "0", "2", "\"a\"", "null").random(make.r)},\"ezerVersion\":\"1\",\"lib\":1,\"note\":\"\",\"withData\":${make.chance(20)},\"new\":1}".toByteArray())
                else if (!name.endsWith("/")) out.write(ByteArray(if (make.chance(1)) 6_000_000 else 10))
                out.closeEntry()
            }
        }
        val bytes = zip.toByteArray().let { if (make.chance(5)) it.copyOf(it.size * 2 / 3) else it }
        fun show(p: com.shlok.ezer.core.miniapp.PackageContent) = listOf(p.manifest, p.meta, p.files.mapValues { it.value.size }, p.data?.size)
        fun problem(r: Result<*>) = (r.exceptionOrNull() as? com.shlok.ezer.core.miniapp.PackageException)?.problem
        same("package", { OldMiniAppPackage.read(bytes).let { it.map(::show) to problem(it) } }, { MiniAppPackage.read(bytes).let { it.map(::show) to problem(it) } })
    }

    private companion object {
        const val LIVES = 40
        const val STEPS = 120
    }
}
