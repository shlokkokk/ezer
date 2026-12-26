package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionDecl
import com.shlok.ezer.core.miniapp.ActionKind
import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.TableDecl
import com.shlok.ezer.core.miniapp.UNDO_REMOVED_EDITS
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.ZoneOffset

class ActionEngineTest {
    @get:Rule val tmp = TemporaryFolder()
    private val zone = ZoneOffset.UTC
    private var nowMs = 1_800_000_000_000L

    private fun manifest() = MiniAppManifest(
        name = "Ledger",
        tables = mapOf(
            "tx" to TableDecl(
                mapOf(
                    "title" to ColumnDecl(ColType.text, required = true),
                    "amount" to ColumnDecl(ColType.money, required = true),
                    "at" to ColumnDecl(ColType.time),
                ),
            ),
        ),
        actions = mapOf(
            "add" to ActionDecl(title = "Add", kind = ActionKind.insert, table = "tx"),
            "edit" to ActionDecl(title = "Edit", kind = ActionKind.update, table = "tx"),
            "del" to ActionDecl(title = "Delete", kind = ActionKind.delete, table = "tx"),
            "list" to ActionDecl(
                title = "List",
                kind = ActionKind.query,
                table = "tx",
                filters = mapOf("since" to "at >="),
                orderBy = "amount DESC",
            ),
            "sum_all" to ActionDecl(
                title = "Sum",
                kind = ActionKind.aggregate,
                table = "tx",
                count = true,
                sum = listOf("amount"),
            ),
        ),
    )

    @Test
    fun crudBatchAndUndoWithLaterEdit() {
        val dbFile = tmp.newFile("ledger.db")
        val m = manifest()
        jdbcOpener.open(dbFile, false).use { db ->
            SchemaSql.init(db, m)
            val engine = ActionEngine(db, m, { nowMs }, zone)

            val inserted = engine.run("add", buildJsonObject {
                put("title", JsonPrimitive("Coffee"))
                put("amount", JsonPrimitive(4.5))
            }) as ActionResult.Wrote
            val rowId = inserted.rows.single()

            val edited = engine.run("edit", buildJsonObject {
                put("_id", JsonPrimitive(rowId))
                put("title", JsonPrimitive("Latte"))
            }) as ActionResult.Wrote

            // Undo of insert with later edit still deletes the row and notes removed later edits.
            val undone = engine.undo(inserted.batch) as ActionResult.Wrote
            assertTrue("expected note with '$UNDO_REMOVED_EDITS', got ${undone.note}", undone.note?.contains(UNDO_REMOVED_EDITS) == true)

            val agg = engine.run("sum_all") as ActionResult.Rows
            assertEquals(0L, (agg.rows.single()[0] as JsonPrimitive).content.toLong())

            // Undo of already-undone batch fails.
            val again = engine.undo(inserted.batch) as ActionResult.Rejected
            assertEquals("already_undone", again.code)

            // Undo of the undo restores the row.
            val redone = engine.undo(undone.batch) as ActionResult.Wrote
            assertEquals(listOf(rowId), redone.rows)

            // Undo of edit batch whose row exists reverts title.
            val undoneEdit = engine.undo(edited.batch) as ActionResult.Wrote
            assertEquals(listOf(rowId), undoneEdit.rows)
        }
    }

    @Test
    fun runBatchRollsBackAllOnFailure() {
        val dbFile = tmp.newFile("batch.db")
        val m = manifest()
        jdbcOpener.open(dbFile, false).use { db ->
            SchemaSql.init(db, m)
            val engine = ActionEngine(db, m, { nowMs }, zone)
            val res = engine.runBatch(
                listOf(
                    "add" to buildJsonObject {
                        put("title", JsonPrimitive("Good"))
                        put("amount", JsonPrimitive(10))
                    },
                    "add" to buildJsonObject {
                        put("title", JsonPrimitive("Missing amount"))
                    },
                ),
                source = "script:s1",
            ) as ActionResult.Rejected
            assertTrue(res.message.startsWith("#2 add:"))
            assertEquals(0, engine.counts()["tx"])
        }
    }

    @Test
    fun undoRejectsWhenTableDroppedAndRecreated() {
        val dbFile = tmp.newFile("drop.db")
        val m = manifest()
        jdbcOpener.open(dbFile, false).use { db ->
            SchemaSql.init(db, m)
            val engine = ActionEngine(db, m, { nowMs }, zone)
            val w = engine.run("add", buildJsonObject {
                put("title", JsonPrimitive("Item"))
                put("amount", JsonPrimitive(1))
            }) as ActionResult.Wrote
            val dropPlan = SchemaDiff.plan(m, m.copy(tables = emptyMap()), db = db)
            SchemaDiff.apply(db, dropPlan, zone)
            val recreatePlan = SchemaDiff.plan(m.copy(tables = emptyMap()), m, db = db)
            SchemaDiff.apply(db, recreatePlan, zone)
            val res = engine.undo(w.batch) as ActionResult.Rejected
            assertEquals("nothing_to_undo", res.code)
        }
    }

