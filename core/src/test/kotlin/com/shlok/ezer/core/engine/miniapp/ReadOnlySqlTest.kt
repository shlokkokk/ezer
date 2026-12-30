package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.JdbcOpener
import com.shlok.ezer.core.miniapp.ActionResult
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadOnlySqlTest {
    @Test
    fun allowsSelectAndWith() {
        assertNull(ReadOnlySql.check("SELECT * FROM items"))
        assertNull(ReadOnlySql.check("SELECT a FROM items WHERE note = 'it''s; DROP TABLE x';"))
        assertNull(ReadOnlySql.check("WITH c AS (SELECT 1 AS n) SELECT * FROM c"))
    }

    @Test
    fun blocksDangerousQueries() {
        assertEquals("multiple_statements", ReadOnlySql.check("SELECT 1; SELECT 2"))
        assertEquals("not_select", ReadOnlySql.check("DELETE FROM items"))
        assertEquals("not_select", ReadOnlySql.check("SELECT 'unterminated"))
        assertEquals("not_select", ReadOnlySql.check("/* unterminated SELECT 1"))
        assertEquals("forbidden_keyword", ReadOnlySql.check("WITH x AS (SELECT 1) DELETE FROM items"))
        assertEquals("internal_table", ReadOnlySql.check("SELECT * FROM _ezer_log"))
        assertEquals("internal_table", ReadOnlySql.check("SELECT * FROM _ezer_meta"))
    }

    @Test
    fun keepsStrictEzerSubstringCheck() {
        assertEquals("internal_table", ReadOnlySql.check("SELECT 'my_ezer_app'"))
        assertEquals("internal_table", ReadOnlySql.check("SELECT * FROM pragma_table_info('_ezer_log')"))
    }

    @Test
    fun renderTruncatesRowsAndLongCells() {
        val longText = "x".repeat(300)
        val rows = ActionResult.Rows(
            columns = listOf("id", "note"),
            rows = (1..10).map { listOf(JsonPrimitive(it), JsonPrimitive("$it-$longText")) },
            total = 15,
        )
        val rendered = ReadOnlySql.render(rows, maxRows = 3, maxTokens = 2000)
        assertEquals(3, rendered.shown)
        assertEquals(15, rendered.total)
        assertTrue(rendered.truncated)
        assertTrue("…" in rendered.text)
    }
}
