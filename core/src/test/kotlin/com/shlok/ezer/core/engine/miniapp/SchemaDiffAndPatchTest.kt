package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.JdbcOpener
import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import com.shlok.ezer.core.miniapp.FileChange
import com.shlok.ezer.core.miniapp.FileEdit
import com.shlok.ezer.core.miniapp.MiniAppJson
import com.shlok.ezer.core.miniapp.MiniAppManifest
import kotlinx.serialization.json.jsonObject
import com.shlok.ezer.core.miniapp.Rename
import com.shlok.ezer.core.miniapp.TableDecl
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.ZoneOffset

class SchemaDiffAndPatchTest {
    @get:Rule val tmp = TemporaryFolder()
    private val zone = ZoneOffset.UTC

    @Test
    fun manifestPatchTracksChainedColumnRename() {
        val base = MiniAppManifest(
            name = "Notes",
            tables = mapOf("notes" to TableDecl(mapOf("a" to ColumnDecl(ColType.text)))),
        )
        val ops = JsonArray(
            listOf(
                buildJsonObject {
                    put("op", "move")
                    put("from", "/tables/notes/columns/a")
                    put("path", "/tables/notes/columns/b")
                },
                buildJsonObject {
                    put("op", "move")
                    put("from", "/tables/notes/columns/b")
                    put("path", "/tables/notes/columns/c")
                },
            ),
        )
        val (updated, renames) = PackagePatch.manifest(MiniAppJson.encodeToJsonElement(MiniAppManifest.serializer(), base).jsonObject, ops).getOrThrow().let { (m, moved) -> MiniAppJson.decodeFromJsonElement(MiniAppManifest.serializer(), m) to moved }
        assertTrue("c" in updated.tables.getValue("notes").columns)
        assertEquals(listOf(Rename("notes", "a", "c")), renames)
    }

    @Test
    fun filePatchChecksExpectCount() {
        val base = mapOf("ui/index.html" to "<h1>hi</h1><h1>hi</h1>".toByteArray(Charsets.UTF_8))
        val bad = PackagePatch.files(base, listOf(FileChange("ui/index.html", edits = listOf(FileEdit("hi", "yo", expect = 1)))))
        assertTrue(bad.isFailure)
        val ok = PackagePatch.files(base, listOf(FileChange("ui/index.html", edits = listOf(FileEdit("hi", "yo", expect = 2))))).getOrThrow()
        assertEquals("<h1>yo</h1><h1>yo</h1>", ok.getValue("ui/index.html").toString(Charsets.UTF_8))
    }

    @Test
    fun schemaDiffSwapsColumnsWithoutDataLoss() {
        val dbFile = tmp.newFile("swap.db")
        val old = MiniAppManifest(
            name = "Swap",
            tables = mapOf(
                "t" to TableDecl(
                    mapOf(
                        "a" to ColumnDecl(ColType.text),
                        "b" to ColumnDecl(ColType.text),
                    ),
                ),
            ),
        )
        JdbcOpener.open(dbFile, false).use { db ->
            SchemaSql.init(db, old)
            db.exec("INSERT INTO \"t\" (\"a\", \"b\", \"_created\", \"_updated\", \"_source\") VALUES ('alpha', 'beta', 0, 0, 'ui')")
            val plan = SchemaDiff.plan(old, old, renames = listOf(Rename("t", "a", "b"), Rename("t", "b", "a")), db = db)
            SchemaDiff.apply(db, plan, zone)
            val row = db.query("SELECT \"a\", \"b\" FROM \"t\"").rows.single()
            assertEquals("beta", row[0])
            assertEquals("alpha", row[1])
        }
    }

    @Test
    fun schemaDiffBackfillsConstantDefaultButNotNow() {
        val dbFile = tmp.newFile("def.db")
        val old = MiniAppManifest(
            name = "Def",
            tables = mapOf("t" to TableDecl(mapOf("name" to ColumnDecl(ColType.text)))),
        )
        val next = MiniAppManifest(
            name = "Def",
            tables = mapOf(
                "t" to TableDecl(
                    mapOf(
                        "name" to ColumnDecl(ColType.text),
                        "tag" to ColumnDecl(ColType.text, default = JsonPrimitive("general")),
                        "at" to ColumnDecl(ColType.time, default = JsonPrimitive("now")),
                    ),
                ),
            ),
        )
        JdbcOpener.open(dbFile, false).use { db ->
            SchemaSql.init(db, old)
            db.exec("INSERT INTO \"t\" (\"name\", \"_created\", \"_updated\", \"_source\") VALUES ('one', 0, 0, 'ui')")
            val plan = SchemaDiff.plan(old, next, db = db)
            SchemaDiff.apply(db, plan, zone)
            val row = db.query("SELECT \"tag\", \"at\" FROM \"t\"").rows.single()
            assertEquals("general", row[0])
            assertEquals(null, row[1])
        }
    }
}
