package com.shlok.ezer.core.action

import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.action.ApprovalPolicy
import com.shlok.ezer.core.engine.action.ConfirmDecision
import com.shlok.ezer.core.engine.action.TaskApproval
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.context.SystemPrompt
import com.shlok.ezer.core.engine.agent.loop.SpeedFlags
import com.shlok.ezer.core.engine.agent.previewOnly
import com.shlok.ezer.core.engine.agent.startNothingMore
import com.shlok.ezer.core.engine.assembly.everyTool
import com.shlok.ezer.core.engine.assembly.knownTools
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.run.RunInbox
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.run.record.Receipt
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.EarnedTrust
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.TaskTrust
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.testing.answerReply
import com.shlok.ezer.core.tool.Risk as ToolRisk
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private fun item(ref: String, role: String, name: String, b: List<Int>, editable: Boolean = false) =
    UiElement(ref, role, name, 0, 0, b, null, !editable && role == "button", editable, false)

private fun chatWith(title: String, text: String = "See you tomorrow") = listOf(
    item("@e1", "text", title, listOf(100, 0, 999, 80)),
    item("@e2", "edit", text, listOf(0, 900, 790, 999), editable = true),
    item("@e3", "button", "Send", listOf(800, 900, 990, 990)),
    item("@e4", "button", "Emoji", listOf(400, 300, 600, 360)),
)

private val mail = listOf(
    item("@e1", "text", "New mail", listOf(100, 0, 999, 80)),
    item("@e5", "edit", "sam@example.com", listOf(0, 100, 999, 160), editable = true),
    item("@e2", "edit", "Hello Sam", listOf(0, 200, 999, 800), editable = true),
    item("@e3", "button", "Send", listOf(800, 900, 990, 990)),
)

private val question = listOf(
    item("@e1", "text", "Delete this chat?", listOf(100, 400, 900, 450)),
    item("@e2", "text", "The messages are gone for good.", listOf(100, 460, 900, 520)),
    item("@e3", "button", "Delete", listOf(600, 600, 900, 660)),
)

private class Page(var page: List<UiElement>) : ScreenPort {
    val taps = mutableListOf<String>()
    private var reads = 0
    private fun read(id: String) = ScreenSnapshot(id, "com.chat", page, 1080, 2400)
    override suspend fun snapshot(): ScreenSnapshot = read("s${++reads}")
    override suspend fun peek(): ScreenSnapshot = read("p$reads")
    override suspend fun screenshotPng(): ByteArray? = null
    override suspend fun tapRef(ref: String, snapshotId: String): ActionResult { taps += ref; return ActionResult.Ok(changed = true) }
    override suspend fun tapXY(x: Int, y: Int): ActionResult { taps += "$x,$y"; return ActionResult.Ok(changed = true) }
    override suspend fun typeText(ref: String?, snapshotId: String?, text: String) = ActionResult.Ok(changed = true)
    override suspend fun clearText(ref: String?, snapshotId: String?) = ActionResult.Ok()
    override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean) = ActionResult.Ok()
    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = ActionResult.Ok()
    override suspend fun back() = ActionResult.Ok()
    override suspend fun pressKey(keyCode: Int) = ActionResult.Ok()
    override suspend fun openApp(packageName: String, cold: Boolean) = ActionResult.Ok()
    override suspend fun waitStable(timeoutMs: Long) = true
    override suspend fun listApps() = listOf("com.chat" to "Chat")
}

private var seq = 0
private fun call(name: String, args: String = "{}") = ModelReply(listOf(Part.ToolCall("a${++seq}", name, args)), StopReason.ToolUse, null)
private val LOOK get() = call("phone_observe")
private val DONE get() = answerReply("Done")
private fun tap(ref: String) = call("phone_tap", """{"ref":"$ref","snapshotId":"s1"}""")
private fun FakeModel.answerTo(i: Int): JsonObject =
    Json.parseToJsonElement(requests[i].last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().first().content).jsonObject
private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

/** What the owner is asked in [ApprovalMode.Ask], and what one answer covers. */
@OptIn(ExperimentalCoroutinesApi::class)
class AskFirstTest {
    @get:Rule val folder = TemporaryFolder()

    private fun loop(m: FakeModel, s: Page, mode: ApprovalMode = ApprovalMode.Ask, trust: TaskTrust? = null) =
        AgentLoop(m, toolDispatcher(s), "BASE", confirmations = ConfirmationGate(trust), approvals = ApprovalSettings { mode }, flags = SpeedFlags(batchSteps = true))

