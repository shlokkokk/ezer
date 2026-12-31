package com.shlok.ezer.core.action

import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.loop.SpeedFlags
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.WebInfo
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private fun el(ref: String, role: String, name: String, b: List<Int>, editable: Boolean = false, secret: Boolean = false) =
    UiElement(ref, role, name, 0, 0, b, null, !editable, editable, false, secret = secret)

private fun chatPage(title: String = "Alex Chen") = listOf(
    el("@e1", "text", title, listOf(0, 0, 999, 80)),
    el("@e2", "edit", "See you tomorrow", listOf(0, 900, 790, 999), editable = true),
    el("@e3", "button", "Send", listOf(800, 900, 990, 990)),
    el("@e4", "button", "Uninstall", listOf(0, 300, 300, 360)),
    el("@e5", "edit", "", listOf(0, 400, 999, 460), editable = true, secret = true),
    el("@e6", "button", "Emoji", listOf(400, 300, 600, 360)),
    el("@e7", "button", "Delete", listOf(800, 500, 990, 560)),
)

private val checkoutPage = listOf(
    el("@e1", "text", "Headphone store", listOf(0, 0, 999, 80)),
    el("@e2", "text", "Total $25", listOf(0, 800, 600, 860)),
    el("@e3", "button", "Place order", listOf(600, 900, 990, 990)),
    el("@e4", "button", "Pay now", listOf(0, 900, 590, 990)),
)

private val applicationPage = listOf(
    el("@e1", "text", "Sample recipient", listOf(0, 0, 999, 80)),
    el("@e2", "text", "$150-200/day", listOf(0, 200, 999, 260)),
    el("@e3", "button", "Chat now", listOf(600, 900, 990, 990)),
)

private val donationPage = listOf(
    el("@e1", "text", "Charity project", listOf(0, 0, 999, 80)),
    el("@e2", "text", "$150-200", listOf(0, 200, 999, 260)),
    el("@e3", "button", "Confirm donation", listOf(600, 900, 990, 990)),
)

private class Chat(var app: String = "com.chat", var web: WebInfo? = null, var page: List<UiElement> = chatPage()) : ScreenPort {
    val taps = mutableListOf<String>()
    val typed = mutableListOf<String>()
    var opened = mutableListOf<String>()
    private var reads = 0
    val next get() = reads + 1
    private fun read(id: String) = ScreenSnapshot(id, app, page, 1080, 2400, web = web)
    override suspend fun snapshot(): ScreenSnapshot = read("s${++reads}")
    var stuck = false
    override suspend fun peek(): ScreenSnapshot { if (stuck) kotlinx.coroutines.awaitCancellation(); return read("p$reads") }
    override suspend fun screenshotPng(): ByteArray? = null
    override suspend fun tapRef(ref: String, snapshotId: String): ActionResult { taps += ref; return ActionResult.Ok(changed = true) }
    override suspend fun tapXY(x: Int, y: Int): ActionResult { taps += "$x,$y"; return ActionResult.Ok(changed = true) }
    override suspend fun typeText(ref: String?, snapshotId: String?, text: String): ActionResult { typed += text; return ActionResult.Ok(changed = true) }
    override suspend fun clearText(ref: String?, snapshotId: String?) = ActionResult.Ok()
    override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean) = ActionResult.Ok()
    override suspend fun gesture(paths: List<List<Pair<Int, Int>>>, durationMs: Long): ActionResult { taps += "gesture"; return ActionResult.Ok(changed = true) }
    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = ActionResult.Ok()
    override suspend fun back() = ActionResult.Ok()
    override suspend fun pressKey(keyCode: Int) = ActionResult.Ok()
    override suspend fun openApp(packageName: String, cold: Boolean): ActionResult { opened += packageName; return ActionResult.Ok() }
    override suspend fun waitStable(timeoutMs: Long) = true
    override suspend fun listApps() = listOf("com.chat" to "Chat")
}

private class Events : RunSink {
    val all = mutableListOf<RunEvent>()
    override fun event(e: RunEvent) { all += e }
}

