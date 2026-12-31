package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.screen.observation.InputHints
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.tool.FormerArgError
import com.shlok.ezer.core.tool.FormerArgs
import com.shlok.ezer.core.tool.FormerEvidenceLog
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import kotlin.random.Random
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The arguments of a call and the evidence of a task, in the former and the present version. */
class ArgsOldNewTest {
    private val keys = listOf("a", "b", "ref", "snapshotId", "reason", "stranger")
    private val texts = listOf("", " ", "x", " ab ", "@e3", "@v2", "@e0", "@e12x", "@x1", "5", " 7 ", "-1", "999", "1000", "2.5", "1e3", "NaN", "Infinity", "1e999", "true", " FALSE ", "yes", "0x10", "5f", "é".repeat(9))

    private fun leaf(r: Random): JsonElement = when (r.nextInt(6)) {
        0 -> JsonNull
        1 -> JsonPrimitive(r.nextBoolean())
        2 -> JsonPrimitive(listOf(0, 1, -1, 3, 999, 1000, Int.MAX_VALUE).random(r))
        3 -> JsonPrimitive(listOf(0.5, 2.0, 999.4, 999.5, 3e9, -0.4, 1.0E300).random(r))
        else -> JsonPrimitive(texts.random(r))
    }

    private fun value(r: Random): JsonElement = when (r.nextInt(9)) {
        0 -> JsonObject(mapOf("k" to leaf(r)))
        1, 2 -> JsonArray(List(r.nextInt(4)) { leaf(r) })
        3 -> JsonArray(listOf(JsonPrimitive(r.nextInt(-20, 1100)), JsonPrimitive(r.nextInt(0, 1100))))
        else -> leaf(r)
    }

    private fun said(read: () -> Any?): String = try { "= ${read()}" } catch (e: ArgError) { "! ${e.field} / ${e.message}" } catch (e: FormerArgError) { "! ${e.field} / ${e.message}" }

    @Test fun argumentsAreReadAndRefusedAsBefore() {
        var good = 0
        var bad = 0
        repeat(60_000) { seed ->
            val r = Random(seed)
            val known = keys.dropLast(1).filter { r.nextInt(4) > 0 }
            val tool = ToolDef("tool", "does it", known.associateWith { JsonObject(emptyMap()) }, known.filter { r.nextInt(5) == 0 })
            val o = JsonObject((known.filter { r.nextInt(5) > 0 } + if (r.nextInt(20) == 0) listOf("stranger") else emptyList()).associateWith { value(r) })
            val min = r.nextInt(0, 3)
            val max = min + r.nextInt(0, 5)
            val k = keys.random(r)
            val eye = r.nextBoolean()
            fun old(read: FormerArgs.() -> Any?) = said { FormerArgs(tool, o).read() }
            fun new(read: Args.() -> Any?) = said { Args(tool, o).read() }
            val pairs = listOf(
                old { str(k) } to new { str(k) }, old { str(k, min, max) } to new { str(k, min, max) }, old { number(k) } to new { number(k) },
                old { int(k, min, max) } to new { int(k, min, max) }, old { int(k, 0, Int.MAX_VALUE) } to new { int(k, 0, Int.MAX_VALUE) },
                old { coord(k) } to new { coord(k) }, old { strList(k, min, max, 5) } to new { strList(k, min, max, 5) }, old { intList(k, min, max) } to new { intList(k, min, max) },
                old { bool(k, eye) } to new { bool(k, eye) }, old { obj(k) } to new { obj(k) }, old { arr(k) } to new { arr(k) }, old { ref(eye) } to new { ref(eye) },
            )
            pairs.forEachIndexed { i, (a, b) -> assertEquals("$seed reader $i of $k in $o", a, b); if (a[0] == '=' && a != "= null") good++ else if (a[0] == '!') bad++ }
        }
        assertTrue("$good $bad", good > 50_000 && bad > 50_000)
    }

    private fun said(l: EvidenceLog) = listOf(l.recentReads, l.actionLog, l.userFacts, l.takeovers, l.ledger.all).toString()
    private fun said(l: FormerEvidenceLog) = listOf(l.recentReads, l.actionLog, l.userFacts, l.takeovers, l.ledger.all).toString()

    @Test fun aTaskLeavesTheSameEvidence() {
        repeat(400) { seed ->
            val r = Random(seed)
            var now = 0L
            val old = FormerEvidenceLog { now }
            val new = EvidenceLog { now }
            repeat(r.nextInt(5, 60)) { n ->
                now += r.nextLong(5_000)
                old.step = n; new.step = n
                val text = "w$n " + "text ".repeat(if (r.nextInt(8) == 0) r.nextInt(3_000) else r.nextInt(5))
                when (r.nextInt(6)) {
                    0, 1 -> Observation(ObsKind.entries.random(r), text, inputs = InputHints(emptyList()).takeIf { r.nextBoolean() }).let { assertEquals(old.observe(it).toString(), new.observe(it).toString()) }
                    2 -> { old.noteTyped(text); new.noteTyped(text) }
                    3 -> { old.noteTakeover(text); new.noteTakeover(text) }
                    else -> {
                        val content = JsonObject(buildMap { if (r.nextBoolean()) put("ok", JsonPrimitive(r.nextBoolean())); if (r.nextBoolean()) put("error", JsonPrimitive("no_$n")); if (r.nextBoolean()) put("exitCode", JsonPrimitive(n)) })
                        val e = ToolExecution(content, changed = listOf(null, true, false).random(r))
                        val target = listOf(null, "short", text).random(r)
                        val typed = listOf(null, "said").random(r)
                        val wide = r.nextBoolean()
                        old.logAction("$n.", "tap", target, typed, e, wide)
                        new.logAction("$n.", "tap", target, typed, e, wide)
                    }
                }
                assertEquals("$seed step $n", said(old), said(new))
            }
        }
    }

    /** Before, an emoji at the edge was cut in two. */
    @Test fun aTargetIsCutBetweenSigns() {
        val log = EvidenceLog()
        log.logAction("1.", "tap", "a".repeat(39) + "😀", null, ToolExecution(JsonObject(mapOf("ok" to JsonPrimitive(true)))), wide = false)
        assertEquals("1. tap(${"a".repeat(39)}) applied", log.actionLog.single())
    }
}
