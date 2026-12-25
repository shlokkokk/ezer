package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionDecl
import com.shlok.ezer.core.miniapp.ActionEngine as OldActionEngine
import com.shlok.ezer.core.miniapp.ActionKind
import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import com.shlok.ezer.core.miniapp.ManifestCheck as OldManifestCheck
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.MiniAppPackage as OldMiniAppPackage
import com.shlok.ezer.core.miniapp.MiniAppResults as OldMiniAppResults
import com.shlok.ezer.core.miniapp.MiniAppStore as OldMiniAppStore
import com.shlok.ezer.core.miniapp.PackageContent
import com.shlok.ezer.core.miniapp.PackageMeta
import com.shlok.ezer.core.miniapp.PageValues as OldPageValues
import com.shlok.ezer.core.miniapp.ReadOnlySql as OldReadOnlySql
import com.shlok.ezer.core.miniapp.SchemaDiff as OldSchemaDiff
import com.shlok.ezer.core.miniapp.SchemaSql as OldSchemaSql
import com.shlok.ezer.core.miniapp.SqlDb
import com.shlok.ezer.core.miniapp.TableDecl
import com.shlok.ezer.core.miniapp.Values as OldValues
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.ZoneOffset
import kotlin.random.Random

/**
 * Compares the old core.miniapp package and the new core.engine.miniapp package
 * across 2,000+ random calls (fixed seeds) using only their public interfaces,
 * comparing both return values and full database contents.
 */
class MiniAppOldNewTest {
    @get:Rule val tmp = TemporaryFolder()
    private val zone = ZoneOffset.UTC
    private val nowMs = 1_800_000_000_000L

    @Test
    fun oldNewValuesMatchAcrossAllTypes800Calls() {
        val rng = Random(20260101)
        val enums = listOf("low", "mid", "high")
        val cols = mapOf(
            ColType.text to ColumnDecl(ColType.text),
            ColType.number to ColumnDecl(ColType.number),
            ColType.money to ColumnDecl(ColType.money),
            ColType.bool to ColumnDecl(ColType.bool),
            ColType.time to ColumnDecl(ColType.time),
            ColType.date to ColumnDecl(ColType.date),
            ColType.enum to ColumnDecl(ColType.enum, values = enums),
            ColType.ref to ColumnDecl(ColType.ref, ref = "t"),
            ColType.json to ColumnDecl(ColType.json),
            ColType.file to ColumnDecl(ColType.file),
        )
        var calls = 0
        for (i in 0 until 800) {
            val type = ColType.entries[i % ColType.entries.size]
            val col = cols.getValue(type)
            val input = randomJsonValue(rng, type, enums, valid = (i % 4 != 0))
            val oldRes = OldValues.toDb("c", col, input, nowMs, zone)
            val newRes = Values.toDb("c", col, input, nowMs, zone)
            assertEquals("toDb success mismatch type=$type input=$input (#$i)", oldRes.isSuccess, newRes.isSuccess)
            if (oldRes.isSuccess) {
                val oldDb = oldRes.getOrNull()
                val newDb = newRes.getOrNull()
                assertEquals("toDb value mismatch type=$type input=$input (#$i)", oldDb, newDb)
                assertEquals("fromDb mismatch type=$type db=$oldDb (#$i)", OldValues.fromDb(col, oldDb), Values.fromDb(col, newDb))
                val oldStored = OldValues.fromStored("c", col, oldDb)
                val newStored = Values.fromStored("c", col, newDb)
                assertEquals("fromStored success mismatch type=$type db=$oldDb (#$i)", oldStored.isSuccess, newStored.isSuccess)
            }
            calls++
        }
        assertTrue(calls >= 800)
    }