    @Test
    fun runReturnsRejectedForEveryRefusalCodeWithoutThrowing() {
        val dbFile = tmp.newFile("refusals.db")
        val m = manifest().copy(
            actions = manifest().actions + mapOf(
                "no_table" to ActionDecl(title = "NoTable", kind = ActionKind.insert, table = null),
                "missing_table" to ActionDecl(title = "Missing", kind = ActionKind.update, table = "nope"),
                "bad_default" to ActionDecl(title = "BadDefault", kind = ActionKind.insert, table = "tx"),
            ),
        )
        var writes = 0
        jdbcOpener.open(dbFile, false).use { db ->
            SchemaSql.init(db, m)
            val engine = ActionEngine(db, m, { nowMs }, zone) { writes++ }

            // no_action
            assertEquals("no_action", (engine.run("unknown") as ActionResult.Rejected).code)
            // bad_manifest (no table)
            assertEquals("bad_manifest", (engine.run("no_table") as ActionResult.Rejected).code)
            // bad_manifest (missing table)
            assertEquals(
                "bad_manifest",
                (engine.run("missing_table", buildJsonObject {
                    put("_id", JsonPrimitive(1))
                    put("title", JsonPrimitive("a"))
                }) as ActionResult.Rejected).code,
            )
            // insert bad_params (missing required column)
            assertEquals(
                "bad_params",
                (engine.run("add", buildJsonObject { put("title", JsonPrimitive("no amt")) }) as ActionResult.Rejected).code,
            )
            // insert bad_params (unknown param)
            assertEquals(
                "bad_params",
                (engine.run("add", buildJsonObject {
                    put("title", JsonPrimitive("ok"))
                    put("amount", JsonPrimitive(1))
                    put("extra", JsonPrimitive("nope"))
                }) as ActionResult.Rejected).code,
            )
            // insert bad_params (invalid value)
            assertEquals(
                "bad_params",
                (engine.run("add", buildJsonObject {
                    put("title", JsonPrimitive("ok"))
                    put("amount", JsonPrimitive("not-a-number"))
                }) as ActionResult.Rejected).code,
            )
            // update bad_params (missing _id)
            assertEquals(
                "bad_params",
                (engine.run("edit", buildJsonObject { put("title", JsonPrimitive("x")) }) as ActionResult.Rejected).code,
            )
            // update bad_params (nothing to update)
            assertEquals(
                "bad_params",
                (engine.run("edit", buildJsonObject { put("_id", JsonPrimitive(1)) }) as ActionResult.Rejected).code,
            )
            // update no_row
            assertEquals(
                "no_row",
                (engine.run("edit", buildJsonObject {
                    put("_id", JsonPrimitive(999))
                    put("title", JsonPrimitive("x"))
                }) as ActionResult.Rejected).code,
            )
            // delete bad_params (missing _id)
            assertEquals("bad_params", (engine.run("del", buildJsonObject {}) as ActionResult.Rejected).code)
            // delete bad_params (unknown param)
            assertEquals(
                "bad_params",
                (engine.run("del", buildJsonObject {
                    put("_id", JsonPrimitive(1))
                    put("title", JsonPrimitive("x"))
                }) as ActionResult.Rejected).code,
            )
            // delete no_row
            assertEquals(
                "no_row",
                (engine.run("del", buildJsonObject { put("_id", JsonPrimitive(999)) }) as ActionResult.Rejected).code,
            )
            assertEquals(0, writes)
            assertEquals(0, engine.counts()["tx"])
            assertEquals(0, engine.recent().size)
        }
    }

    @Test
    fun runAggregateRejectsInvalidOrderByDirection() {
        val dbFile = tmp.newFile("agg_order.db")
        val m = manifest().copy(
            actions = manifest().actions + mapOf(
                "bad_agg" to ActionDecl(
                    title = "BadAgg",
                    kind = ActionKind.aggregate,
                    table = "tx",
                    count = true,
                    orderBy = "count sidewayz",
                ),
            ),
        )
        jdbcOpener.open(dbFile, false).use { db ->
            SchemaSql.init(db, m)
            val engine = ActionEngine(db, m, { nowMs }, zone)
            val res = engine.run("bad_agg") as ActionResult.Rejected
            assertEquals("bad_manifest", res.code)
        }
    }

    @Test
    fun execUpdateTreatsEquivalentNumbersAsUnchanged() {
        val dbFile = tmp.newFile("num_eq.db")
        val m = manifest().copy(
            tables = mapOf(
                "t" to TableDecl(
                    mapOf(
                        "n" to ColumnDecl(ColType.number),
                        "m" to ColumnDecl(ColType.money),
                    ),
                ),
            ),
            actions = mapOf(
                "add" to ActionDecl(title = "Add", kind = ActionKind.insert, table = "t"),
                "edit" to ActionDecl(title = "Edit", kind = ActionKind.update, table = "t"),
            ),
        )
        jdbcOpener.open(dbFile, false).use { db ->
            SchemaSql.init(db, m)
            val engine = ActionEngine(db, m, { nowMs }, zone)
            val ins = engine.run(
                "add",
                buildJsonObject {
                    put("n", JsonPrimitive(0))
                    put("m", JsonPrimitive(0))
                },
            ) as ActionResult.Wrote
            val id = ins.rows.single()
            engine.run(
                "edit",
                buildJsonObject {
                    put("_id", JsonPrimitive(id))
                    put("n", JsonPrimitive(0.0))
                    put("m", JsonPrimitive("0.00"))
                },
            ) as ActionResult.Wrote
            val oldJson = db.query("SELECT old FROM _ezer_log WHERE op = 'update' LIMIT 1").rows.single().single().toString()
            assertEquals("{}", oldJson)
        }
    }
}
