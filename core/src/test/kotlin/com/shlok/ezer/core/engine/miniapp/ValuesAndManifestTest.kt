package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.JdbcOpener
import com.shlok.ezer.core.miniapp.ActionDecl
import com.shlok.ezer.core.miniapp.ActionKind
import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import com.shlok.ezer.core.miniapp.FeedDecl
import com.shlok.ezer.core.miniapp.FeedOn
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.NotificationOn
import com.shlok.ezer.core.miniapp.TableDecl
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class ValuesAndManifestTest {
    private val zone = ZoneOffset.UTC
    private val nowMs = 1_800_000_000_000L

    @Test
    fun moneyRoundingAndOverflow() {
        val col = ColumnDecl(ColType.money)
        assertEquals(1L, Values.toDb("amt", col, JsonPrimitive("0.005"), nowMs, zone).getOrThrow())
        assertEquals(1250L, Values.toDb("amt", col, JsonPrimitive(12.5), nowMs, zone).getOrThrow())
        assertEquals(12.5, (Values.fromDb(col, 1250L) as JsonPrimitive).content.toDouble(), 0.0001)

        val tooBig = Values.toDb("amt", col, JsonPrimitive("12345678901234567890.00"), nowMs, zone)
        assertTrue(tooBig.isFailure)
    }

    @Test
    fun boolTimeDateFileRoundTrip() {
        assertEquals(1L, Values.toDb("b", ColumnDecl(ColType.bool), JsonPrimitive("true"), nowMs, zone).getOrThrow())
        assertEquals(0L, Values.toDb("b", ColumnDecl(ColType.bool), JsonPrimitive("0"), nowMs, zone).getOrThrow())
        assertEquals(nowMs, Values.toDb("t", ColumnDecl(ColType.time), JsonPrimitive("now"), nowMs, zone).getOrThrow())
        assertTrue(Values.defaultDependsOnNow(ColumnDecl(ColType.time, default = JsonPrimitive("now")), zone))
        assertTrue(Values.defaultDependsOnNow(ColumnDecl(ColType.date, default = JsonPrimitive("today")), zone))
        assertFalse(Values.defaultDependsOnNow(ColumnDecl(ColType.text, default = JsonPrimitive("now")), zone))
        assertEquals("a/b.png", Values.toDb("f", ColumnDecl(ColType.file), JsonPrimitive("a/b.png"), nowMs, zone).getOrThrow())
        assertTrue(Values.toDb("f", ColumnDecl(ColType.file), JsonPrimitive("../evil"), nowMs, zone).isFailure)
    }

    @Test
    fun manifestCheckRejectsEmptyAggregate() {
        val m = MiniAppManifest(
            name = "Agg",
            tables = mapOf("items" to TableDecl(mapOf("val" to ColumnDecl(ColType.number)))),
            actions = mapOf("stats" to ActionDecl(title = "Stats", kind = ActionKind.aggregate, table = "items")),
        )
        val issues = ManifestCheck.issues(m, setOf("ui/index.html"))
        assertTrue("Expected empty aggregate rejection, got: $issues", issues.any { "aggregate" in it })
    }

    @Test
    fun manifestCheckAcceptsUppercaseOrderBy() {
        val m = MiniAppManifest(
            name = "List",
            tables = mapOf("items" to TableDecl(mapOf("at" to ColumnDecl(ColType.time)))),
            actions = mapOf("list" to ActionDecl(title = "List", kind = ActionKind.query, table = "items", orderBy = "at DESC")),
        )
        val issues = ManifestCheck.issues(m, setOf("ui/index.html"))
        assertTrue("Expected no issues for uppercase DESC, got: $issues", issues.isEmpty())
    }

    @Test
    fun manifestCheckNotificationUpdateRequiresIdInFill() {
        val m = MiniAppManifest(
            name = "Notice",
            tables = mapOf("items" to TableDecl(mapOf("name" to ColumnDecl(ColType.text)))),
            actions = mapOf("upd" to ActionDecl(title = "Upd", kind = ActionKind.update, table = "items")),
            feeds = listOf(
                FeedDecl(
                    id = "f1",
                    title = "F1",
                    on = FeedOn(notification = NotificationOn(match = "hi (?<name>\\w+)")),
                    then = "upd",
                ),
            ),
        )
        val issues = ManifestCheck.issues(m, setOf("ui/index.html"))
        assertTrue(issues.any { "_id" in it })
    }

    @Test
    fun miniAppResultsMapsAllFourPreviouslyMissingCodes() {
        for (code in listOf("not_declared", "needs_gesture", "busy", "ai_timeout")) {
            assertTrue("missing REJECTIONS entry for $code", code in MiniAppResults.REJECTIONS)
            val msg = MiniAppResults.messageFor("a", ActionResult.Rejected(code, "detail-$code"))
            assertTrue("message for $code should include detail: $msg", "detail-$code" in msg)
            assertFalse("message for $code should not fall back to generic: $msg", msg.startsWith("The mini app refused this:"))
        }
    }
}
