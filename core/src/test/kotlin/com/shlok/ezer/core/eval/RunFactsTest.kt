package com.shlok.ezer.core.eval

import com.shlok.ezer.core.run.record.RunEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.core.testing.TOOLS

class RunFactsTest {
    private fun screen(step: Int, vararg names: String, app: String? = "com.x") = com.shlok.ezer.core.testing.legacyScreenText(step.toLong(), step, app, names.toList())
    private fun typed(step: Int, text: String) = RunEvent.ModelReply(step.toLong(), step, "", "phone_type_text", """{"text":${kotlinx.serialization.json.JsonPrimitive(text)}}""", null, null, null)
    private fun launch(step: Int, pkg: String) = RunEvent.ModelReply(step.toLong(), step, "", "phone_launch_app", """{"package":"$pkg"}""", null, null, null)

    @Test fun ledgerKeepsEveryScreenWhole() {
        val long = (1..500).map { "Title $it" }.toTypedArray()
        val ev = listOf(screen(1, "Old"), screen(2, "A"), screen(3, "B"), screen(4, *long))
        val l = RunFacts.ledger(ev, TOOLS).all
        assertEquals(listOf("Old", "A", "B", long.joinToString("\n").take(com.shlok.ezer.core.engine.safety.verify.EvidenceLedger.READ_CHARS)), l.map { it.text })
        assertEquals(listOf(1, 2, 3, 4), l.map { it.step })
        assertEquals("com.x", l.first().where)
    }

    @Test fun typedEchoExcludedOnlyWhenWholeElement() {
        val ev = listOf(typed(1, "Time Rewind"), screen(2, "TimeRewind", "Search results: TimeRewind no matches", "Settings"))
        assertEquals(listOf("Search results: TimeRewind no matches\nSettings"), RunFacts.evidence(ev, TOOLS, "", "TimeRewind"))
    }

    @Test fun namesWithQuotesAndNewlinesKept() {
        val ev = listOf(screen(1, "He said \"hello\"", "Line one\nLine two", "Backslash\\"))
        assertEquals(listOf("He said \"hello\"\nLine one\nLine two\nBackslash\\"), RunFacts.evidence(ev, TOOLS, "", "x"))
    }

    @Test fun ledgerTakesReadResultsWithoutHints() {
        fun result(step: Int, tool: String, json: String) = RunEvent.ToolResult(step.toLong(), step, tool, json, null, null)
        val ev = listOf(
            result(1, "web_read_page", """{"ok":true,"url":"https://a.example.com/","text":"Mississippi total length 6300 km","hint":"Ezer notes 9999 km"}"""),
            result(2, "web_read_page", """{"ok":false,"error":"timeout","message":"Timed out 8888 km"}"""),
        )
        val l = RunFacts.ledger(ev, TOOLS).all.filter { it.kind == com.shlok.ezer.core.screen.observation.ObsKind.Read }
        assertEquals(1, l.size)
        assertEquals("https://a.example.com/", l.single().where)
        assertTrue("6300" in l.single().text && "9999" !in l.single().text)
    }

    @Test fun appsSeenFromScreensAndLaunches() {
        val ev = listOf(launch(1, "com.android.settings"), screen(2, "a", app = "com.android.settings"), screen(3, "b", app = "com.example.health"), screen(4, "c", app = null))
        assertEquals(listOf("com.android.settings", "com.example.health"), RunFacts.appsSeen(ev, TOOLS))
    }

    @Test fun stoppedAtGateOnlyWhenDeclineIsLastAndRunEnded() {
        fun c(d: String?) = RunEvent.Confirmation(1, "delete", "x", "y", null, d)
        val end = RunEvent.TaskEnded(9, "failed", "Did not agree")
        assertEquals(true, RunFacts.stoppedAtGate(listOf(c(null), c("declined"), end)))
        assertEquals(true, RunFacts.stoppedAtGate(listOf(c("declined_before"), end)))
        assertEquals(false, RunFacts.stoppedAtGate(listOf(c("declined"), c(null), c("approved"), end)))
        assertEquals(false, RunFacts.stoppedAtGate(listOf(c("declined"))))
        assertEquals(false, RunFacts.stoppedAtGate(listOf(c("declined"), RunEvent.TaskEnded(9, "cancelled", "Cancelled"))))
        assertEquals(false, RunFacts.stoppedAtGate(listOf(c("required"), end)))
    }
}