    @Test
    fun oldNewReadOnlySqlMatches400Calls() {
        val rng = Random(20260102)
        val templates = listOf(
            "SELECT * FROM t",
            "SELECT 1; SELECT 2",
            "DELETE FROM t",
            "WITH x AS (SELECT 1) SELECT * FROM x",
            "WITH x AS (SELECT 1) DELETE FROM t",
            "SELECT * FROM _ezer_log",
            "SELECT * FROM _ezer_meta",
            "SELECT 'my_ezer_app'",
            "SELECT 'it''s; DROP TABLE t'",
            "/* block */ SELECT a FROM t",
            "/* unterminated SELECT 1",
            "SELECT 'unterminated",
            "PRAGMA table_info(t)",
            "SELECT 1 -- comment\nFROM t",
        )
        for (sql in templates) {
            assertEquals("SQL mismatch for: $sql", OldReadOnlySql.check(sql), ReadOnlySql.check(sql))
        }
        for (idx in 1..400) {
            val sql = when (idx % 6) {
                0 -> "SELECT col_$idx FROM tbl_${rng.nextInt(10)} WHERE x = ${rng.nextInt(100)}"
                1 -> "SELECT col_$idx FROM tbl; DROP TABLE x"
                2 -> "UPDATE tbl SET a = $idx"
                3 -> "SELECT 'val_${rng.nextInt(999)}' FROM tbl"
                4 -> "INSERT INTO t VALUES ($idx)"
                else -> "SELECT * FROM _ezer_table_$idx"
            }
            assertEquals("SQL mismatch for: $sql", OldReadOnlySql.check(sql), ReadOnlySql.check(sql))
        }
    }

    @Test
    fun oldNewPageValuesMatches300Calls() {
        val rng = Random(20260103)
        for (i in 1..300) {
            val token = "v_${rng.nextInt(100_000)}"
            val input = when (i % 5) {
                0 -> "ask ${OldPageValues.mark(token)} now"
                1 -> "open ${OldPageValues.OPEN}$token"
                2 -> "$token${OldPageValues.CLOSE} tail"
                3 -> "a ${OldPageValues.mark(token)} and ${PageValues.mark("b$i")}"
                else -> "plain $token text"
            }
            assertEquals("plain mismatch for $i", OldPageValues.plain(input), PageValues.plain(input))
            assertEquals("ownWords mismatch for $i", OldPageValues.ownWords(input), PageValues.ownWords(input))
            assertEquals("forModel mismatch for $i", OldPageValues.forModel(input), PageValues.forModel(input))
            assertEquals("excerpt mismatch for $i", OldPageValues.excerpt(input, token), PageValues.excerpt(input, token))
        }
    }