    /** Runs until the end and answers every card. Returns the cards. */
    private suspend fun TestScope.answering(l: AgentLoop, vararg answers: ConfirmChoice, between: (Int) -> Unit = {}): List<TaskState.WaitingConfirmation> {
        val run = async { l.run("t") }
        val cards = mutableListOf<TaskState.WaitingConfirmation>()
        for ((i, a) in answers.withIndex()) {
            advanceUntilIdle()
            cards += l.state.value as? TaskState.WaitingConfirmation ?: error("No card ${i + 1}: ${l.state.value}")
            between(i)
            l.answerConfirmation(a)
        }
        advanceUntilIdle()
        assertFalse("One more card than expected: ${l.state.value}", l.state.value is TaskState.WaitingConfirmation)
        run.await()
        return cards
    }

    @Test fun aMessageIsShownAsItStandsOnTheScreenAndSentAfterAYes() = runTest {
        val s = Page(chatWith("Nora -")); val m = FakeModel(LOOK, tap("@e3"), DONE)
        val card = answering(loop(m, s), ConfirmChoice.Once).single()
        assertEquals(listOf(IrrevAction.send, "Nora -", "See you tomorrow", "com.chat"), card.request.run { listOf(action, target, content, app) })
        assertTrue(card.taskWide)
        assertEquals(listOf("@e3"), s.taps)
        assertEquals("true", m.answerTo(2).s("ok"))
    }

    @Test fun aNoSendsNothingAndStandsOnlyForThatMessage() = runTest {
        val s = Page(chatWith("Nora")); val m = FakeModel(LOOK, tap("@e3"), tap("@e3"), tap("@e3"), DONE)
        val run = async { val l = loop(m, s); answering(l, ConfirmChoice.Deny) }
        run.await()
        assertTrue(s.taps.isEmpty())
        assertEquals("confirmation_declined", m.answerTo(3).s("error"))
        val other = Page(chatWith("Nora")); val n = FakeModel(LOOK, tap("@e3"), LOOK, call("phone_tap", """{"ref":"@e3","snapshotId":"s2"}"""), DONE)
        val cards = answering(loop(n, other), ConfirmChoice.Deny, ConfirmChoice.Once) { if (it == 0) other.page = chatWith("Sam") }
        assertEquals(listOf("Nora", "Sam"), cards.map { it.request.target })
        assertEquals(listOf("@e3"), other.taps)
    }

    @Test fun aTrustedPersonIsWrittenToWithoutAQuestionAndNobodyElse() = runTest {
        val trust = EarnedTrust(folder.root.resolve("trust.json"))
        repeat(EarnedTrust.ENOUGH) {
            val s = Page(chatWith("Nora")); val m = FakeModel(LOOK, tap("@e3"), DONE)
            answering(loop(m, s, trust = TaskTrust(trust, "chat")), ConfirmChoice.Task)
        }
        trust.accept(trust.offer("chat")!!)

        val s = Page(chatWith("Nora")); val m = FakeModel(LOOK, tap("@e3"), DONE)
        answering(loop(m, s, trust = TaskTrust(trust, "chat")))
        assertEquals(listOf("@e3"), s.taps)

        val sam = Page(chatWith("Sam"))
        assertEquals("Sam", answering(loop(FakeModel(LOOK, tap("@e3"), DONE), sam, trust = TaskTrust(trust, "chat")), ConfirmChoice.Deny).single().request.target)
        val letter = Page(mail)
        answering(loop(FakeModel(LOOK, tap("@e3"), DONE), letter, trust = TaskTrust(trust, "chat")), ConfirmChoice.Deny)
        assertTrue(sam.taps.isEmpty() && letter.taps.isEmpty())
    }

    @Test fun aPreviewSendsNothingToATrustedPersonEither() = runTest {
        val trust = EarnedTrust(folder.root.resolve("trust.json"))
        trust.accept(EarnedTrust.Entry("com.chat", "Nora"))
        assertTrue(trust.covers(ConfirmationRequest(IrrevAction.send, "Nora", "x", null, "com.chat")))
        val s = Page(chatWith("Nora"))
        answering(loop(FakeModel(LOOK, tap("@e3"), DONE), s, ApprovalMode.Preview, TaskTrust(trust, "chat")))
        assertTrue(s.taps.isEmpty())
    }

    @Test fun oneYesForTheTaskCoversTheSamePersonOnly() = runTest {
        val s = Page(chatWith("Nora"))
        val m = FakeModel(LOOK, tap("@e3"), tap("@e3"), DONE)
        answering(loop(m, s), ConfirmChoice.Task)
        assertEquals(listOf("@e3", "@e3"), s.taps)
    }