private var seq = 0
private fun call(name: String, args: String = "{}") = Part.ToolCall("m${++seq}", name, args)
private fun tools(vararg c: Part.ToolCall) = ModelReply(c.toList(), StopReason.ToolUse, null)
private val OBSERVE get() = tools(call("phone_observe"))
private val FINISH get() = com.shlok.ezer.core.testing.answerReply("Done")
private fun tap(ref: String) = tools(call("phone_tap", """{"ref":"$ref","snapshotId":"s1"}"""))
private fun type(ref: String, text: String) = tools(call("phone_type_text", """{"text":"$text","ref":"$ref","snapshotId":"s1"}"""))
private val ASK_ORDER get() =
    tools(call("request_confirmation", """{"action":"order","target":"Headphone store","content":"A pair of headphones","amount":"$25","app":"com.chat"}"""))
private val GIVE_UP get() = tools(call("end_not_done", """{"message":"Not done"}"""))

private fun FakeModel.result(i: Int): JsonObject =
    Json.parseToJsonElement(requests[i].last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().first().content).jsonObject
private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

private class Settable(var mode: ApprovalMode = ApprovalMode.Balanced) : ApprovalSettings {
    override fun mode() = mode
}

@OptIn(ExperimentalCoroutinesApi::class)
class PaymentOnlyAskTest {
    private fun loop(
        m: FakeModel, s: Chat, approvals: ApprovalSettings = Settable(), sink: RunSink = RunSink.NONE, timeout: Long? = null,
        flags: SpeedFlags = SpeedFlags.OFF, self: String? = null,
    ) = AgentLoop(m, toolDispatcher(s), "BASE", sink = sink, confirmations = ConfirmationGate(),
        approvals = approvals, confirmTimeoutMs = timeout, flags = flags, selfPackage = self)

    @Test fun sendsWithoutAskingAndAudits() = runTest {
        val s = Chat(); val sink = Events()
        val m = FakeModel(OBSERVE, tap("@e3"), FINISH)
        loop(m, s, sink = sink).run("t")
        assertEquals(listOf("@e3"), s.taps)
        val audit = sink.all.filterIsInstance<RunEvent.Approval>().single()
        assertEquals(listOf("model", "send", "External", "false", "allowed"),
            listOf(audit.source, audit.action, audit.risk, audit.payment.toString(), audit.decision))
        assertTrue(sink.all.none { it is RunEvent.Confirmation })
    }

    @Test fun deletingUninstallingTypingPasswordsAndPlainTapsAllRunWithoutAsking() = runTest {
        val s = Chat()
        val m = FakeModel(OBSERVE, tap("@e7"), tap("@e4"), type("@e5", "x"), tap("@e6"), FINISH)
        loop(m, s).run("t")
        assertEquals(listOf("@e7", "@e4", "@e6"), s.taps)
        assertEquals(listOf("x"), s.typed)
    }

    @Test fun placingAnOrderAsksFirst() = runTest {
        val s = Chat(page = checkoutPage); val sink = Events()
        val m = FakeModel(OBSERVE, tap("@e3"), GIVE_UP)
        loop(m, s, sink = sink).run("t")
        assertTrue(s.taps.isEmpty())
        val r = m.result(2)
        assertEquals("confirmation_required", r.s("error"))
        assertTrue(r.s("message"), "request_confirmation" in r.s("message"))
        val audit = sink.all.filterIsInstance<RunEvent.Approval>().single()
        assertEquals(listOf("true", "required"), listOf(audit.payment.toString(), audit.decision))
    }

    @Test fun salaryRangeDoesNotCauseAConfirmationLoop() = runTest {
        val s = Chat(page = applicationPage); val sink = Events()
        val m = FakeModel(OBSERVE, tap("@e3"), FINISH)
        loop(m, s, sink = sink).run("t")
        assertEquals(listOf("@e3"), s.taps)
        assertEquals("true", m.result(2).s("ok"))
        assertTrue(sink.all.none { it is RunEvent.Confirmation })
    }