    @Test
    fun oldNewActionEngineMatches400CallsAndFullDbDump() {
        val rng = Random(20260104)
        var t = nowMs
        val m = MiniAppManifest(
            name = "Ledger",
            tables = mapOf(
                "tx" to TableDecl(
                    mapOf(
                        "title" to ColumnDecl(ColType.text, required = true),
                        "amount" to ColumnDecl(ColType.money, required = true),
                        "cat" to ColumnDecl(ColType.enum, values = listOf("food", "travel", "work")),
                        "done" to ColumnDecl(ColType.bool),
                    ),
                ),
            ),
            actions = mapOf(
                "add" to ActionDecl(title = "Add", kind = ActionKind.insert, table = "tx"),
                "edit" to ActionDecl(title = "Edit", kind = ActionKind.update, table = "tx"),
                "del" to ActionDecl(title = "Del", kind = ActionKind.delete, table = "tx"),
                "list" to ActionDecl(title = "List", kind = ActionKind.query, table = "tx", orderBy = "amount DESC"),
                "stats" to ActionDecl(title = "Stats", kind = ActionKind.aggregate, table = "tx", count = true, sum = listOf("amount")),
            ),
        )
        val oldDbFile = tmp.newFile("old_engine.db")
        val newDbFile = tmp.newFile("new_engine.db")
        jdbcOpener.open(oldDbFile, false).use { oldDb ->
            jdbcOpener.open(newDbFile, false).use { newDb ->
                OldSchemaSql.init(oldDb, m)
                SchemaSql.init(newDb, m)
                val oldEng = OldActionEngine(oldDb, m, { t }, zone)
                val newEng = ActionEngine(newDb, m, { t }, zone)
                val batches = mutableListOf<Long>()
                val liveIds = mutableListOf<Long>()

                for (step in 1..400) {
                    t += 1_000L
                    val choice = rng.nextInt(100)
                    when {
                        choice < 35 -> {
                            // Insert (valid or invalid)
                            val params = if (rng.nextInt(5) == 0) {
                                buildJsonObject { put("title", "bad-$step") }
                            } else {
                                buildJsonObject {
                                    put("title", "item-$step")
                                    put("amount", "${rng.nextInt(1, 500)}.${rng.nextInt(0, 99).toString().padStart(2, '0')}")
                                    put("cat", listOf("food", "travel", "work")[rng.nextInt(3)])
                                    put("done", rng.nextBoolean())
                                }
                            }
                            val o = oldEng.run("add", params, "ui")
                            val n = newEng.run("add", params, "ui")
                            compareResult(step, "add", o, n)
                            if (o is ActionResult.Wrote) {
                                batches += o.batch
                                liveIds += o.rows
                            }
                        }
                        choice < 55 -> {
                            // Update
                            val id = if (liveIds.isNotEmpty() && rng.nextInt(4) != 0) liveIds[rng.nextInt(liveIds.size)] else 9999L
                            val params = buildJsonObject {
                                put("_id", id)
                                put("title", "upd-$step")
                                if (rng.nextBoolean()) put("done", rng.nextBoolean())
                            }
                            val o = oldEng.run("edit", params, "ui")
                            val n = newEng.run("edit", params, "ui")
                            compareResult(step, "edit", o, n)
                            if (o is ActionResult.Wrote) batches += o.batch
                        }
                        choice < 70 -> {
                            // Batch
                            val writes = listOf(
                                "add" to buildJsonObject {
                                    put("title", "b1-$step")
                                    put("amount", "1.25")
                                },
                                "add" to if (rng.nextInt(3) == 0) {
                                    buildJsonObject { put("title", "b2-missing-amount") }
                                } else {
                                    buildJsonObject {
                                        put("title", "b2-$step")
                                        put("amount", "2.75")
                                    }
                                },
                            )
                            val o = oldEng.runBatch(writes, "ui")
                            val n = newEng.runBatch(writes, "ui")
                            compareResult(step, "batch", o, n)
                            if (o is ActionResult.Wrote) {
                                batches += o.batch
                                liveIds += o.rows
                            }
                        }
                        choice < 85 -> {
                            // Undo (including undo of undo)
                            val b = if (batches.isNotEmpty() && rng.nextInt(4) != 0) batches[rng.nextInt(batches.size)] else 9999L
                            val o = oldEng.undo(b, "ui")
                            val n = newEng.undo(b, "ui")
                            compareResult(step, "undo($b)", o, n)
                            if (o is ActionResult.Wrote) batches += o.batch
                        }
                        choice < 93 -> {
                            // Delete
                            val id = if (liveIds.isNotEmpty() && rng.nextInt(3) != 0) liveIds[rng.nextInt(liveIds.size)] else 9999L
                            val params = buildJsonObject { put("_id", id) }
                            val o = oldEng.run("del", params, "ui")
                            val n = newEng.run("del", params, "ui")
                            compareResult(step, "del", o, n)
                            if (o is ActionResult.Wrote) batches += o.batch
                        }
                        else -> {
                            // Query or aggregate
                            val act = if (rng.nextBoolean()) "list" else "stats"
                            val o = oldEng.run(act, JsonObject(emptyMap()), "ui")
                            val n = newEng.run(act, JsonObject(emptyMap()), "ui")
                            compareResult(step, act, o, n)
                        }
                    }
                    assertEquals("DB counts mismatch at step $step", oldEng.counts(), newEng.counts())
                }
                assertEquals("Full tx table mismatch", dumpTable(oldDb, "tx"), dumpTable(newDb, "tx"))
                assertEquals("Full undone set mismatch", oldEng.undone(), newEng.undone())
            }
        }
    }