    @Test fun aMailNeverGetsAYesForTheWholeTask() = runTest {
        val card = answering(loop(FakeModel(LOOK, tap("@e3"), DONE), Page(mail)), ConfirmChoice.Once).single()
        assertFalse(card.taskWide)
        assertTrue(card.request.content, "sam@example.com" in card.request.content && "Hello Sam" in card.request.content)
    }

    @Test fun aScreenThatChangedWhileAskingIsNotTouched() = runTest {
        val s = Page(chatWith("Nora")); val m = FakeModel(LOOK, tap("@e3"), DONE)
        answering(loop(m, s), ConfirmChoice.Once) { s.page = chatWith("Nora", text = "Something else") }
        assertTrue(s.taps.isEmpty())
        assertEquals("confirmation_mismatch", m.answerTo(2).s("error"))
        assertFalse(m.answerTo(2).s("message"), "money" in m.answerTo(2).s("message"))
    }

    @Test fun aDeletionShowsWhatTheDialogSays() = runTest {
        val s = Page(question)
        val card = answering(loop(FakeModel(LOOK, tap("@e3"), DONE), s), ConfirmChoice.Once).single()
        assertEquals(IrrevAction.delete, card.request.action)
        assertTrue(card.request.content, "gone for good" in card.request.content)
        assertEquals(listOf("@e3"), s.taps)
    }

    @Test fun harmlessTapsNeverAsk() = runTest {
        val s = Page(chatWith("Nora"))
        answering(loop(FakeModel(LOOK, tap("@e4"), DONE), s))
        assertEquals(listOf("@e4"), s.taps)
    }

    @Test fun theOtherModesSendWithoutACard() = runTest {
        for (mode in listOf(ApprovalMode.Balanced, ApprovalMode.Autonomous)) {
            val s = Page(chatWith("Nora"))
            answering(loop(FakeModel(LOOK, tap("@e3"), DONE), s, mode))
            assertEquals(listOf("@e3"), s.taps)
        }
    }

    /** Several steps in one go have no card of their own. The step stops there and is done alone, with its card. */
    @Test fun aSendInsideSeveralStepsStopsAndIsAskedAboutAlone() = runTest {
        val s = Page(chatWith("Nora"))
        val m = FakeModel(LOOK, call("do_steps", """{"steps":[{"tool":"phone_tap","args":{"ref":"@e4","snapshotId":"s1"}},{"tool":"phone_tap","args":{"ref":"@e3","snapshotId":"s1"}}]}"""),
            LOOK, call("phone_tap", """{"ref":"@e3","snapshotId":"s2"}"""), DONE)
        answering(loop(m, s), ConfirmChoice.Once)
        val stopped = m.answerTo(2)
        assertEquals("confirmation_required", stopped.s("error"))
        assertFalse(stopped.s("message"), "money" in stopped.s("message"))
        assertEquals(1, s.taps.count { it == "@e3" })
    }

    private val list = call("ask_for_list", """{"app":"com.chat","messages":[{"to":"Nora","text":"See you tomorrow"},{"to":"Sam","text":"See you tomorrow"}]}""")
    private fun send(n: Int) = call("phone_tap", """{"ref":"@e3","snapshotId":"s$n"}""")

    @Test fun oneYesForAListSendsEachMessageOnce() = runTest {
        val s = Page(chatWith("Nora"))
        val m = FakeModel(LOOK, list, send(1), LOOK, send(2), DONE)
        val run = async { val l = loop(m, s); l to answering(l, ConfirmChoice.Once, ConfirmChoice.Deny) }
        val (_, cards) = run.await()
        assertEquals(listOf("Nora", "Sam"), cards[0].request.people.map { it.to })
        assertFalse(cards[0].taskWide)
        assertEquals("The second send to the same person asks again", "Nora", cards[1].request.target)
        assertEquals(listOf("@e3"), s.taps)
    }

    @Test fun aListCoversOnlyExactlyItsNamesAndTexts() = runTest {
        for (page in listOf(chatWith("Nora -"), chatWith("Nora Smith"), chatWith("Nora", "See you today"), chatWith("Leo"), chatWith("Nora") + item("@e9", "edit", "photo note", listOf(0, 500, 999, 600), true))) {
            val s = Page(page)
            val cards = answering(loop(FakeModel(LOOK, list, send(1), DONE), s), ConfirmChoice.Once, ConfirmChoice.Deny)
            assertTrue(cards[1].request.people.isEmpty())
            assertTrue(s.taps.isEmpty())
        }
    }

