package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.DataCheck
import com.shlok.ezer.core.miniapp.FeedState
import com.shlok.ezer.core.miniapp.MiniAppHost
import com.shlok.ezer.core.miniapp.PageCaller
import com.shlok.ezer.core.miniapp.PackageContent
import com.shlok.ezer.core.miniapp.PackageMeta
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.SqlDb
import com.shlok.ezer.core.miniapp.SqlOpener
import com.shlok.ezer.core.miniapp.UiProbe
import java.io.File
import java.time.ZoneId
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One phone with mini apps over [steps] steps, all from [seed]. Everything that comes back and all that is saved goes into the log. */
internal fun miniAppLife(seed: Int, steps: Int, root: File, opener: SqlOpener): List<String> = runBlocking {
    val log = ArrayList<String>()
    val make = MiniAppMaker(Random(seed))
    val r = make.r
    var now = 1_800_000_000_000L + r.nextInt(100_000_000)
    val zone = ZoneId.of(listOf("Asia/Kolkata", "America/New_York", "UTC").random(r))
    val store = MiniAppStore(root, opener, { now }, Random(seed + 1))
    store.onChange = { log += "changed $it ${store.dataVersion(it)}" }
    var pageFails = false
    val saver = MiniAppSaver(store, UiProbe { _, _ -> if (pageFails) listOf("the page is empty") else emptyList() }, zone) { log += "version $it" }
    val host = object : MiniAppHost {
        override fun scriptsAvailable() = make.chance(90)
        override suspend fun askEzer(appId: String, goal: String): String = if (make.chance(15)) error("no Ezer") else "did $goal"
        override suspend fun ai(appId: String, prompt: String): String = if (make.chance(10)) error("") else make.reply(prompt)
        override suspend fun script(appId: String, file: File, input: String): String {
            log += "script ${file.relativeTo(root)} $input"
            return if (make.chance(10)) error("exit 1") else make.printed()
        }
    }
    val port = LocalMiniAppPort(store, saver, host, zone) { id, signals -> log += "signals $id $signals" }
    val batches = ArrayList<Long>()

    fun rows(db: SqlDb): String = db.query("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name").rows.map { it.single() as String }
        .joinToString("\n") { t -> db.query("SELECT * FROM \"$t\" ORDER BY 1, 2").let { "$t ${it.columns} ${it.rows}" } }

    suspend fun step(what: String, run: suspend () -> Any?) {
        val out = try { "${run()}" } catch (e: Exception) { "${e.javaClass.simpleName} ${e.message}" }
        log += "$what -> ${if ("sql_error" in out && "ndex" in out) "sql_error" else out}"
    }

    fun note(o: SaveOutcome): SaveOutcome = o

    repeat(steps) {
        now += r.nextLong(1, if (make.chance(4)) 40L * 86_400_000 else 100_000)
        val ids = store.list().map { it.id }
        val id = if (ids.isEmpty() || make.chance(2)) "gone-0000" else if (make.chance(70)) ids.last() else ids.random(r)
        val m = if (id in ids) store.manifest(id) else make.manifest()
        pageFails = make.chance(4)
        when (if (ids.isEmpty()) 0 else r.nextInt(40)) {
            0 -> if (ids.size < 4) {
                val new = make.manifest(); val files = make.filesFor(new)
                if (make.chance(50)) step("create") { store.create(new, files, AppOrigin.entries.random(r), listOf(null, "chat").random(r), "first") }
                else step("install") { note(saver.install(new, files, AppOrigin.entries.random(r), "sent")) }
            }
            1, 2 -> step("save") { note(saver.save(make.request(id, store.entry(id)?.version, m, store.takeIf { id in ids }?.files(id)?.keys.orEmpty()))) }
            3, 4 -> {
                val next = make.changed(m)
                val confirm = make.chance(70)
                step("save whole") { note(saver.save(make.whole(id, store.entry(id)?.version, next, confirm))) }
            }
            5, 6 -> step("back") { saver.rollback(id, r.nextInt(1, 1 + (store.versions(id).size + 1)), make.chance(60)) }
            22 -> step("versions") { store.versions(id) }
            7 -> step("undo") { port.undo(id, if (batches.isEmpty()) 1 else batches.random(r), "ui") }
            8, 9 -> step("undo last") { port.undo(id, batches.lastOrNull() ?: 1, "ui") }
            10 -> step("card") { port.card(id) }
            11 -> step("list") { port.list() to DeskApps(store).list() }
            12 -> step("sql") { port.query(id, null, make.sql(m), make.sqlArgs(), make.chance(50)) }
            13 -> step("recent") { store.engine(id, zone).run { listOf(recent(r.nextInt(-1, 30)), undone(), counts()) } }
            14 -> step("batch of") { port.batchOf(id, m.tables.keys.randomOrNull(r) ?: "x", r.nextLong(1, 8)) }
            15 -> if (id in ids) step("package") {
                val file = File(root.parentFile, "out-$seed.db").apply { delete() }
                MiniAppPackage.exportData(store.db(id), file, opener)
                val back = MiniAppPackage.read(MiniAppPackage.export(PackageContent(store.manifest(id), store.files(id).keys.associateWith { store.read(id, it)!! }.filterKeys { it.startsWith("ui/") }, PackageMeta(1, "1", 1, "n", true), file.readBytes()))).getOrThrow()
                val check = ImportedData.check(file, back.manifest, opener)
                log += "data " + opener.open(file, true).use(::rows)
                val copied = if (check is DataCheck.Usable) (saver.install(back.manifest, back.files, AppOrigin.Imported, "") as? SaveOutcome.Saved)?.let { store.importData(it.entry.id, file) } else null
                if (store.list().size > 5) store.delete(store.list().last().id)
                listOf(back.manifest, back.meta, back.files.mapValues { it.value.decodeToString() }, check, copied)
            }
            16 -> step("feeds") { store.update(id) { e -> e.copy(feeds = m.feeds.associate { it.id to FeedState(make.chance(70), listOf("com.a").filter { make.chance(30) }) }, conversationId = listOf(null, "chat", "other").random(r)) } }
            17, 18 -> step("notice") {
                val e = store.entry(id)!!
                Feeds.matchNotice(m.feeds.map { it to (e.feeds[it.id] ?: FeedState()) }, "com.a", make.notice(), m).map { hit ->
                    val filled = Feeds.fillExtracted(hit, make.extracted(m), m)
                    val action = m.actions[hit.feed.then]
                    listOf(hit, filled, action?.let { Feeds.extractPrompt(it, m, "text") }, port.runNoticeFeed(id, if (make.chance(90)) e.version else 0, e.feeds[hit.feed.id] ?: FeedState(), filled))
                }
            }
            19 -> { store.closeAll(make.chance(50)); if (make.chance(20)) { store.beginRestore(); store.endRestore() } }
            20 -> if (ids.size > 2) step("delete") { store.delete(id) }
            21 -> step("batch") {
                store.engine(id, zone).runBatch(List(r.nextInt(0, 4)) { m.actions.keys.random(r).let { it to make.params(m, it) } }, "script").also { if (it is ActionResult.Wrote) batches += it.batch }
            }
            else -> (if (make.chance(40)) "add" else if (make.chance(40)) "edit" else m.actions.keys.random(r)).let { action ->
                val params = make.params(m, action)
                step("run $action $params") {
                    (if (make.chance(80)) port.run(id, action, params, "ui", make.chance(90), listOf(null, PageCaller { make.chance(80) }).random(r)) else port.query(id, action, null, params, false))
                        .also { if (it is ActionResult.Wrote) batches += it.batch }
                }
            }
        }
        if (it % 10 == 9) {
            for (e in store.list()) log += "$e\n" + rows(store.db(e.id))
            log += root.walkTopDown().filter { f -> f.isFile && "gone-0000" !in f.path && !f.name.endsWith("-wal") && !f.name.endsWith("-shm") && f.extension != "db" }.map { f -> f.relativeTo(root).path to f.readText() }.sortedBy { f -> f.first }.joinToString("\n")
            log += root.walkTopDown().filter { f -> f.extension == "db" && "gone-0000" !in f.path }.map { f -> f.relativeTo(root).path }.sorted().joinToString()
        }
    }
    store.closeAll()
    log
}
