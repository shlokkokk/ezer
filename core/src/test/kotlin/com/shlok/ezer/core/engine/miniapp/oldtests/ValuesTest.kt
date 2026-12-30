package com.shlok.ezer.core.engine.miniapp.oldtests

import com.shlok.ezer.core.miniapp.*
import com.shlok.ezer.core.engine.miniapp.Values

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ValuesTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    
    private val now = LocalDateTime.of(2026, 11, 30, 12, 0).atZone(zone).toInstant().toEpochMilli()

    private fun col(type: ColType, values: List<String> = emptyList(), default: JsonPrimitive? = null) =
        ColumnDecl(type = type, values = values, default = default)

    private fun to(type: ColType, v: kotlinx.serialization.json.JsonElement, name: String = "x", values: List<String> = emptyList()) =
        Values.toDb(name, col(type, values), v, now, zone)

    private fun failure(r: Result<Any?>): String = r.exceptionOrNull()?.message ?: error("expected failure, got ${r.getOrNull()}")

    
    @Test fun defaultDependsOnNowFollowsTheTimeAndDateKeywords() {
        fun depends(type: ColType, d: String) = Values.defaultDependsOnNow(col(type, default = JsonPrimitive(d)), zone)
        assertTrue(depends(ColType.time, "now"))
        assertTrue(depends(ColType.time, "today"))
        assertTrue(depends(ColType.date, "today"))
        assertEquals(false, depends(ColType.time, "2026-11-30T12:00"))
        assertEquals(false, depends(ColType.date, "2026-11-30"))
        assertEquals(false, depends(ColType.text, "now"))
        assertEquals(false, Values.defaultDependsOnNow(col(ColType.time), zone))
    }

    @Test fun moneyRoundsToFen() {
        assertEquals(3556L, to(ColType.money, JsonPrimitive(35.555)).getOrThrow())
        assertEquals(3500L, to(ColType.money, JsonPrimitive(35)).getOrThrow())
        assertEquals(3550L, to(ColType.money, JsonPrimitive("35.50")).getOrThrow())
        assertEquals(101L, to(ColType.money, JsonPrimitive(1.005)).getOrThrow())
        assertEquals(JsonPrimitive(35.56), Values.fromDb(col(ColType.money), 3556L))
        assertEquals("amount: expected a number", failure(to(ColType.money, JsonPrimitive("thirty"), "amount")))
    }

    
    @Test(timeout = 2_000) fun hugeExponentsFailFast() {
        listOf(ColType.money, ColType.time, ColType.ref, ColType.number).forEach { t ->
            assertTrue(t.name, to(t, JsonPrimitive("1e100000000")).isFailure)
            assertTrue(t.name, to(t, JsonPrimitive("-1e100000000")).isFailure)
        }
        assertEquals(0L, to(ColType.money, JsonPrimitive("1e-100000000")).getOrThrow())
        assertEquals(0L, to(ColType.time, JsonPrimitive("1e-100000000")).getOrThrow())
        assertTrue(to(ColType.ref, JsonPrimitive("1e-100000000")).isFailure)
        assertEquals(Long.MAX_VALUE, to(ColType.time, JsonPrimitive(Long.MAX_VALUE.toString())).getOrThrow())
        assertTrue(to(ColType.time, JsonPrimitive("9223372036854775808")).isFailure)
        assertEquals(1L, to(ColType.money, JsonPrimitive("0.005")).getOrThrow())
        assertEquals(0L, to(ColType.money, JsonPrimitive("0.004")).getOrThrow())
    }

    @Test fun timeAcceptsIsoAndNow() {
        assertEquals(now, to(ColType.time, JsonPrimitive("2026-11-30T12:00")).getOrThrow())
        assertEquals(now, to(ColType.time, JsonPrimitive("now")).getOrThrow())
        assertEquals(now, to(ColType.time, JsonPrimitive(now)).getOrThrow())
        assertEquals(now, to(ColType.time, JsonPrimitive("2026-11-30T04:00:00Z")).getOrThrow())
        assertEquals(JsonPrimitive(now), Values.fromDb(col(ColType.time), now))
        assertTrue(failure(to(ColType.time, JsonPrimitive("tomorrow"), "at")).startsWith("at: "))
    }

    
    @Test fun timeAcceptsADateAloneAsThatMidnight() {
        val midnight = LocalDateTime.of(2026, 12, 1, 0, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(midnight, to(ColType.time, JsonPrimitive("2026-12-01")).getOrThrow())
        assertEquals(now, to(ColType.time, JsonPrimitive("2026-11-30 12:00")).getOrThrow())
        assertTrue(to(ColType.time, JsonPrimitive("2026-02-30")).isFailure)
        val nine = LocalDateTime.of(2026, 11, 30, 9, 5).atZone(zone).toInstant().toEpochMilli()
        assertEquals(nine, to(ColType.time, JsonPrimitive("2026-11-30 9:05")).getOrThrow())
        assertEquals(nine, to(ColType.time, JsonPrimitive("2026-11-30T9:05")).getOrThrow())
        assertEquals(now, to(ColType.time, JsonPrimitive("2026-11-30T4:00:00Z")).getOrThrow())
        assertEquals("2026-11-30", to(ColType.date, JsonPrimitive("2026-11-30 9:05")).getOrThrow())
        val today = LocalDateTime.of(2026, 11, 30, 0, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(today, to(ColType.time, JsonPrimitive("today")).getOrThrow())
    }

    
    @Test fun dateAcceptsATimeAsItsLocalDay() {
        assertEquals("2026-11-30", to(ColType.date, JsonPrimitive("2026-11-30T23:30")).getOrThrow())
        assertEquals("2026-11-30", to(ColType.date, JsonPrimitive("2026-11-30 08:00")).getOrThrow())
        assertEquals("2026-12-01", to(ColType.date, JsonPrimitive("2026-11-30T16:30:00Z")).getOrThrow())
        assertTrue(Values.fromStored("day", col(ColType.date), "2026-11-30T08:00").isFailure)
    }

    @Test fun dateAcceptsToday() {
        assertEquals("2026-11-30", to(ColType.date, JsonPrimitive("today")).getOrThrow())
        assertEquals("2026-01-05", to(ColType.date, JsonPrimitive("2026-01-05")).getOrThrow())
        assertTrue(failure(to(ColType.date, JsonPrimitive("2026-1-5"), "day")).startsWith("day: "))
        assertTrue(failure(to(ColType.date, JsonPrimitive("2026-02-30"), "day")).startsWith("day: "))
        assertEquals(JsonPrimitive("2026-11-30"), Values.fromDb(col(ColType.date), "2026-11-30"))
    }

    @Test fun enumRejectsUnknown() {
        val values = listOf("Food", "Transport", "shopping", "Other")
        assertEquals("Food", to(ColType.enum, JsonPrimitive("Food"), "category", values).getOrThrow())
        val msg = failure(to(ColType.enum, JsonPrimitive("Snacks"), "category", values))
        assertTrue(msg, msg.contains("category"))
    }

    @Test fun boolAcceptsTrueFalseZeroOne() {
        assertEquals(1L, to(ColType.bool, JsonPrimitive(true)).getOrThrow())
        assertEquals(0L, to(ColType.bool, JsonPrimitive(false)).getOrThrow())
        assertEquals(1L, to(ColType.bool, JsonPrimitive(1)).getOrThrow())
        assertEquals(0L, to(ColType.bool, JsonPrimitive(0)).getOrThrow())
        assertTrue(to(ColType.bool, JsonPrimitive(2)).isFailure)
        assertEquals(JsonPrimitive(true), Values.fromDb(col(ColType.bool), 1L))
    }

    @Test fun refNeedsAnInteger() {
        assertEquals(7L, to(ColType.ref, JsonPrimitive(7)).getOrThrow())
        assertTrue(to(ColType.ref, JsonPrimitive(7.5)).isFailure)
        assertTrue(to(ColType.ref, JsonPrimitive("abc")).isFailure)
    }

    @Test fun jsonStoresCompactText() {
        val v = buildJsonObject { put("a", 1); put("b", JsonArray(listOf(JsonPrimitive("x")))) }
        assertEquals("""{"a":1,"b":["x"]}""", to(ColType.json, v).getOrThrow())
        assertEquals(v, Values.fromDb(col(ColType.json), """{"a":1,"b":["x"]}"""))
    }

    @Test fun numberAndText() {
        assertEquals(2.5, to(ColType.number, JsonPrimitive(2.5)).getOrThrow())
        assertEquals("amount: expected a number", failure(to(ColType.number, JsonPrimitive(true), "amount")))
        assertEquals("123", to(ColType.text, JsonPrimitive(123)).getOrThrow())
        assertTrue(to(ColType.text, buildJsonObject { }).isFailure)
    }

    @Test fun fileMustBeRelative() {
        assertEquals("a/b.jpg", to(ColType.file, JsonPrimitive("a/b.jpg")).getOrThrow())
        assertTrue(to(ColType.file, JsonPrimitive("../app.db")).isFailure)
        assertTrue(to(ColType.file, JsonPrimitive("/etc/passwd")).isFailure)
    }

    @Test fun nullStaysNull() {
        ColType.entries.forEach { t ->
            assertNull(t.name, to(t, JsonNull).getOrThrow())
            assertEquals(t.name, JsonNull, Values.fromDb(col(t), null))
        }
    }

    @Test fun defaultOfConvertsDeclaredDefault() {
        assertEquals(now, Values.defaultOf(col(ColType.time, default = JsonPrimitive("now")), now))
        assertEquals("Other", Values.defaultOf(col(ColType.enum, listOf("Food", "Other"), JsonPrimitive("Other")), now))
        assertEquals(0L, Values.defaultOf(col(ColType.bool, default = JsonPrimitive(false)), now))
        assertNull(Values.defaultOf(col(ColType.text), now))
        assertThrows(IllegalArgumentException::class.java) {
            Values.defaultOf(col(ColType.enum, listOf("Food"), JsonPrimitive("Other")), now)
        }
    }
}