    @Test fun aNoToAListAllowsNothing() = runTest {
        val s = Page(chatWith("Nora")); val m = FakeModel(LOOK, list, send(1), DONE)
        answering(loop(m, s), ConfirmChoice.Deny, ConfirmChoice.Deny)
        assertTrue(s.taps.isEmpty())
        assertEquals("confirmation_declined", m.answerTo(2).s("error"))
    }

    @Test fun onlyAskFirstHasTheListAndItsRules() = runTest {
        for (mode in ApprovalMode.entries) {
            val m = FakeModel(DONE)
            loop(m, Page(chatWith("Nora")), mode).run("t")
            assertEquals("$mode", mode == ApprovalMode.Ask, "ask_for_list" in m.offeredTools[0])
        }
        val owner = RunProvenance()
        assertTrue("ask_for_list" in SystemPrompt.modeSections(ApprovalMode.Ask, owner).single())
        assertTrue(SystemPrompt.modeSections(ApprovalMode.Balanced, owner).isEmpty())
        assertEquals(1, SystemPrompt.modeSections(ApprovalMode.Autonomous, owner).size)
        // Nobody is there: Autonomous stays as Balanced, and other people's tasks never follow the owner's choice.
        assertTrue(SystemPrompt.modeSections(ApprovalMode.Autonomous, RunProvenance(RunOrigin.Trigger, Attendance.Unattended)).isEmpty())
        val computer = RunProvenance(RunOrigin.Mcp)
        for (mode in ApprovalMode.entries) assertTrue(SystemPrompt.modeSections(mode, computer).isEmpty())
    }

    @Test fun nobodyThereMeansNotSent() = runTest {
        val s = Page(chatWith("Nora")); val m = FakeModel(LOOK, tap("@e3"), DONE)
        loop(m, s).run(RunSpec(RunId("r"), "t", "th", provenance = RunProvenance(RunOrigin.Trigger, Attendance.Unattended)), RunInbox())
        assertTrue(s.taps.isEmpty())
        assertEquals("approval_unavailable", m.answerTo(2).s("error"))
    }

    /** A new tool shows up here, and somebody has to decide whether the owner is asked about it. */
    @Test fun everyToolThatChangesSomethingHasADecision() {
        val text = buildString {
            appendLine("What Ask first does with a call. asks, by the screen: asks when the button or key says so, goes ahead: never asks.")
            for (t in everyTool().filter { it.risk == ToolRisk.Write || it.risk == ToolRisk.External }.sortedBy { it.name }) {
                fun level(args: String): String {
                    val o = Json.parseToJsonElement(args).jsonObject
                    val risk = ApprovalPolicy.declared(t.approvalRisk(o), t.askFirst(o))
                    return when {
                        risk != null -> if (ApprovalPolicy.decide(risk, RunProvenance(), ApprovalMode.Ask) == Approval.Ask) "asks" else "goes ahead"
                        t.gateTarget != null -> "by the screen"
                        else -> "goes ahead"
                    }
                }
                appendLine((CASES[t.name] ?: listOf("{}")).joinToString("\n") { "${t.name} $it".removeSuffix(" {}").padEnd(70) + level(it) })
            }
        }
        val file = File("src/test/resources/approval/tools.txt")
        if (System.getProperty("ezer.updateSnapshots") == "true") file.writeText(text)
        assertEquals(file.readText(), text)
    }

    private companion object {
        val CASES = mapOf(
            "phone_system_command" to listOf("""{"command":"dumpsys battery"}""", """{"command":"pm uninstall com.x"}"""),
            "root_run_command" to listOf("""{"command":"ls /data"}""", """{"command":"rm /data/x"}"""),
            "schedule_task" to listOf("""{"op":"create"}""", """{"op":"delete"}"""),
            "phone_data_write" to com.shlok.ezer.core.cap.phonedata.PhoneDataKinds.write
                .map { """{"kind":"$it"}""" },
            "sms_send" to listOf("""{"to":"10086","text":"hi"}"""),
            "phone_action_run" to listOf("findAlarms", "showAlarm", "createAlarm", "deleteAlarms", "runMacro", "sendMessage")
                .map { """{"app":"a.b","action":"x#$it"}""" },
        )
    }

