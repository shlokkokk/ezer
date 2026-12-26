package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.action.Origin
import com.shlok.ezer.core.action.Risk
import com.shlok.ezer.core.engine.tool.Leaves
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random
import com.shlok.ezer.core.tool.Risk as ToolRisk

/** What the owner is asked, what a yes covers, and what is told when nobody knows how a step ended. */
class EntryApprovalTest {
    @Test fun `a card shows the person and the text from the screen`() = runTest {
        val b = Bench(tap()).apply { mode = ApprovalMode.Ask }
        assertEquals(null, b.go().code)
        assertEquals(ConfirmationRequest(IrrevAction.send, "Sam Lee", "Hello", null, "com.chat"), b.cards.single())
        assertEquals(listOf(true), b.cardOffers)
    }

    @Test fun `balanced and autonomous send without a card, a plan in balanced too`() = runTest {
        for (mode in listOf(ApprovalMode.Balanced, ApprovalMode.Autonomous)) {
            val b = Bench(tap()).apply { this.mode = mode }
            assertEquals(null, b.go().code)
            assertEquals(0, b.cards.size)
        }
    }

    @Test fun `a changed text, person or app under the card is not touched`() = runTest {
        for (later in listOf(chat("Hello there"), chat("Hello", "Sam Lee Work"), chat("Hello").copy(packageName = "com.other"))) {
            val tool = tap()
            val b = Bench(tool).apply { mode = ApprovalMode.Ask; onCard = { shown = later } }
            assertEquals("confirmation_mismatch", b.go().code)
            assertEquals(0, tool.ran.size)
            // The yes is gone with it.
            assertTrue(!b.gate!!.hasGrant)
        }
    }

    @Test fun `a yes counts once, also when the step fails`() = runTest {
        val tool = tap { ToolExecution(json("""{"ok":false,"error":"missed"}""")) }
        val b = Bench(tool).apply { mode = ApprovalMode.Ask }
        b.go(); b.go()
        assertEquals(2, b.cards.size)
    }

    @Test fun `a yes for the task covers the same person only`() = runTest {
        val b = Bench(tap()).apply { mode = ApprovalMode.Ask; answer = ConfirmChoice.Task }
        b.go()
        b.shown = chat("Second")
        b.go()
        assertEquals(1, b.cards.size)
        b.shown = chat("Third", "Nora Lee")
        b.go()
        assertEquals(2, b.cards.size)
    }

    @Test fun `a page with more than one field never gets a yes for the task`() = runTest {
        val mail = screen(title("New mail"), field("to a"), el("@e92", "text", 400, 700, 600, 60, role = "EditText", edit = true), button("Send"), app = "com.mail")
        val b = Bench(tap(), shown = mail).apply { mode = ApprovalMode.Ask; answer = ConfirmChoice.Task }
        b.go(); b.go()
        assertEquals(listOf(false, false), b.cardOffers)
    }

    @Test fun `a no holds for this message and not for another one`() = runTest {
        val b = Bench(tap()).apply { mode = ApprovalMode.Ask; answer = ConfirmChoice.Deny }
        assertEquals("confirmation_declined", b.go().code)
        b.answer = ConfirmChoice.Once
        assertEquals("confirmation_declined", b.go().code)
        b.shown = chat("Another")
        assertEquals(null, b.go().code)
    }

    @Test fun `an order needs a yes the model asked for, in every mode and for every caller`() = runTest {
        for (mode in ApprovalMode.entries - ApprovalMode.Preview) for (origin in listOf(Origin.Model(1), Origin.Batch(1), Origin.Script(1), Origin.Replay, Origin.McpTool(1))) {
            val tool = tap()
            val b = Bench(tool, shown = shop()).apply { this.mode = mode }
            assertEquals("$mode $origin", "confirmation_required", b.go(origin = origin).code)
            assertEquals(0, tool.ran.size + b.cards.size)
        }
    }

    @Test fun `an order that was agreed to runs once, and not for another amount`() = runTest {
        val order = ConfirmationRequest(IrrevAction.order, "Shop", "A lamp", "$25.00", "com.chat")
        fun Bench.agree() { gate!!.declare(order, "com.chat"); gate!!.decide(ConfirmChoice.Once, 1) }
        val tool = tap()
        val b = Bench(tool, shown = shop()).apply { agree() }
        assertEquals(null, b.go().code)
        assertEquals("confirmation_required", b.go().code)
        assertEquals(1, tool.ran.size)
        val dearer = Bench(tool, shown = shop("$95.00")).apply { agree() }
        assertEquals("confirmation_mismatch", dearer.go().code)
        assertEquals(1, tool.ran.size)
    }

    @Test fun `paying is always left to the user's own hands`() = runTest {
        val tool = tap()
        val b = Bench(tool, shown = screen(title("Checkout"), words("Total $25.00"), button("Pay now")))
        for (mode in ApprovalMode.entries - ApprovalMode.Preview) { b.mode = mode; assertEquals("confirmation_required", b.go().code) }
        assertEquals(0, tool.ran.size)
    }

    @Test fun `a preview notes what would send or stay and does the rest`() = runTest {
        for ((leaves, runs) in listOf(Leaves.Nothing to 1, Leaves.Task to 1, Leaves.Phone to 0, Leaves.Outside to 0, Leaves.Undeclared to 0)) {
            val tool = FakeTool("memory_edit", ToolRisk.Read, leaves = leaves, verb = Verb.MemoryEdit, offScreen = true)
            Bench(tool).apply { mode = ApprovalMode.Preview }.go("memory_edit", "{}")
            assertEquals("$leaves", runs, tool.ran.size)
        }
    }