    @Test fun browsingFinancialJobTitlesDoesNotRequirePaymentConfirmation() = runTest {
        for (title in listOf("Cross-border payments product manager", "Payments specialist", "Transfer accountant", "Settlement accountant")) {
            val s = Chat(app = "com.example.jobs", page = applicationPage.map {
                if (it.ref == "@e1") it.copy(name = title, role = "link") else it
            })
            val sink = Events()
            val m = FakeModel(OBSERVE, tap("@e1"), FINISH)
            loop(m, s, sink = sink).run("View job details")
            assertEquals(title, listOf("@e1"), s.taps)
            assertEquals("true", m.result(2).s("ok"))
            assertTrue(sink.all.none { it is RunEvent.Confirmation })
        }
    }

    @Test fun financialJobTitleAndSalaryDoNotTurnContactIntoPayment() = runTest {
        val s = Chat(page = applicationPage.map {
            if (it.ref == "@e1") it.copy(name = "Cross-border payments product manager") else it
        })
        val m = FakeModel(OBSERVE, tap("@e3"), FINISH)
        loop(m, s).run("t")
        assertEquals(listOf("@e3"), s.taps)
        assertEquals("true", m.result(2).s("ok"))
    }

    @Test fun donationStillRequiresUserTakeover() = runTest {
        val s = Chat(page = donationPage)
        val m = FakeModel(OBSERVE, tap("@e3"), GIVE_UP)
        loop(m, s).run("t")
        assertTrue(s.taps.isEmpty())
        assertEquals("confirmation_required", m.result(2).s("error"))
        assertTrue(m.result(2).s("message"), "hand_to_user" in m.result(2).s("message"))
    }

    @Test fun payingIsHandedToTheUser() = runTest {
        val s = Chat(page = checkoutPage)
        val m = FakeModel(OBSERVE, tap("@e4"), GIVE_UP)
        loop(m, s).run("t")
        assertTrue(s.taps.isEmpty())
        val r = m.result(2)
        assertEquals("confirmation_required", r.s("error"))
        assertTrue(r.s("message"), "hand_to_user" in r.s("message"))
    }

    @Test fun aFingerPathOnAPayButtonIsJudgedLikeATap() = runTest {
        for (mode in listOf(ApprovalMode.Preview, ApprovalMode.Ask, ApprovalMode.Balanced, ApprovalMode.Autonomous)) {
            val s = Chat(page = checkoutPage)
            val m = FakeModel(OBSERVE, tools(call("phone_gesture", """{"paths":[[[200,950],[201,950]]],"durationMs":60}""")), GIVE_UP)
            loop(m, s, Settable(mode), timeout = 1_000).run("t")
            assertTrue("$mode", s.taps.isEmpty())
        }
    }

    @Test fun aPinchOnAPageWithAPayButtonGoesThrough() = runTest {
        for (mode in listOf(ApprovalMode.Ask, ApprovalMode.Balanced)) {
            val s = Chat(page = checkoutPage)
            val m = FakeModel(OBSERVE, tools(call("phone_gesture", """{"paths":[[[400,500],[200,500]],[[600,500],[800,500]]]}""")), FINISH)
            loop(m, s, Settable(mode)).run("t")
            assertEquals("$mode", listOf("gesture"), s.taps)
        }
    }

    @Test fun anApprovedOrderRunsOnceOnlyAndTheCardHasOneChoice() = runTest {
        val s = Chat(page = checkoutPage)
        val m = FakeModel(OBSERVE, ASK_ORDER, tap("@e3"), tap("@e3"), GIVE_UP)
        val l = loop(m, s)
        val run = async { l.run("t") }
        advanceUntilIdle()
        assertEquals(false, (l.state.value as TaskState.WaitingConfirmation).taskWide)
        l.answerConfirmation(ConfirmChoice.Once)
        run.await()
        assertEquals(listOf("@e3"), s.taps)
        assertEquals("confirmation_required", m.result(4).s("error"))
    }

