package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import com.shlok.ezer.core.miniapp.ManifestCheck as OldManifestCheck
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.MiniAppResults as OldMiniAppResults
import com.shlok.ezer.core.miniapp.MiniAppStore as OldMiniAppStore
import com.shlok.ezer.core.miniapp.PageValues as OldPageValues
import com.shlok.ezer.core.miniapp.ReadOnlySql as OldReadOnlySql
import com.shlok.ezer.core.miniapp.TableDecl
import com.shlok.ezer.core.miniapp.Values as OldValues
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import kotlin.random.Random

/**
 * Compares the old core.miniapp package and the new core.engine.miniapp package
 * across 200+ seeded inputs using only their public interfaces.
 * Every difference asserted here is an intentional fix from chapter 9 ("Sure").
 */
class MiniAppOldNewTest {
    private val rng = Random(20261225)
    private val zone = ZoneOffset.UTC
    private val nowMs = 1_800_000_000_000L

    @Test
    fun oldNewReadOnlySqlMatchesAcrossSeededInputs() {
        val samples = listOf(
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
        val generated = (1..80).map { idx ->
            when (idx % 5) {
                0 -> "SELECT col_$idx FROM tbl_${rng.nextInt(10)} WHERE x = ${rng.nextInt(100)}"
                1 -> "SELECT col_$idx FROM tbl; DROP TABLE x"
                2 -> "UPDATE tbl SET a = $idx"
                3 -> "SELECT 'val_${rng.nextInt(999)}' FROM tbl"
                else -> "SELECT * FROM _ezer_table_$idx"
            }
        }
        for (sql in samples + generated) {
            val oldErr = OldReadOnlySql.check(sql)
            val newErr = ReadOnlySql.check(sql)
            assertEquals("SQL mismatch for: $sql", oldErr, newErr)
        }
    }

    @Test
    fun oldNewValuesMoneyMatchesAcrossSeededInputs() {
        val col = ColumnDecl(ColType.money)
        for (i in 1..100) {
            val cents = rng.nextLong(-1_000_000L, 1_000_000L)
            val raw = "${cents / 100}.${Math.abs(cents % 100).toString().padStart(2, '0')}"
            val oldDb = OldValues.toDb("m", col, JsonPrimitive(raw), nowMs, zone).getOrThrow()
            val newDb = Values.toDb("m", col, JsonPrimitive(raw), nowMs, zone)
            assertEquals("money toDb mismatch for $raw", oldDb, newDb)
            assertEquals("money fromDb mismatch for $cents", OldValues.fromDb(col, oldDb), Values.fromDb(col, newDb))
        }
    }

    @Test
    fun oldNewPathIssueOnlyDiffersForDoubleDotInsideName() {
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
                // Wanted fix #6: double dots inside a normal segment are allowed now.
                assertTrue("expected old to reject $p", oldBad)
                assertTrue("expected new to allow $p", !newBad)
            } else {
                assertEquals("pathIssue mismatch for $p", oldBad, newBad)
            }
        }
    }

    @Test
    fun oldNewPageValuesMatchesAcrossSeededInputs() {
        for (i in 1..50) {
            val token = "v_${rng.nextInt(10_000)}"
            val input = when (i % 4) {
                0 -> "ask ${OldPageValues.mark(token)} now"
                1 -> "open ${OldPageValues.OPEN}$token"
                2 -> "$token${OldPageValues.CLOSE} tail"
                else -> "plain $token text"
            }
            assertEquals("plain mismatch for $i", OldPageValues.plain(input), PageValues.plain(input))
            assertEquals("ownWords mismatch for $i", OldPageValues.ownWords(input), PageValues.ownWords(input))
            assertEquals("forModel mismatch for $i", OldPageValues.forModel(input), PageValues.forModel(input))
        }
    }

    @Test
    fun oldNewManifestAndResultsShowOnlyWantedFixes() {
        val emptyAgg = MiniAppManifest(
            name = "Agg",
            tables = mapOf("t" to TableDecl(mapOf("x" to ColumnDecl(ColType.number)))),
            actions = mapOf("s" to com.shlok.ezer.core.miniapp.ActionDecl(title = "S", kind = com.shlok.ezer.core.miniapp.ActionKind.aggregate, table = "t")),
        )
        // Wanted fix #2: new ManifestCheck rejects aggregate with zero outputs.
        assertTrue(OldManifestCheck.issues(emptyAgg, setOf("ui/index.html")).isEmpty())
        assertTrue(ManifestCheck.issues(emptyAgg, setOf("ui/index.html")).any { "aggregate" in it })

        val upperOrder = MiniAppManifest(
            name = "Ord",
            tables = mapOf("t" to TableDecl(mapOf("at" to ColumnDecl(ColType.time)))),
            actions = mapOf("q" to com.shlok.ezer.core.miniapp.ActionDecl(title = "Q", kind = com.shlok.ezer.core.miniapp.ActionKind.query, table = "t", orderBy = "at DESC")),
        )
        // Wanted fix #3: new ManifestCheck accepts uppercase ASC/DESC.
        assertTrue(OldManifestCheck.issues(upperOrder, setOf("ui/index.html")).isNotEmpty())
        assertTrue(ManifestCheck.issues(upperOrder, setOf("ui/index.html")).isEmpty())

        // Wanted fix #1: MiniAppResults maps four previously missing codes.
        for (code in listOf("not_declared", "needs_gesture", "busy", "ai_timeout")) {
            val r = com.shlok.ezer.core.miniapp.ActionResult.Rejected(code, "detail")
            val oldMsg = OldMiniAppResults.rejected("app-0001", r)["message"].toString()
            val newMsg = MiniAppResults.rejected(r).content["message"].toString()
            assertTrue("expected old generic rejection for $code: $oldMsg", "The mini app refused this:" in oldMsg)
            assertTrue("expected new specific rejection for $code: $newMsg", "The mini app refused this:" !in newMsg)
        }
    }
}