    @Test fun `nobody there means not sent, and a caller without cards stops there`() = runTest {
        val tool = tap()
        val b = Bench(tool).apply { mode = ApprovalMode.Ask; provenance = RunProvenance(RunOrigin.Ui, Attendance.Unattended) }
        assertEquals("approval_unavailable", b.go().code)
        val batch = Bench(tool).apply { mode = ApprovalMode.Ask }.go(origin = Origin.Batch(1)) as StepOutcome.Refused
        assertEquals("confirmation_required", batch.code)
        assertEquals(JsonPrimitive(true), batch.content["ask_first"])
        assertEquals(0, tool.ran.size)
    }

    @Test fun `ezer never works its own app`() = runTest {
        val tool = tap()
        for (origin in listOf(Origin.Model(1), Origin.Batch(1), Origin.Replay))
            assertEquals("own_app", Bench(tool, shown = chat("x").copy(packageName = "com.shlok.ezer")).go(origin = origin).code)
        assertEquals(0, tool.ran.size)
    }

    @Test fun `a spot without a name is refused for callers that cannot see it`() = runTest {
        val empty = """{"x":100,"y":700}"""
        assertEquals("target_unresolved", Bench(tap(), shown = plainPage).go(args = empty, origin = Origin.Script(1)).code)
        assertEquals(null, Bench(tap(), shown = plainPage).go(args = empty).code)
    }

    @Test fun `a send that hangs runs once, says that it may have happened, and is asked about before a second try`() = runTest {
        val tool = tap { awaitCancellation() }
        val b = Bench(tool).apply { random = Random(1) }
        val out = b.go() as StepOutcome.Ran
        assertEquals(660_000L, currentTime)
        assertEquals("action_timeout" to Happened.Maybe, out.code to out.happened)
        assertEquals(JsonPrimitive(true), out.content["may_have_happened"])
        assertEquals(1, b.entry.log.outwardSteps)
        assertTrue(b.gap.waitBefore("com.chat", 1_000) > 0)
        assertEquals(0, b.cards.size)
        b.answer = ConfirmChoice.Deny
        assertEquals("confirmation_declined", b.go().code)
        assertEquals(1, b.cards.size)
        assertEquals(1, tool.ran.size)
    }

    @Test fun `stop ends the model's step at once and lets a script's step finish`() = runTest {
        for ((origin, finished) in listOf(Origin.Model(1) to false, Origin.Script(1) to true)) {
            val started = CompletableDeferred<Unit>()
            val go = CompletableDeferred<Unit>()
            var ended = false
            val b = Bench(tap { started.complete(Unit); go.await(); ended = true; ToolExecution(ok) }, shown = plainPage)
            val job = launch { b.go(origin = origin) }
            started.await()
            val stop = launch { job.cancelAndJoin() }
            runCurrent()
            assertEquals(!finished, job.isCompleted)
            go.complete(Unit)
            stop.join()
            assertEquals(finished, ended)
        }
    }

    @Test fun `two steps at once are made one after the other`() = runTest {
        var inside = 0
        val tool = tap { assertEquals(1, ++inside); kotlinx.coroutines.delay(10); inside--; ToolExecution(ok) }
        val b = Bench(tool)
        listOf(launch { b.go() }, launch { b.go() }).forEach { it.join() }
        assertEquals(2, tool.ran.size)
    }

    @Test fun `a composite tool runs its steps through the entry without waiting for itself`() = runTest {
        lateinit var b: Bench
        val inner = tap()
        val outer = FakeTool("web_script", composite = true, offScreen = true, leaves = Leaves.Screen, level = Risk(ActionRisk.Change), verb = Verb.Script) {
            ToolExecution(b.go(origin = Origin.Script(1)).execution().content)
        }
        b = Bench(inner, outer)
        assertEquals(null, b.go("web_script", "{}").code)
        assertEquals(1, inner.ran.size)
    }

    @Test fun `the second send on a site waits and the wait counts what went by`() = runTest {
        val b = Bench(tap()).apply { random = Random(3); clock = { currentTime } }
        b.go()
        assertEquals(0L, currentTime)
        b.go()
        assertTrue("$currentTime", currentTime in 8_000..20_000)
        assertEquals(listOf("com.chat" to true, "com.chat" to true), b.sent)
    }

    @Test fun `a code is on the card and nowhere in the record`() = runTest {
        val b = Bench(sms(), shown = null).apply { mode = ApprovalMode.Ask; secrets.code("482913") }
        assertEquals(null, b.go("sms_send", """{"to":"+15550100","text":"my code [code 1] ok"}""").code)
        assertTrue(b.cards.single().content.contains("482913"))
        b.mode = ApprovalMode.Preview
        b.go("sms_send", """{"to":"+15550100","text":"again [code 1]"}""")
        assertTrue(b.events.isNotEmpty())
        assertTrue(b.events.none { "482913" in it.toString() })
        assertTrue(b.refusals.none { "482913" in it.toString() })
        assertTrue(b.events.any { it is RunEvent.Confirmation && it.decision == "previewed" })
    }

    @Test fun `a check of the person that breaks down stops the message`() = runTest {
        val tool = tap()
        val b = Bench(tool).apply { person = { error("contacts unreadable") } }
        assertEquals("person_unclear", b.go().code)
        assertEquals(0, tool.ran.size)
    }
}
