package com.shlok.ezer.core.run.record

import com.shlok.ezer.core.engine.assembly.knownTools
import com.shlok.ezer.core.run.record.Receipt.Kind
import com.shlok.ezer.core.run.record.Receipt.Result
import com.shlok.ezer.core.run.record.Receipt.Undo
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.PlaceKind
import com.shlok.ezer.core.tool.Verb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiptTest {
    private val tools = knownTools()
    private val chat = Place(PlaceKind.App, "com.whatsapp")
    private var clock = 0L

    private fun seen(p: Place) = RunEvent.Observed(++clock, 1, "text", kind = "read", place = p)
    private fun allowed(step: Int, action: String = "send", risk: String = "Irreversible", tool: String = "phone_tap", payment: Boolean = false, decision: String = "allowed") =
        RunEvent.Approval(++clock, step, "model", tool, action, "Send", risk, payment, decision)
    private fun result(step: Int, tool: String = "phone_tap", json: String = """{"ok":true}""", changed: Boolean? = true) =
        RunEvent.ToolResult(++clock, step, tool, json, changed, null)

    private fun of(vararg e: RunEvent) = Receipt.of(e.toList(), tools)
    private fun name(verb: Verb) = tools.nameOf(verb)!!

    @Test fun aSentMessageSaysWhereAndToWhom() {
        val r = of(seen(chat), RunEvent.Confirmation(++clock, "send", "Nora", "hello", null, "approved"), allowed(1), result(1))
        val line = r.lines.single()
        assertEquals(listOf(Kind.Sent, Result.Done, "Nora", chat), listOf(line.kind, line.result, line.to, line.place))
        assertNull("nobody can take back a message", line.undo)
        assertEquals(listOf(chat), r.opened)
    }

    @Test fun allowedIsNotDone() {
        assertEquals(Result.Failed, of(allowed(1), result(1, json = """{"ok":false,"error":"x"}""")).lines.single().result)
        assertEquals(Result.Failed, of(allowed(1), result(1, json = """{"ok": false,"error":"cut in the mid""")).lines.single().result)
        assertEquals(Result.Unsure, of(allowed(1), result(1, changed = false)).lines.single().result)
        assertEquals("stopped before the result came", Result.Unsure, of(allowed(1)).lines.single().result)
    }

    @Test fun theNameOfAnEarlierMessageIsNotUsedForTheNext() {
        val r = of(RunEvent.Confirmation(++clock, "send", "Nora", null, null, "approved"), allowed(1), result(1), allowed(2), result(2))
        assertEquals(listOf("Nora", null), r.lines.map { it.to })
    }

    @Test fun aNoIsShown() {
        val r = of(RunEvent.Confirmation(++clock, "delete", "Photo", null, null, "declined"), allowed(2, action = "pay", decision = "denied", payment = true))
        assertEquals(listOf(Kind.Deleted to Result.Refused, Kind.Paid to Result.Refused), r.lines.map { it.kind to it.result })
    }

    @Test fun readingAndTappingAreNoLines() {
        assertTrue(of(result(1), result(2, name(Verb.Observe)), allowed(3, risk = "Change"), result(3)).lines.isEmpty())
        assertTrue(of().empty)
    }

    @Test fun onlyWhatCanBeTakenBackOffersIt() {
        val memory = name(Verb.MemorySave)
        val plan = name(Verb.ScheduleTask)
        fun undo(tool: String, json: String) = of(result(1, tool, json, null)).lines.singleOrNull()?.undo
        assertEquals(Undo.Memory("m1"), undo(memory, """{"ok":true,"id":"m1","kind":"fact"}"""))
        assertNull(undo(memory, """{"ok":true,"op":"update","id":"m1"}"""))
        assertEquals(Undo.Schedule("t1"), undo(plan, """{"ok":true,"scheduled":true,"triggerId":"t1"}"""))
        assertTrue(of(result(1, plan, """{"ok":true,"scheduled":false,"reason":"x"}""", null)).empty)
        assertTrue(of(result(1, plan, """{"ok":true,"plans":[]}""", null)).empty)
        assertTrue(of(result(1, memory, """{"ok":false,"error":"sensitive"}""", null)).empty)
    }

    @Test fun theSameThingAgainIsOneLineWithANumber() {
        val write = name(Verb.WriteFile)
        val r = of(result(1, write, """{"ok":true,"path":"a.txt"}"""), result(2, write, """{"ok":true,"path":"a.txt"}"""), result(3, write, """{"ok":true,"path":"b.txt"}"""))
        assertEquals(listOf("a.txt" to 2, "b.txt" to 1), r.lines.map { it.what to it.times })
    }

    @Test fun whatTheUserDidByHandIsSaid() {
        assertEquals(Kind.ByUser, of(RunEvent.Takeover(1, "login", "done", 5, 3)).lines.single().kind)
        assertTrue(of(RunEvent.Takeover(1, "login", "done", 5, 0)).empty)
    }
}
