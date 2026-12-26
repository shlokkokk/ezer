package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionDecl
import com.shlok.ezer.core.miniapp.ActionKind
import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import com.shlok.ezer.core.miniapp.FileChange
import com.shlok.ezer.core.miniapp.MiniAppHost
import com.shlok.ezer.core.miniapp.MiniAppJson
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.PackageException
import com.shlok.ezer.core.miniapp.PackageProblem
import com.shlok.ezer.core.miniapp.PageCaller
import com.shlok.ezer.core.miniapp.RollbackResult
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.SaveRequest
import com.shlok.ezer.core.miniapp.SqlDb
import com.shlok.ezer.core.miniapp.SqlOpener
import com.shlok.ezer.core.miniapp.TableDecl
import com.shlok.ezer.core.miniapp.UiProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MiniAppRepairRegressionTest {
    @get:Rule val tmp = TemporaryFolder()
    private val zone = ZoneOffset.UTC
    private var nowMs = 1_800_000_000_000L
    private val okProbe = UiProbe { _, _ -> emptyList() }
    private val ui = mapOf("ui/index.html" to "<p>ok</p>".toByteArray(Charsets.UTF_8))

    private fun simpleHost(
        ask: suspend (String, String) -> String = { _, g -> "ok:$g" },
        aiBlock: suspend (String, String) -> String = { _, _ -> "{}" },
        scriptBlock: suspend (String, File, String) -> String = { _, _, _ -> """{"writes":[]}""" },
    ): MiniAppHost = object : MiniAppHost {
        override fun scriptsAvailable(): Boolean = true
        override suspend fun askEzer(appId: String, goal: String): String = ask(appId, goal)
        override suspend fun ai(appId: String, prompt: String): String = aiBlock(appId, prompt)
        override suspend fun script(appId: String, file: File, input: String): String = scriptBlock(appId, file, input)
    }

    @Test
    fun isSubsetRejectsSameAffinityColTypeEnumRemovalAndRequiredChange() {
        val store = MiniAppStore(tmp.newFolder("subset"), jdbcOpener, { nowMs })
        try {
            // 1. Same SQL affinity change: text -> date (both TEXT)
            val m1 = MiniAppManifest(
                name = "Types",
                tables = mapOf("t" to TableDecl(mapOf("v" to ColumnDecl(ColType.text)))),
            )
            val a1 = store.create(m1, ui, AppOrigin.Own, "v1")
            val m2 = MiniAppManifest(
                name = "Types",
                tables = mapOf("t" to TableDecl(mapOf("v" to ColumnDecl(ColType.date)))),
            )
            store.commit(a1.id, m2, ui, SchemaDiff.plan(m1, m2, emptyList(), store.db(a1.id)), "v2", zone)
            // isSubset must reject same-affinity text->date (never RollbackResult.Done).
            assertTrue(store.rollback(a1.id, 1, useSnapshot = false) !is RollbackResult.Done)

            // 2. Enum value added in v2 (missing from v1 target)
            val e1 = MiniAppManifest(
                name = "Enums",
                tables = mapOf("t" to TableDecl(mapOf("s" to ColumnDecl(ColType.enum, values = listOf("a", "b"))))),
            )
            val a2 = store.create(e1, ui, AppOrigin.Own, "v1")
            val e2 = MiniAppManifest(
                name = "Enums",
                tables = mapOf("t" to TableDecl(mapOf("s" to ColumnDecl(ColType.enum, values = listOf("a", "b", "c"))))),
            )
            store.commit(a2.id, e2, ui, SchemaDiff.plan(e1, e2, emptyList(), store.db(a2.id)), "v2", zone)
            assertTrue(store.rollback(a2.id, 1, useSnapshot = false) !is RollbackResult.Done)

            // 3. Required flag changed from true (v1) to false (v2)
            val r1 = MiniAppManifest(
                name = "Req",
                tables = mapOf("t" to TableDecl(mapOf("x" to ColumnDecl(ColType.text, required = true)))),
            )
            val a3 = store.create(r1, ui, AppOrigin.Own, "v1")
            val r2 = MiniAppManifest(
                name = "Req",
                tables = mapOf("t" to TableDecl(mapOf("x" to ColumnDecl(ColType.text, required = false)))),
            )
            store.commit(a3.id, r2, ui, SchemaDiff.plan(r1, r2, emptyList(), store.db(a3.id)), "v2", zone)
            assertTrue(store.rollback(a3.id, 1, useSnapshot = false) !is RollbackResult.Done)
        } finally {
            store.closeAll()
        }
    }

    @Test
    fun installRejectsOwnOrigin() = runBlocking {
        val store = MiniAppStore(tmp.newFolder("own_import"), jdbcOpener, { nowMs })
        try {
            val saver = MiniAppSaver(store, okProbe, zone)
            val m = MiniAppManifest(name = "BadImport")
            val res = saver.install(m, ui, AppOrigin.Own, "imported")
            assertTrue("expected Invalid, got $res", res is SaveOutcome.Invalid)
            assertTrue(store.list().isEmpty())
            val ok = saver.install(m, ui, AppOrigin.Imported, "imported")
            assertTrue("expected Saved for Imported origin, got $ok", ok is SaveOutcome.Saved)
        } finally {
            store.closeAll()
        }
    }

    @Test
    fun aggregateValidatesOrderByColumnAgainstOutColsAndTableColumns() {
        val dbFile = tmp.newFile("agg.db")
        jdbcOpener.open(dbFile, false).use { db ->
            val m = MiniAppManifest(
                name = "Agg",
                tables = mapOf(
                    "sales" to TableDecl(
                        mapOf(
                            "cat" to ColumnDecl(ColType.text),
                            "amount" to ColumnDecl(ColType.number),
                        ),
                    ),
                ),
                actions = mapOf(
                    "bad_order" to ActionDecl(
                        title = "Bad",
                        kind = ActionKind.aggregate,
                        table = "sales",
                        groupBy = listOf("cat"),
                        count = true,
                        orderBy = "nonexistent desc",
                    ),
                    "good_order" to ActionDecl(
                        title = "Good",
                        kind = ActionKind.aggregate,
                        table = "sales",
                        groupBy = listOf("cat"),
                        count = true,
                        orderBy = "count desc",
                    ),
                ),
            )
            SchemaSql.init(db, m)
            val engine = ActionEngine(db, m, { nowMs }, zone)
            val bad = engine.run("bad_order") as ActionResult.Rejected
            assertEquals("bad_manifest", bad.code)
            assertTrue(bad.message.contains("bad orderBy"))

            val good = engine.run("good_order")
            assertTrue("expected Rows for valid aggregate alias orderBy, got $good", good is ActionResult.Rows)
        }
    }

    @Test
    fun readOnlySqlEndToEndViaLocalMiniAppPortQuery() {
        val store = MiniAppStore(tmp.newFolder("ro_port"), jdbcOpener, { nowMs })
        try {
            val saver = MiniAppSaver(store, okProbe, zone)
            val port = LocalMiniAppPort(store, saver, simpleHost(), zone)
            val m = MiniAppManifest(
                name = "Notes",
                tables = mapOf("notes" to TableDecl(mapOf("body" to ColumnDecl(ColType.text)))),
                actions = mapOf("add" to ActionDecl(title = "Add", kind = ActionKind.insert, table = "notes")),
            )
            val created = store.create(m, ui, AppOrigin.Own, "v1")
            store.engine(created.id, zone).run("add", buildJsonObject { put("body", JsonPrimitive("hello")) })

            val multi = port.query(created.id, null, "SELECT body FROM notes; DELETE FROM notes", JsonObject(emptyMap()), forModel = true)
            assertEquals("multiple_statements", (multi as ActionResult.Rejected).code)

            val write = port.query(created.id, null, "DELETE FROM notes", JsonObject(emptyMap()), forModel = true)
            assertEquals("not_select", (write as ActionResult.Rejected).code)

            val cteWrite = port.query(created.id, null, "WITH x AS (SELECT 1) DELETE FROM notes", JsonObject(emptyMap()), forModel = true)
            assertEquals("forbidden_keyword", (cteWrite as ActionResult.Rejected).code)

            val internalLog = port.query(created.id, null, "SELECT * FROM _ezer_log", JsonObject(emptyMap()), forModel = true)
            assertEquals("internal_table", (internalLog as ActionResult.Rejected).code)

            val internalMeta = port.query(created.id, null, "SELECT * FROM _ezer_meta", JsonObject(emptyMap()), forModel = true)
            assertEquals("internal_table", (internalMeta as ActionResult.Rejected).code)

            val ok = port.query(created.id, null, "SELECT body FROM notes", JsonObject(emptyMap()), forModel = true)
            assertTrue(ok is ActionResult.Rows)
            assertEquals(1, (ok as ActionResult.Rows).rows.size)
        } finally {
            store.closeAll()
        }
    }

    @Test
    fun partialScriptWritesRollBackEndToEndViaLocalMiniAppPortRun() = runBlocking {
        val store = MiniAppStore(tmp.newFolder("script_rb"), jdbcOpener, { nowMs })
        try {
            val saver = MiniAppSaver(store, okProbe, zone)
            val host = simpleHost(
                scriptBlock = { _, _, _ ->
                    """{"writes":[{"action":"add","params":{"title":"first"}},{"action":"add","params":{}}]}"""
                },
            )
            val port = LocalMiniAppPort(store, saver, host, zone)
            val m = MiniAppManifest(
                name = "ScriptApp",
                uses = setOf("script"),
                tables = mapOf("items" to TableDecl(mapOf("title" to ColumnDecl(ColType.text, required = true)))),
                actions = mapOf(
                    "add" to ActionDecl(title = "Add", kind = ActionKind.insert, table = "items"),
                    "sync" to ActionDecl(title = "Sync", kind = ActionKind.script, file = "scripts/s.sh", writes = listOf("add")),
                ),
            )
            val files = ui + ("scripts/s.sh" to "echo hi".toByteArray(Charsets.UTF_8))
            val created = store.create(m, files, AppOrigin.Own, "v1")

            val res = port.run(created.id, "sync", JsonObject(emptyMap()), "ui", allowAsk = false)
            assertTrue("expected rejection when 2nd write fails, got $res", res is ActionResult.Rejected)
            assertEquals("bad_params", (res as ActionResult.Rejected).code)
            assertEquals(0, store.engine(created.id, zone).counts()["items"])
        } finally {
            store.closeAll()
        }
    }

    @Test
    fun askEzerMarksValuesAndExcerptPreservesWrappingAcrossMarkerBoundaries() = runBlocking {
        var capturedGoal: String? = null
        val store = MiniAppStore(tmp.newFolder("ask_mark"), jdbcOpener, { nowMs })
        try {
            val saver = MiniAppSaver(store, okProbe, zone)
            val host = simpleHost(ask = { _, g -> capturedGoal = g; "done" })
            val port = LocalMiniAppPort(store, saver, host, zone)
            val m = MiniAppManifest(
                name = "AskApp",
                uses = setOf("task"),
                actions = mapOf(
                    "ask" to ActionDecl(title = "Ask", kind = ActionKind.ask_ezer, params = listOf("q"), goal = "Find {{q}} now"),
                ),
            )
            val created = store.create(m, ui, AppOrigin.Own, "v1")
            val res = port.run(
                created.id,
                "ask",
                buildJsonObject { put("q", JsonPrimitive("secret value")) },
                "page",
                allowAsk = true,
                page = PageCaller { true },
            )
            assertTrue(res is ActionResult.Rows)
            val goal = capturedGoal
            assertNotNull(goal)
            assertEquals("Find ${PageValues.mark("secret value")} now", goal)

            // Cut inside the marked span: excerpt must preserve untrusted wrapping.
            val excerpted = PageValues.excerpt(goal!!, "secret value")
            assertTrue("excerpt should retain OPEN marker: $excerpted", PageValues.OPEN in excerpted)
            assertTrue("excerpt should retain CLOSE marker: $excerpted", PageValues.CLOSE in excerpted)
            assertTrue(PageValues.forModel(excerpted).contains("<untrusted source=\"${PageValues.SOURCE}\">"))
        } finally {
            store.closeAll()
        }
    }

    @Test
    fun failedCommitRestoresDbVersionCurrentAndIndexConsistently() {
        var failAlter = false
        val failingOpener = SqlOpener { file, readOnly ->
            val inner = jdbcOpener.open(file, readOnly)
            object : SqlDb by inner {
                override fun exec(sql: String, args: List<Any?>): Int {
                    if (failAlter && sql.contains("ALTER TABLE", ignoreCase = true)) {
                        throw IllegalStateException("simulated migration failure")
                    }
                    return inner.exec(sql, args)
                }
            }
        }
        val root = tmp.newFolder("commit_fail")
        val store = MiniAppStore(root, failingOpener, { nowMs })
        try {
            val m1 = MiniAppManifest(
                name = "Safe",
                tables = mapOf("items" to TableDecl(mapOf("title" to ColumnDecl(ColType.text)))),
                actions = mapOf("add" to ActionDecl(title = "Add", kind = ActionKind.insert, table = "items")),
            )
            val created = store.create(m1, ui, AppOrigin.Own, "v1")
            store.engine(created.id, zone).run("add", buildJsonObject { put("title", JsonPrimitive("kept")) })

            val m2 = MiniAppManifest(
                name = "SafeV2",
                tables = mapOf(
                    "items" to TableDecl(
                        mapOf(
                            "title" to ColumnDecl(ColType.text),
                            "extra" to ColumnDecl(ColType.text),
                        ),
                    ),
                ),
                actions = mapOf("add" to ActionDecl(title = "Add", kind = ActionKind.insert, table = "items")),
            )
            val plan = SchemaDiff.plan(m1, m2, emptyList(), store.db(created.id))
            failAlter = true
            val thrown = runCatching { store.commit(created.id, m2, ui, plan, "v2", zone) }.exceptionOrNull()
            failAlter = false
            assertNotNull(thrown)

            assertEquals(1, store.entry(created.id)?.version)
            assertEquals("Safe", store.entry(created.id)?.name)
            assertEquals(listOf(1), store.versions(created.id).map { it.version })
            assertEquals("1", File(root, "${created.id}/current").readText(Charsets.UTF_8).trim())
            val q = store.engine(created.id, zone).counts()
            assertEquals(1, q["items"])
        } finally {
            store.closeAll()
        }
    }

    @Test
    fun batchHighRemainsMonotonicAfterPruneAndSnapshotRollback() {
        val root = tmp.newFolder("batch_mono")
        val store = MiniAppStore(root, jdbcOpener, { nowMs })
        try {
            val m1 = MiniAppManifest(
                name = "Batches",
                tables = mapOf("items" to TableDecl(mapOf("title" to ColumnDecl(ColType.text)))),
                actions = mapOf("add" to ActionDecl(title = "Add", kind = ActionKind.insert, table = "items")),
            )
            val created = store.create(m1, ui, AppOrigin.Own, "v1")
            val b1 = (store.engine(created.id, zone).run("add", buildJsonObject { put("title", JsonPrimitive("one")) }) as ActionResult.Wrote).batch

            // Schema change captures snapshot at batch_high = b1.
            val m2 = m1.copy(
                tables = mapOf("items" to TableDecl(mapOf("title" to ColumnDecl(ColType.number)))),
            )
            val plan = SchemaDiff.plan(m1, m2, emptyList(), store.db(created.id))
            store.commit(created.id, m2, ui, plan, "v2", zone)

            // Advance clock past 30-day retention and write again -> old log pruned, batch strictly increases.
            nowMs += ChangeLog.KEEP_LOG_MS + 10_000L
            val b2 = (store.engine(created.id, zone).run("add", buildJsonObject { put("title", JsonPrimitive(2)) }) as ActionResult.Wrote).batch
            assertTrue("expected b2 > b1 after prune, got b1=$b1 b2=$b2", b2 > b1)
            assertTrue(store.engine(created.id, zone).recent(50).none { it.batch == b1 })

            // Snapshot rollback restores older DB, but batch_high must stay >= b2.
            assertEquals(RollbackResult.Done, store.rollback(created.id, 1, useSnapshot = true))
            val b3 = (store.engine(created.id, zone).run("add", buildJsonObject { put("title", JsonPrimitive("three")) }) as ActionResult.Wrote).batch
            assertTrue("expected b3 > b2 after snapshot rollback, got b2=$b2 b3=$b3", b3 > b2)
        } finally {
            store.closeAll()
        }
    }

    @Test
    fun packageReadRejectsTraversalBombTooManyEntriesDuplicatesAndUnexpectedDataDb() {
        val validApp = """{"name":"X"}""".toByteArray()
        val validMeta = """{"format":1,"ezerVersion":"1.0","lib":1,"note":"n","withData":false}""".toByteArray()

        // 1. Zip path traversal
        val trav = buildZipList(listOf("app.json" to validApp, "meta.json" to validMeta, "ui/../evil.html" to "x".toByteArray()))
        assertEquals(PackageProblem.NotAllowed, (MiniAppPackage.read(trav).exceptionOrNull() as PackageException).problem)

        // 2. >5 MB unpacked bomb (highly compressible zeros)
        val bigPayload = ByteArray(MiniAppPackage.MAX_BYTES.toInt() + 1024)
        val bomb = buildZipList(listOf("app.json" to validApp, "meta.json" to validMeta, "ui/big.txt" to bigPayload))
        assertTrue(bomb.size < MiniAppPackage.MAX_BYTES)
        assertEquals(PackageProblem.TooLarge, (MiniAppPackage.read(bomb).exceptionOrNull() as PackageException).problem)

        // 3. >200 entries
        val many = mutableListOf("app.json" to validApp, "meta.json" to validMeta)
        for (i in 1..200) many += "ui/f$i.txt" to byteArrayOf(1)
        val tooMany = buildZipList(many)
        assertEquals(PackageProblem.TooLarge, (MiniAppPackage.read(tooMany).exceptionOrNull() as PackageException).problem)

        // 4. Duplicate entries
        val dup = buildZipList(listOf("app.json" to validApp, "meta.json" to validMeta, "ui/a.html" to "1".toByteArray(), "ui/a.html" to "2".toByteArray()))
        assertEquals(PackageProblem.Invalid, (MiniAppPackage.read(dup).exceptionOrNull() as PackageException).problem)

        // 5. withData = false but data.db present
        val extraDb = buildZipList(listOf("app.json" to validApp, "meta.json" to validMeta, "data.db" to byteArrayOf(1, 2, 3)))
        assertEquals(PackageProblem.Invalid, (MiniAppPackage.read(extraDb).exceptionOrNull() as PackageException).problem)
    }

    @Test
    fun cancellationExceptionPropagatesFromHostAndOnVersionChanged() = runBlocking {
        val store = MiniAppStore(tmp.newFolder("cancel"), jdbcOpener, { nowMs })
        try {
            val cancelHost = simpleHost(
                ask = { _, _ -> throw CancellationException("cancel ask") },
                aiBlock = { _, _ -> throw CancellationException("cancel ai") },
                scriptBlock = { _, _, _ -> throw CancellationException("cancel script") },
            )
            val saver = MiniAppSaver(store, okProbe, zone)
            val port = LocalMiniAppPort(store, saver, cancelHost, zone)
            val m = MiniAppManifest(
                name = "CancelApp",
                uses = setOf("task", "ai", "script"),
                actions = mapOf(
                    "ask" to ActionDecl(title = "Ask", kind = ActionKind.ask_ezer, goal = "go"),
                    "ai" to ActionDecl(title = "AI", kind = ActionKind.ai, prompt = "hi"),
                    "sh" to ActionDecl(title = "Sh", kind = ActionKind.script, file = "scripts/a.sh"),
                ),
            )
            val files = ui + ("scripts/a.sh" to "echo hi".toByteArray(Charsets.UTF_8))
            val created = store.create(m, files, AppOrigin.Own, "v1")

            assertTrue(runCatching { port.run(created.id, "ask", JsonObject(emptyMap()), "ui", allowAsk = true) }.exceptionOrNull() is CancellationException)
            assertTrue(runCatching { port.run(created.id, "ai", JsonObject(emptyMap()), "ui", allowAsk = false) }.exceptionOrNull() is CancellationException)
            assertTrue(runCatching { port.run(created.id, "sh", JsonObject(emptyMap()), "ui", allowAsk = false) }.exceptionOrNull() is CancellationException)

            val cancellingSaver = MiniAppSaver(store, okProbe, zone, onVersionChanged = { throw CancellationException("cancel cb") })
            val req = SaveRequest(
                id = null,
                baseVersion = null,
                manifest = MiniAppJson.encodeToJsonElement(MiniAppManifest.serializer(), MiniAppManifest(name = "CB")) as JsonObject,
                manifestPatch = null,
                files = listOf(FileChange("ui/index.html", content = "<p>ok</p>")),
                note = "init",
                confirmDestructive = false,
                conversationId = null,
            )
            assertTrue(runCatching { cancellingSaver.save(req) }.exceptionOrNull() is CancellationException)
        } finally {
            store.closeAll()
        }
    }

    private fun buildZipList(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream(out).use { zip ->
            entries.forEach { (k, v) ->
                val entry = org.apache.commons.compress.archivers.zip.ZipArchiveEntry(k)
                entry.size = v.size.toLong()
                zip.putArchiveEntry(entry)
                zip.write(v)
                zip.closeArchiveEntry()
            }
        }
        return out.toByteArray()
    }
}