    @Test fun confirmationIsOnlyForSpendingMoney() = runTest {
        val s = Chat()
        val send = tools(call("request_confirmation", """{"action":"send","target":"Alex Chen","content":"See you tomorrow","app":"com.chat"}"""))
        val m = FakeModel(OBSERVE, send, tap("@e3"), FINISH)
        val l = loop(m, s)
        l.run("t")
        val r = m.result(2)
        assertEquals("false", r.s("ok"))
        assertTrue(r.toString(), "amount" in r.toString())
        assertEquals(listOf("@e3"), s.taps)
    }

    @Test fun autonomousStillAsksBeforeAPayment() = runTest {
        val s = Chat(page = checkoutPage)
        val approvals = Settable()
        val m = FakeModel(OBSERVE, tap("@e3"), tap("@e3"), FINISH)
        val flipping = object : ChatModel by m {
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                if (m.requests.size == 2) approvals.mode = ApprovalMode.Autonomous
                return m.complete(system, messages, tools)
            }
        }
        AgentLoop(flipping, toolDispatcher(s), "BASE", confirmations = ConfirmationGate(), approvals = approvals).run("t")
        assertEquals("confirmation_required", m.result(2).s("error"))
        assertEquals("confirmation_required", m.result(3).s("error"))
        assertTrue(s.taps.isEmpty())
    }

    @Test fun batchStepsSendButStopAtPayment() = runTest {
        val s = Chat()
        val send = tools(call("do_steps", """{"steps":[{"tool":"phone_tap","args":{"ref":"@e3","snapshotId":"s1"}}]}"""))
        loop(FakeModel(OBSERVE, send, FINISH), s, flags = SpeedFlags(batchSteps = true)).run("t")
        assertEquals(listOf("@e3"), s.taps)
        val shop = Chat(page = checkoutPage)
        val order = tools(call("do_steps", """{"steps":[{"tool":"phone_tap","args":{"ref":"@e3","snapshotId":"s1"}}]}"""))
        val m = FakeModel(OBSERVE, order, GIVE_UP)
        loop(m, shop, flags = SpeedFlags(batchSteps = true)).run("t")
        assertTrue(shop.taps.isEmpty())
        assertEquals("confirmation_required", m.result(2).s("error"))
    }

    @Test fun unansweredConfirmationIsDeclinedAfterTheTimeout() = runTest {
        val s = Chat(page = checkoutPage); val sink = Events()
        val m = FakeModel(OBSERVE, ASK_ORDER, GIVE_UP)
        loop(m, s, sink = sink, timeout = 60_000).run("t")
        assertEquals("confirmation_declined", m.result(2).s("error"))
        assertEquals(listOf(null, "timed_out"), sink.all.filterIsInstance<RunEvent.Confirmation>().map { it.decision })
    }

    @Test fun aScreenThatDoesNotAnswerHoldsNothingAndAllowsNothing() = runTest {
        val shop = Chat(page = checkoutPage).apply { stuck = true }
        for (ref in listOf("@e3", "@e4")) {
            val m = FakeModel(OBSERVE, tools(call("phone_tap", """{"ref":"$ref","snapshotId":"s${shop.next}"}""")), GIVE_UP)
            loop(m, shop).run("t")
            assertTrue(shop.taps.toString(), shop.taps.isEmpty())
            assertEquals("confirmation_required", m.result(2).s("error"))
        }
        assertTrue("The task ended by itself", testScheduler.currentTime < 10 * 60_000)
    }

    @Test fun ezerNeverOperatesItself() = runTest {
        val s = Chat(app = "com.ezer")
        val m = FakeModel(OBSERVE, tap("@e6"), GIVE_UP)
        loop(m, s, self = "com.ezer").run("t")
        assertTrue(s.taps.isEmpty())
        assertEquals("own_app", m.result(2).s("error"))
        s.app = "com.chat"
        val m2 = FakeModel(OBSERVE, tools(call("phone_launch_app", """{"package":"com.ezer"}""")), tools(call("phone_open_link", """{"uri":"package:com.ezer"}""")), GIVE_UP)
        loop(m2, s, self = "com.ezer").run("t")
        assertTrue(s.opened.isEmpty())
        assertEquals("own_app", m2.result(2).s("error"))
        assertEquals("own_app", m2.result(3).s("error"))
    }
}
