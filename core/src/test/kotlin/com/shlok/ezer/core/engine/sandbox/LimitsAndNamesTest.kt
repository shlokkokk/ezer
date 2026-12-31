package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.cap.sandbox.SandboxGuard
import com.shlok.ezer.core.cap.sandbox.ShareRules
import com.shlok.ezer.core.engine.workspace.WorkspacePaths
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.safety.guard.GuardVerdict
import com.shlok.ezer.core.safety.guard.OffScreenGuard
import com.shlok.ezer.core.safety.guard.Severity
import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LimitsAndNamesTest {
    private fun json(s: String) = Json.parseToJsonElement(s).jsonObject
    private fun OffScreenGuard.cap(args: String, tool: String = "run_command") = json(capTimeout(Part.ToolCall("1", tool, args), json(args)).argsJson)

    @Test fun theSameFailureWarnsAtThreeAndStopsAtFive() {
        val g = CommandLimits()
        val bad = json("""{"ok":false,"durationMs":5}""")
        fun fails(args: String) = g.result("run_command", json(args), bad).map { it.severity }
        assertEquals(listOf(0, 0, 1, 1, 1), List(5) { fails("""{"command":"x","reason":"$it"}""").size })
        assertEquals(Severity.Stop, g.stop!!.severity)
        val h = CommandLimits()
        repeat(4) { h.result("run_command", json("""{"command":"x"}"""), bad) }
        h.result("run_command", json("""{"command":"x"}"""), json("""{"ok":true}"""))
        repeat(2) { assertEquals(0, h.result("run_command", json("""{"command":"x"}"""), bad).size) }
        repeat(9) { h.result("read_file", json("""{"path":"x"}"""), bad) }
        assertNull(h.stop)
    }

    @Test fun theTimeOfATaskIsShared() {
        val g = CommandLimits(100_000)
        g.result("run_command", json("""{"command":"a"}"""), json("""{"ok":true,"durationMs":70000}"""))
        assertEquals("30", g.cap("""{"command":"b"}""")["timeoutSec"].toString())
        assertEquals("30", g.cap("""{"command":"b","timeoutSec":600}""")["timeoutSec"].toString())
        for (wrong in listOf("\"50\"", "700", "0", "[1]", "1.5")) assertEquals(wrong, json("""{"timeoutSec":$wrong}"""), g.cap("""{"timeoutSec":$wrong}"""))
        assertNull(g.exhausted("run_command"))
        g.result("run_bundled_script", json("{}"), json("""{"ok":false,"durationMs":30000}"""))
        assertNotNull(g.exhausted("run_command")); assertNull(g.exhausted("read_file"))
        assertEquals("1", g.cap("""{"command":"b"}""")["timeoutSec"].toString())
    }

    /** All but the words of the hint. */
    private fun plain(v: GuardVerdict) = v.copy(evidence = JsonObject(v.evidence.mapValues { (k, e) -> if (k == "hint") JsonPrimitive("") else e }))

    @Test fun oldAndNewLimitsDecideTheSame() {
        val random = Random(3)
        repeat(300) { round ->
            val old = SandboxGuard(60_000); val new = CommandLimits(60_000)
            repeat(20) {
                val tool = listOf("run_command", "run_command", "run_bundled_script", "read_file").random(random)
                val args = listOf("""{"command":"a"}""", """{"command":"a","timeoutSec":30}""", """{"command":"a","timeoutSec":"9"}""", """{"command":"b","timeoutSec":600,"reason":"r"}""", """{"command":"b","timeoutSec":601}""").random(random)
                val result = json(listOf("""{"ok":false,"durationMs":900}""", """{"ok":false,"error":"x"}""", """{"ok":false,"durationMs":4000}""", """{"ok":true,"durationMs":9000}""").let { if (random.nextInt(5) == 0) it[3] else it[random.nextInt(3)] })
                assertEquals("round $round", old.cap(args, tool), new.cap(args, tool))
                assertEquals("round $round", old.exhausted(tool)?.get("error"), new.exhausted(tool)?.get("error"))
                assertEquals("round $round", old.exhausted(tool)?.get("recoverable"), new.exhausted(tool)?.get("recoverable"))
                assertEquals("round $round", old.result(tool, json(args), result).map(::plain), new.result(tool, json(args), result).map(::plain))
                assertEquals("round $round", old.stop?.let(::plain), new.stop?.let(::plain))
            }
        }
    }

    @Test fun namesAreCutAtWholeCharactersAndKeepTheirEnding() {
        assertEquals("abc.d", FileNames.fit("abcdefgh.d", maxChars = 5))
        assertEquals("ä.gz", FileNames.fit("ää.tar.gz", maxBytes = 5))
        assertEquals(240, FileNames.fit("n".repeat(300)).length)
        assertEquals("n".repeat(240), FileNames.fit("n".repeat(300) + "." + "e".repeat(40)))
    }

    @Test fun oldAndNewNamesAreTheSame() {
        val random = Random(5)
        val parts = listOf("a", "ä", "€", "😀", ".", ".txt", " ", "\u202E", "/", "\\", "\n", "\u2028", "n".repeat(60), "." + "e".repeat(40))
        repeat(3000) {
            val name = List(random.nextInt(0, 9)) { parts.random(random) }.joinToString("")
            val bytes = random.nextInt(40, 260); val chars = random.nextInt(40, 200)
            val old = ShareRules.fitName(name, bytes); val new = FileNames.fit(name, bytes)
            // The old one counts some characters too small and can end over the limit.
            if (old.toByteArray().size <= bytes) assertEquals("[$name] $bytes", old, new)
            assertTrue("[$name] $bytes", new.toByteArray().size <= bytes)
            val oldShort = ShareRules.fitName(name, maxChars = chars); val short = FileNames.fit(name, maxChars = chars)
            if (oldShort.length <= chars) assertEquals("[$name] $chars", oldShort, short)
            assertTrue("[$name] $chars", short.length <= chars)
            assertEquals("[$name]", ShareRules.plainName(name), WorkspacePaths.plainName(name))
        }
    }
}