    /** The model answers after the user pressed Stop, while the task is still being tidied up. */
    @Test fun aReplyThatComesAfterStopDoesNothing() = runTest {
        val s = Page(chatWith("Nora -"))
        lateinit var l: AgentLoop
        val script = FakeModel(LOOK, tap("@e3"), DONE)
        val late = object : ChatModel by script {
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
                script.complete(system, messages, tools).also { if (script.requests.size == 2) l.startNothingMore() }
        }
        l = AgentLoop(late, toolDispatcher(s), "BASE", confirmations = ConfirmationGate())
        assertEquals(TaskState.Cancelled, l.run("t"))
        assertEquals(emptyList<String>(), s.taps)
        assertEquals("And the model is not asked again", 2, script.requests.size)
    }
}

/** [ApprovalMode.Preview]: everything is prepared and nothing is done. */
@OptIn(ExperimentalCoroutinesApi::class)
class PreviewRunTest {
    private val events = mutableListOf<RunEvent>()

    private fun loop(m: FakeModel, s: Page, approvals: ApprovalSettings = TaskApproval { ApprovalMode.Preview }) =
        AgentLoop(m, toolDispatcher(s), "BASE", confirmations = ConfirmationGate(), approvals = approvals, flags = SpeedFlags(batchSteps = true),
            sink = object : RunSink { override fun event(e: RunEvent) { events += e } })

    private suspend fun TestScope.run(l: AgentLoop) {
        val run = async { l.run("t") }
        advanceUntilIdle()
        assertFalse("A preview never waits for an answer", l.state.value is TaskState.WaitingConfirmation)
        run.await()
    }

    private val receipt get() = Receipt.of(events, knownTools())

    @Test fun aMessageIsNotedAndNotSent() = runTest {
        val s = Page(chatWith("Nora")); val m = FakeModel(LOOK, tap("@e3"), DONE)
        val l = loop(m, s)
        run(l)
        assertTrue(s.taps.isEmpty())
        assertEquals("preview_only", m.answerTo(2).s("error"))
        val line = receipt.lines.single()
        assertEquals(listOf(Receipt.Kind.Sent, Receipt.Result.Previewed, "Nora", "See you tomorrow"), listOf(line.kind, line.result, line.to, line.what))
        assertTrue(l.previewOnly)
        assertTrue(events.any { it is RunEvent.State && it.name == RunEvent.State.PREVIEW })
    }

    @Test fun nothingInsideSeveralStepsGoesOutEither() = runTest {
        val s = Page(chatWith("Nora"))
        run(loop(FakeModel(LOOK, call("do_steps", """{"steps":[{"tool":"phone_tap","args":{"ref":"@e4","snapshotId":"s1"}},{"tool":"phone_tap","args":{"ref":"@e3","snapshotId":"s1"}}]}"""), DONE), s))
        assertFalse("@e3" in s.taps)
    }

    @Test fun theWayThereIsDoneForReal() = runTest {
        val s = Page(chatWith("Nora"))
        run(loop(FakeModel(LOOK, tap("@e4"), DONE), s))
        assertEquals(listOf("@e4"), s.taps)
        assertTrue(receipt.lines.isEmpty())
    }

    /** What a preview does for real. A new tool shows up here, and somebody has to decide whether it leaves something behind. */
    @Test fun everyToolThatKeepsSomethingIsOnlyNoted() {
        val real = everyTool().filter { it.verb !in ConfirmDecision.STAYS && it.approvalRisk(JsonObject(emptyMap())) == null && it.askFirst(JsonObject(emptyMap())) == null }
        val text = "Tools a preview does not stop by their kind. Some are stopped by the screen or by what they are given.\n" +
            real.map { it.name }.sorted().joinToString("") { "$it\n" }
        val file = File("src/test/resources/approval/preview.txt")
        if (System.getProperty("ezer.updateSnapshots") == "true") file.writeText(text)
        assertEquals(file.readText(), text)
        for (name in listOf("profile_edit", "memory_edit", "memory_save", "image_save", "audio_save", "video_save")) assertFalse(name, "\n$name\n" in text)
    }

    @Test fun aDeletionIsNotDone() = runTest {
        val s = Page(question)
        run(loop(FakeModel(LOOK, tap("@e3"), DONE), s))
        assertTrue(s.taps.isEmpty())
        assertEquals(Receipt.Kind.Deleted, receipt.lines.single().kind)
    }

    /** Switched on in the middle: nothing more goes out, but the task had been a real one. */
    @Test fun aTaskThatBecomesAPreviewIsNotCalledOne() = runTest {
        var now = ApprovalMode.Balanced
        val s = Page(chatWith("Nora"))
        val l = loop(FakeModel(LOOK, tap("@e3"), DONE), s, approvals = TaskApproval { now })
        now = ApprovalMode.Preview
        run(l)
        assertTrue(s.taps.isEmpty())
        assertFalse(l.previewOnly)
    }
}