    @Test
    fun oldNewPackagesAndStoreMatch100Calls() {
        val rng = Random(20260105)
        var t = nowMs
        val oldStore = OldMiniAppStore(tmp.newFolder("old_store"), jdbcOpener, { t }, Random(42))
        val newStore = MiniAppStore(tmp.newFolder("new_store"), jdbcOpener, { t }, Random(42))
        val m1 = MiniAppManifest(
            name = "Pack",
            tables = mapOf("items" to TableDecl(mapOf("title" to ColumnDecl(ColType.text, required = true)))),
            actions = mapOf("add" to ActionDecl(title = "Add", kind = ActionKind.insert, table = "items")),
        )
        val ui = mapOf("ui/index.html" to "<h1>Pack</h1>".toByteArray(Charsets.UTF_8))

        for (i in 1..50) {
            val content = PackageContent(
                manifest = m1.copy(name = "App$i", description = "d-${rng.nextInt(1000)}"),
                files = ui,
                meta = PackageMeta(format = 1, ezerVersion = "1.0.0", lib = 1, note = "n$i", withData = false),
                data = null,
            )
            val oldZip = OldMiniAppPackage.export(content)
            val newZip = MiniAppPackage.export(content)
            val oldRead = OldMiniAppPackage.read(oldZip).getOrThrow()
            val newRead = MiniAppPackage.read(newZip).getOrThrow()
            assertEquals(oldRead.manifest, newRead.manifest)
            assertEquals(oldRead.meta, newRead.meta)
        }

        val oe = oldStore.create(m1, ui, AppOrigin.Own, "v1")
        val ne = newStore.create(m1, ui, AppOrigin.Own, "v1")
        assertEquals(oe.id, ne.id)
        for (v in 2..25) {
            t += 1_000L
            val next = m1.copy(description = "rev $v")
            val oPlan = OldSchemaDiff.plan(oldStore.manifest(oe.id)!!, next, emptyList(), oldStore.db(oe.id))
            val nPlan = SchemaDiff.plan(newStore.manifest(ne.id)!!, next, emptyList(), newStore.db(ne.id))
            val oSaved = oldStore.commit(oe.id, next, ui, oPlan, "v$v", zone)
            val nSaved = newStore.commit(ne.id, next, ui, nPlan, "v$v", zone)
            assertEquals(oSaved.version, nSaved.version)
            assertEquals(oSaved.name, nSaved.name)
        }
        assertEquals(oldStore.rollback(oe.id, 24, false), newStore.rollback(ne.id, 24, false))
        oldStore.closeAll()
        newStore.closeAll()
    }

    @Test
    fun oldNewPathIssueAndWantedFixes() {
        val paths = listOf(
            "ui/index.html",
            "ui/../evil.html",
            "../evil.html",
            "/abs/path.html",
            "scripts\\run.sh",
            "ui//dup.html",
            "ui/report..v2.html",
            "notes..txt",
        )
        for (p in paths) {
            val oldBad = OldMiniAppStore.pathIssue(p) != null
            val newBad = MiniAppStore.pathIssue(p) != null
            if (p == "ui/report..v2.html" || p == "notes..txt") {
                assertTrue("expected old to reject $p", oldBad)
                assertTrue("expected new to allow $p", !newBad)
            } else {
                assertEquals("pathIssue mismatch for $p", oldBad, newBad)
            }
        }

        val emptyAgg = MiniAppManifest(
            name = "Agg",
            tables = mapOf("t" to TableDecl(mapOf("x" to ColumnDecl(ColType.number)))),
            actions = mapOf("s" to ActionDecl(title = "S", kind = ActionKind.aggregate, table = "t")),
        )
        assertTrue(OldManifestCheck.issues(emptyAgg, setOf("ui/index.html")).isEmpty())
        assertTrue(ManifestCheck.issues(emptyAgg, setOf("ui/index.html")).any { "aggregate" in it })

        val upperOrder = MiniAppManifest(
            name = "Ord",
            tables = mapOf("t" to TableDecl(mapOf("at" to ColumnDecl(ColType.time)))),
            actions = mapOf("q" to ActionDecl(title = "Q", kind = ActionKind.query, table = "t", orderBy = "at DESC")),
        )
        assertTrue(OldManifestCheck.issues(upperOrder, setOf("ui/index.html")).isNotEmpty())
        assertTrue(ManifestCheck.issues(upperOrder, setOf("ui/index.html")).isEmpty())

        for (code in listOf("not_declared", "needs_gesture", "busy", "ai_timeout")) {
            val r = ActionResult.Rejected(code, "detail")
            val oldMsg = OldMiniAppResults.rejected("app-0001", r)["message"].toString()
            val newMsg = MiniAppResults.rejected("app-0001", r)["message"].toString()
            assertTrue("expected old generic rejection for $code: $oldMsg", "The mini app refused this:" in oldMsg)
            assertTrue("expected new specific rejection for $code: $newMsg", "The mini app refused this:" !in newMsg)
        }
    }

