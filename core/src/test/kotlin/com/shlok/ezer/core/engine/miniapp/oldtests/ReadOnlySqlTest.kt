package com.shlok.ezer.core.engine.miniapp.oldtests

import com.shlok.ezer.core.miniapp.*
import com.shlok.ezer.core.engine.miniapp.ReadOnlySql
import com.shlok.ezer.core.engine.miniapp.only

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadOnlySqlTest {
    @Test fun plainSelectPasses() {
        assertNull(ReadOnlySql.check("SELECT * FROM expense"))
        assertNull(ReadOnlySql.check("  select date, sum(amount) from expense group by date;  "))
        assertNull(ReadOnlySql.check("SELECT 1; -- trailing comment"))
        assertNull(ReadOnlySql.check("SELECT is_deleted, updated_at, created_by FROM t"))
    }

    @Test fun withSelectPasses() {
        assertNull(ReadOnlySql.check("WITH m AS (SELECT date, amount FROM expense) SELECT max(amount) FROM m"))
        assertNull(ReadOnlySql.check("with recursive n(x) as (select 1 union all select x + 1 from n where x < 5) select x from n"))
    }

    @Test fun hiddenStatementsAreRejected() {
        assertNull(ReadOnlySql.check("SELECT 'a;b'"))
        assertEquals("multiple_statements", ReadOnlySql.check("SELECT 'x'; DROP TABLE t"))
        assertNull(ReadOnlySql.check("SELECT 1 /* ; DELETE */"))
        assertEquals("forbidden_keyword", ReadOnlySql.check("WITH x AS (DELETE FROM t RETURNING *) SELECT * FROM x"))
        assertNull(ReadOnlySql.check("SELECT 'it''s; DROP TABLE t'"))
        assertEquals("multiple_statements", ReadOnlySql.check("SELECT 'it''s'; DELETE FROM t"))
        assertNull(ReadOnlySql.check("SELECT \"a;b\", \"delete\" FROM t"))
        assertNull(ReadOnlySql.check("SELECT \"it's\", 'say \"hi\"' FROM t"))
        assertEquals("multiple_statements", ReadOnlySql.check("SELECT 1 -- ok\n; DROP TABLE t"))
        assertNull(ReadOnlySql.check("SELECT 1 -- ; DROP TABLE t"))
        assertEquals("not_select", ReadOnlySql.check("SELECT 'abc"))
        assertEquals("not_select", ReadOnlySql.check("SELECT 'it''s"))
        assertEquals("not_select", ReadOnlySql.check("SELECT \"abc FROM t"))
        assertEquals("not_select", ReadOnlySql.check("SELECT 1 /* ; DELETE FROM t"))
    }

    @Test fun nonSelectIsRejected() {
        assertEquals("not_select", ReadOnlySql.check(""))
        assertEquals("not_select", ReadOnlySql.check("  ;  "))
        assertEquals("not_select", ReadOnlySql.check("-- only a comment"))
        assertEquals("not_select", ReadOnlySql.check("DELETE FROM t"))
        assertEquals("not_select", ReadOnlySql.check("PRAGMA table_info(t)"))
        assertEquals("not_select", ReadOnlySql.check("/* x */ VALUES (1)"))
        assertEquals("not_select", ReadOnlySql.check("SELECTX 1"))
        assertEquals("forbidden_keyword", ReadOnlySql.check("SELECT * FROM t WHERE 1 = (PRAGMA user_version)"))
        assertEquals("forbidden_keyword", ReadOnlySql.check("select 1 from t where exists (attach database 'x' as y)"))
        assertEquals("forbidden_keyword", ReadOnlySql.check("SELECT 1\nUNION ALL\nInsert INTO t VALUES (1)"))
    }

    @Test fun internalTableIsRejected() {
        assertEquals("internal_table", ReadOnlySql.check("SELECT * FROM _ezer_log"))
        assertEquals("internal_table", ReadOnlySql.check("SELECT * FROM _EZER_META"))
        assertEquals("internal_table", ReadOnlySql.check("SELECT * FROM \"_ezer_log\""))
        assertEquals("internal_table", ReadOnlySql.check("SELECT * FROM '_ezer_log'"))
        assertEquals("internal_table", ReadOnlySql.check("SELECT * FROM main.'_Ezer_Log'"))
        assertEquals("internal_table", ReadOnlySql.check("SELECT name FROM pragma_table_info('_ezer_log')"))
        assertNull(ReadOnlySql.check("SELECT amount /* _ezer_meta */ FROM expense -- _ezer_log"))
    }

    private fun rows(columns: List<String>, data: List<List<JsonElement>>, total: Int = data.size) =
        ActionResult.Rows(columns, data, total)

    @Test fun renderShowsHeaderAndValues() {
        val obj = buildJsonObject { put("a", 1) }
        val r = ReadOnlySql.render(
            rows(
                listOf("name", "amount", "note", "tags"),
                listOf(
                    listOf(JsonPrimitive("Lunch"), JsonPrimitive(23.5), JsonNull, JsonArray(listOf(JsonPrimitive("x")))),
                    listOf(JsonPrimitive("Book"), JsonPrimitive(true), JsonPrimitive("Line one\nLine two"), obj),
                ),
            ),
        )
        assertEquals(
            "name | amount | note | tags\n" +
                "Lunch | 23.5 |  | [\"x\"]\n" +
                "Book | true | Line one\\nLine two | {\"a\":1}",
            r.text,
        )
        assertEquals(2, r.shown)
        assertEquals(2, r.total)
        assertFalse(r.truncated)
    }

    @Test fun renderClipsLongValues() {
        val r = ReadOnlySql.render(rows(listOf("v"), listOf(listOf(JsonPrimitive("a".repeat(300))))))
        assertEquals("v\n" + "a".repeat(200) + "…", r.text)
    }

    @Test fun renderTruncatesByRowsAndTotal() {
        val data = (1..80).map { listOf(JsonPrimitive(it)) }
        val r = ReadOnlySql.render(rows(listOf("n"), data, total = 120))
        assertEquals(50, r.shown)
        assertEquals(120, r.total)
        assertTrue(r.truncated)
        assertEquals(51, r.text.lines().size)
        val partial = ReadOnlySql.render(rows(listOf("n"), data.take(3), total = 10))
        assertEquals(3, partial.shown)
        assertTrue(partial.truncated)
    }

    @Test fun renderTruncatesByTokens() {
        val data = (1..200).map { i -> listOf(JsonPrimitive(i), JsonPrimitive("A very long note text".repeat(25))) }
        val r = ReadOnlySql.render(rows(listOf("n", "note"), data))
        assertTrue(r.truncated)
        assertTrue(r.shown < 50)
        assertTrue(r.shown > 0)
        assertEquals(200, r.total)
        assertEquals(r.shown + 1, r.text.lines().size)
        assertTrue(com.shlok.ezer.core.engine.model.TokenEstimate.of(r.text) <= 2_000)
    }
}
