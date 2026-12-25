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
}