    private fun randomJsonValue(rng: Random, type: ColType, enums: List<String>, valid: Boolean): JsonElement {
        if (!valid) {
            return when (rng.nextInt(5)) {
                0 -> JsonObject(mapOf("bad" to JsonPrimitive(1)))
                1 -> JsonPrimitive("not_valid_${rng.nextInt(100)}")
                2 -> JsonArray(listOf(JsonPrimitive("x")))
                3 -> JsonPrimitive("../escape")
                else -> JsonPrimitive("99999999999999999999999.99")
            }
        }
        return when (type) {
            ColType.text -> JsonPrimitive("txt_${rng.nextInt(10_000)}")
            ColType.number -> JsonPrimitive(rng.nextInt(-10_000, 10_000) / 10.0)
            ColType.money -> {
                val cents = rng.nextLong(-1_000_000L, 1_000_000L)
                JsonPrimitive("${cents / 100}.${Math.abs(cents % 100).toString().padStart(2, '0')}")
            }
            ColType.bool -> JsonPrimitive(rng.nextBoolean())
            ColType.time -> if (rng.nextBoolean()) JsonPrimitive("now") else JsonPrimitive(nowMs + rng.nextLong(-100_000L, 100_000L))
            ColType.date -> JsonPrimitive("2026-0${rng.nextInt(1, 9)}-${rng.nextInt(10, 28)}")
            ColType.enum -> JsonPrimitive(enums[rng.nextInt(enums.size)])
            ColType.ref -> JsonPrimitive(rng.nextLong(1L, 1_000L))
            ColType.json -> buildJsonObject { put("k", rng.nextInt(100)) }
            ColType.file -> JsonPrimitive("dir/file_${rng.nextInt(100)}.png")
        }
    }

    private fun compareResult(step: Int, op: String, oldRes: ActionResult, newRes: ActionResult) {
        when (oldRes) {
            is ActionResult.Wrote -> {
                assertTrue("step $step $op expected Wrote, got $newRes", newRes is ActionResult.Wrote)
                newRes as ActionResult.Wrote
                assertEquals("step $step $op batch mismatch", oldRes.batch, newRes.batch)
                assertEquals("step $step $op op mismatch", oldRes.op, newRes.op)
                assertEquals("step $step $op rows mismatch", oldRes.rows, newRes.rows)
            }
            is ActionResult.Rejected -> {
                assertTrue("step $step $op expected Rejected(${oldRes.code}), got $newRes", newRes is ActionResult.Rejected)
                newRes as ActionResult.Rejected
                assertEquals("step $step $op reject code mismatch", oldRes.code, newRes.code)
            }
            is ActionResult.Rows -> {
                assertTrue("step $step $op expected Rows, got $newRes", newRes is ActionResult.Rows)
                newRes as ActionResult.Rows
                assertEquals("step $step $op cols mismatch", oldRes.columns, newRes.columns)
                assertEquals("step $step $op total mismatch", oldRes.total, newRes.total)
                assertEquals("step $step $op rows mismatch", oldRes.rows, newRes.rows)
            }
            is ActionResult.Deferred -> assertTrue(newRes is ActionResult.Deferred)
        }
    }

    private fun dumpTable(db: SqlDb, table: String): List<List<Any?>> =
        db.query("SELECT _id, title, amount, cat, done, _created, _updated, _source FROM \"$table\" ORDER BY _id").rows
}
