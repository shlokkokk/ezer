package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.engine.run.ManualControl
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.safety.gate.ScreenRecoveryRequired
import com.shlok.ezer.core.safety.gate.TargetAppRestoreFailed
import com.shlok.ezer.core.safety.guard.GuardCode
import com.shlok.ezer.core.safety.guard.GuardVerdict
import com.shlok.ezer.core.safety.guard.Severity
import com.shlok.ezer.core.tool.ToolExecution
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Each check of the entry against all later ones: whatever comes later would say no as well, the earlier one gives the answer. */
class EntryOrderTest {
    private val stopVerdict = GuardVerdict(GuardCode.entries.first(), Severity.entries.first(), ok)

    /** In the order of the checks: how each one says no, and the code of that no. */
    private val checks: List<Pair<String, (Bench) -> Unit>> = listOf(
        ManualControl.CHANGED to { b -> b.hands = { throw ManualControl.Interrupted() } },
        "cancelled" to { b -> b.stopNow = true },
        "wrong_surface" to { b -> b.wrong = ToolExecution(json("""{"ok":false,"error":"wrong_surface"}""")) },
        "app_blocked" to { b -> b.access = { after -> if (!after) throw denied() } },
        "element_ambiguous" to { b -> b.found = Named.Unclear(ToolExecution(json("""{"ok":false,"error":"element_ambiguous"}"""))) },
        "guard_stopped" to { b -> b.stop = stopVerdict },
        "screen_changed_during_lock" to { b -> b.ready = { throw ScreenRecoveryRequired() } },
        "preview_only" to { b -> b.mode = ApprovalMode.Preview },
        "paced" to { b -> b.pause = { Pause(stop = ToolExecution(json("""{"ok":false,"error":"paced"}"""))) } },
        "tool_error" to { _ -> },
    )

    @Test fun `the first check that says no gives the answer, whatever would come after it`() = runTest {
        for (first in checks.indices) {
            val tool = tap { ToolExecution(json("""{"ok":false,"error":"tool_error"}""")) }
            val bench = Bench(tool)
            checks.drop(first).forEach { it.second(bench) }
            val out = bench.go()
            assertEquals(checks[first].first, out.code)
            assertEquals(if (first == checks.lastIndex) 1 else 0, tool.ran.size)
            assertEquals(if (first == checks.lastIndex) Happened.Yes else Happened.No, out.happened)
        }
    }

    @Test fun `each check says no on its own`() = runTest {
        for ((code, set) in checks.dropLast(1)) {
            val tool = tap()
            val out = Bench(tool).also(set).go()
            assertEquals(code, out.code)
            assertEquals(0, tool.ran.size)
        }
    }

    @Test fun `a blocked app behind the step comes after everything else and does not hide that it ran`() = runTest {
        val tool = tap()
        val out = Bench(tool).apply { access = { after -> if (after) throw denied() } }.go() as StepOutcome.Refused
        assertEquals("app_blocked", out.code)
        assertEquals(1, tool.ran.size)
        assertEquals(Happened.Yes, out.happened)
        assertEquals(JsonPrimitive(true), out.content["executed"])
        assertEquals(JsonPrimitive(false), out.content["retryable"])
    }

    @Test fun `the app that cannot be brought back has its own code and is no mistake of the model`() = runTest {
        val tool = tap()
        val out = Bench(tool).apply { ready = { throw TargetAppRestoreFailed("com.chat", "gone") } }.go()
        assertEquals("target_app_restore_failed", out.code)
        assertEquals(JsonPrimitive(false), (out as StepOutcome.Ran).content["counts_as_failure"])
        assertEquals(0, tool.ran.size)
    }

    @Test fun `a tool without a screen does not wait for the phone`() = runTest {
        val tool = sms()
        val bench = Bench(tool, shown = null).apply { ready = { throw ScreenRecoveryRequired() } }
        assertEquals(null, bench.go("sms_send", SMS).code)
        assertEquals(1, tool.ran.size)
    }

    @Test fun `replay brings the app back itself`() = runTest {
        val bench = Bench(tap(), shown = plainPage).apply { ready = { throw ScreenRecoveryRequired() } }
        assertEquals(null, bench.go(origin = com.shlok.ezer.core.action.Origin.Replay).code)
    }

    @Test fun `stop during the card, the gap or the pause ends without the step`() = runTest {
        val card = tap()
        val one = Bench(card).apply { mode = ApprovalMode.Ask; onCard = { stopNow = true } }
        assertTrue(one.go() is StepOutcome.Cancelled)
        val paused = tap()
        val two = Bench(paused).apply { pause = { stopNow = true; Pause(5) } }
        assertTrue(two.go() is StepOutcome.Cancelled)
        assertEquals(0, card.ran.size + paused.ran.size)
    }

    @Test fun `the person check comes before the card and the place check after the table`() = runTest {
        val tool = tap()
        val bench = Bench(tool).apply {
            mode = ApprovalMode.Ask
            person = { Recipient.Refused("person_unclear", json("""{"ok":false,"error":"person_unclear"}""")) }
            place = { Recipient.Refused("outside_target", json("""{"ok":false,"error":"outside_target"}""")) }
        }
        assertEquals("person_unclear", bench.go().code)
        assertEquals(0, bench.cards.size)
        bench.person = { Recipient.Fine }
        bench.mode = ApprovalMode.Balanced
        assertEquals("approval first", null, Bench(tap()).go().code)
        assertEquals(0, tool.ran.size)
    }

    @Test fun `a no by the table comes before the person check`() = runTest {
        val bench = Bench(tap()).apply {
            mode = ApprovalMode.Ask
            provenance = RunProvenance(RunOrigin.Ui, Attendance.Unattended)
            person = { error("nobody is there to be asked") }
        }
        assertEquals("approval_unavailable", bench.go().code)
    }

    @Test fun `a no on the card is not run and is told as one`() = runTest {
        val tool = tap()
        val bench = Bench(tool).apply { mode = ApprovalMode.Ask; answer = ConfirmChoice.Deny }
        assertEquals("confirmation_declined", bench.go().code)
        assertEquals(0, tool.ran.size)
        assertEquals(1, bench.refusals.size)
    }
}
