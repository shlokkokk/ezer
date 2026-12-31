package com.shlok.ezer.chat.ui

import com.shlok.ezer.cap.sandbox.ImportResult
import com.shlok.ezer.chat.BranchCopyResult
import com.shlok.ezer.chat.BranchWorkspace
import com.shlok.ezer.chat.ChatReduce
import com.shlok.ezer.chat.ChatTarget
import com.shlok.ezer.chat.ConversationDeleter
import com.shlok.ezer.chat.ConversationSettings
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.chat.RetryAttachmentResult
import com.shlok.ezer.chat.RetryAttachmentStatus
import com.shlok.ezer.chat.SharedDraft
import com.shlok.ezer.chat.SharedDraftStore
import com.shlok.ezer.contracts.AccessibilityState
import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.engine.agent.talk.DeskTurn
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
import com.shlok.ezer.core.engine.frontdesk.DeskBrain
import com.shlok.ezer.core.engine.frontdesk.DeskLedger
import com.shlok.ezer.core.engine.frontdesk.DeskReport
import com.shlok.ezer.core.engine.frontdesk.DeskSink
import com.shlok.ezer.core.engine.frontdesk.DeskSurface
import com.shlok.ezer.core.engine.frontdesk.DeskTaskPhase
import com.shlok.ezer.core.engine.frontdesk.DeskTaskPort
import com.shlok.ezer.core.engine.frontdesk.DeskToolExecutor
import com.shlok.ezer.core.engine.frontdesk.DeskToolSet
import com.shlok.ezer.core.engine.frontdesk.DeskTools
import com.shlok.ezer.core.engine.frontdesk.DispatchOutcome
import com.shlok.ezer.core.engine.frontdesk.FrontDesk
import com.shlok.ezer.core.engine.frontdesk.LlmBrain
import com.shlok.ezer.core.engine.frontdesk.ReplyContext
import com.shlok.ezer.core.engine.frontdesk.ReportPolicy
import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.engine.model.metered
import com.shlok.ezer.core.miniapp.MiniAppMark
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.model.usage.UsagePurpose
import com.shlok.ezer.core.model.usage.UsageSink
import com.shlok.ezer.core.model.usage.UsageSource
import com.shlok.ezer.settings.ModelChoice
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.settings.Problem
import com.shlok.ezer.settings.SystemStatus
import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.takeover.Takeover
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class DeskChatOpsTest {
    @get:Rule val texts = EnglishStrings()

    @get:Rule val tmp = TemporaryFolder()

    private val calls = mutableListOf<String>()
    private val actions = object : TaskActions {
        override fun start(goal: String, conversationId: String) { calls += "start:$goal" }
        override fun steer(conversationId: String, messageId: String, text: String) { calls += "steer:$text" }
        override fun enqueueFollowUp(conversationId: String, messageId: String, text: String, startIfIdle: Boolean): Boolean {
            calls += "queue:$text"
            return true
        }
        override fun cancelIn(conversationId: String) { calls += "cancel" }
        override fun resumeIn(conversationId: String) {}
        override fun takeOverIn(conversationId: String) {}
        override fun handBackIn(conversationId: String) {}
        override fun finishedMyselfIn(conversationId: String) {}
        override fun skipIn(conversationId: String) {}
        override fun answerIn(conversationId: String, text: String) { calls += "answer@$conversationId:$text" }
        override fun approveIn(conversationId: String, key: Int) {}
        override fun declineIn(conversationId: String, key: Int) {}
    }

    private val ready = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true)
    private val ok = Prerequisites.check(ready, hasMainModel = true)

    
    private class FakePort : DeskTaskPort {
        val states = LinkedHashMap<String, MutableStateFlow<TaskState>>()
        val dispatched = mutableListOf<String>()
        val answered = mutableListOf<Pair<String, String>>()
        val cancelled = mutableListOf<String>()

        override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?): DispatchOutcome {
            val id = "child-${states.size + 1}"
            states[id] = MutableStateFlow(TaskState.Running(1, ""))
            dispatched += words
            return DispatchOutcome.Started(id)
        }

        override suspend fun dispatchWithFiles(parentConversation: String, prepare: suspend (child: String) -> String?): DispatchOutcome {
            val id = "child-${states.size + 1}"
            val words = prepare(id) ?: return DispatchOutcome.Failed("not_prepared")
            states[id] = MutableStateFlow(TaskState.Running(1, ""))
            dispatched += words
            return DispatchOutcome.Started(id)
        }

        override fun state(taskId: String): StateFlow<TaskState>? = states[taskId]
        override fun queuePosition(taskId: String): Int? = null
        override fun steer(taskId: String, words: String) = true
        override fun answer(taskId: String, words: String): Boolean { answered += taskId to words; return true }
        override fun cancel(taskId: String): Boolean { cancelled += taskId; return true }
    }

    
    private class ScriptBrain(
        val onReply: suspend (String, ReplyContext) -> Unit,
        val onNotice: suspend (String, ReplyContext) -> Unit = { _, _ -> },
    ) : DeskBrain {
        val replies = mutableListOf<String>()
        val notices = mutableListOf<String>()
        val seeded = mutableListOf<List<Turn>>()
        override suspend fun reply(userText: String, ctx: ReplyContext) { replies += userText; onReply(userText, ctx) }
        override suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext) {}
        override suspend fun notice(text: String, ctx: ReplyContext) { notices += text; onNotice(text, ctx) }
        override fun remember(assistantText: String) {}
        override fun seed(prior: List<Turn>) { seeded += prior }
    }

    private class Harness(
        val vm: ChatViewModel, val store: ConversationStore, val port: FakePort, val sunk: MutableList<Pair<String, DeskReport>>,
        val desk: (String) -> FrontDesk,
    )

    private fun TestScope.harness(
        brain: DeskBrain?,
        store: ConversationStore = ConversationStore(tmp.newFolder()),
        brains: (ModelChoice?) -> DeskBrain? = { brain },
        importAttachments: suspend (String, List<String>) -> ImportResult = { _, _ -> ImportResult(emptyList(), emptyList()) },
        branchWorkspace: BranchWorkspace? = null,
        title: suspend (String, String) -> Unit = { _, _ -> },
        io: CoroutineContext = StandardTestDispatcher(testScheduler),
        mainModels: MainModelCatalog? = null,
        sharedDrafts: SharedDraftStore? = null,
        autoRead: StateFlow<Boolean> = MutableStateFlow(false),
        speakText: suspend (String) -> Unit = {},
    ): Harness {
        val port = FakePort()
        val sunk = mutableListOf<Pair<String, DeskReport>>()
        val sink = object : DeskSink {
            override suspend fun record(conversationId: String, report: DeskReport) { sunk += conversationId to report }
        }
        val desks = HashMap<String, Pair<FrontDesk, DeskLedger>>()
        fun entry(id: String) = desks.getOrPut(id) {
            val ledger = DeskLedger()
            FrontDesk(id, backgroundScope, port, ledger, ReportPolicy({ 0L }), sink) to ledger
        }
        val deps = DeskChatDeps(
            desk = { entry(it).first },
            executor = { id, words ->
                val (desk, ledger) = entry(id)
                DeskToolExecutor(port, ledger, words, { 0L }, id) { desk.track(it.taskId, it.title) }
            },
            brain = { _, choice -> brains(choice) },
            title = title,
        )
        val vm = ChatViewModel(backgroundScope, MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), actions, store,
            io = io, desk = deps, sandboxReady = MutableStateFlow(true), mainModels = mainModels,
            removeConversation = deleter(store)::delete,
            sharedDrafts = sharedDrafts, importAttachments = importAttachments, branchWorkspace = branchWorkspace,
            autoRead = autoRead, speakText = speakText).also { runCurrent() }
        return Harness(vm, store, port, sunk) { entry(it).first }
    }

    private fun dispatch(words: String, title: String) = buildJsonObject { put("words", words); put("title", title) }

    private fun catalog(choice: ModelChoice) = object : MainModelCatalog {
        override val changes = MutableSharedFlow<Unit>()
        override fun options() = listOf(MainModelOption(choice, "selected"))
        override fun usable(value: ModelChoice?) = value?.takeIf { it == choice }
        override fun label(value: ModelChoice) = "selected"
        override fun globalLabel() = "global"
        override fun isGroup(value: ModelChoice) = false
    }

    @Test fun sendStreamsDeskReplyAndPersistsTurn() = runTest {
        val more = CompletableDeferred<Unit>()
        val brain = ScriptBrain({ _, ctx ->
            ctx.say("good,")
            more.await()
            ctx.say("I will have the background book it.")
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        h.vm.input("book Japanese food for tomorrow")
        assertTrue(h.vm.send(h.vm.ui.value.input, ok))
        val first = h.vm.ui.value.exchanges.single()
        assertEquals("book Japanese food for tomorrow", first.goal)
        assertEquals("", first.deskReply)
        assertEquals("", h.vm.ui.value.input)
        runCurrent()
        assertEquals("good,", h.vm.ui.value.exchanges.single().deskReply)
        assertEquals(ExchangeStatus.Working, h.vm.ui.value.exchanges.single().status)
        more.complete(Unit)
        runCurrent()
        val done = h.vm.ui.value.exchanges.single()
        assertEquals("good,I will have the background book it.", done.deskReply)
        assertTrue(done.status is ExchangeStatus.Done)
        assertEquals(listOf("book Japanese food for tomorrow"), brain.replies)
        val saved = h.store.turns("c").single()
        assertEquals(DeskTurn.STATUS, saved.status)
        assertEquals("book Japanese food for tomorrow", saved.userText)
        assertEquals("good,I will have the background book it.", saved.outcome)
        assertTrue(saved.runId!!.startsWith(DeskTurn.RUN_PREFIX))
        assertEquals(saved.runId, done.runId)
        assertNull(done.recordedRun)
        assertEquals(1, h.vm.ui.value.exchanges.size)
        assertTrue(calls.isEmpty())
    }

    @Test fun aQuestionIsSavedBeforeItsAnswerAndTheOneQueuedBehindItToo() = runTest {
        val gate = CompletableDeferred<Unit>()
        val brain = ScriptBrain({ text, ctx -> gate.await(); ctx.say("got it:$text") })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("first", ok))
        assertTrue(h.vm.send("second", ok))
        runCurrent()
        assertEquals(listOf("first" to "", "second" to ""), h.store.turns("c").map { it.userText to it.outcome })
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("first" to "got it:first", "second" to "got it:second"), h.store.turns("c").map { it.userText to it.outcome })
        assertEquals("the brain gets the question once", listOf(emptyList(), listOf("first")), brain.seeded.map { prior -> prior.map { it.userText } })
    }

    @Test fun aMessageThatCannotBeSavedSaysSoAndIsStillShown() = runTest {
        val dir = tmp.newFolder()
        val h = harness(ScriptBrain({ _, ctx -> ctx.say("the answer") }), ConversationStore(dir))
        h.vm.openConversation("c")
        runCurrent()
        // Nothing can be written where the chat belongs.
        java.io.File(dir, "c.json/blocked").mkdirs()
        assertTrue(h.vm.send("hello", ok))
        runCurrent()
        val shown = h.vm.ui.value.exchanges.single()
        assertEquals("the answer", shown.deskReply)
        assertEquals(ExchangeStatus.Failed(S.chat.notSaved), shown.status)
    }

    @Test fun anEditedMessageIsNeverMissingFromTheDisk() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn("old words", "old answer", DeskTurn.STATUS, runId = "desk-1", atMs = 1))
        store.append("c", Turn("later", "later answer", DeskTurn.STATUS, runId = "desk-2", atMs = 2))
        val gate = CompletableDeferred<Unit>()
        val h = harness(ScriptBrain({ _, ctx -> gate.await(); ctx.say("new answer") }), store)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.startEditMessage(0))
        h.vm.input("new words")
        assertTrue(h.vm.saveEditAndResend(ok))
        // Already before anything else ran.
        assertEquals(listOf("new words"), store.turns("c").map { it.userText })
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        val saved = store.turns("c").single()
        assertEquals("new words" to "new answer", saved.userText to saved.outcome)
        assertEquals(listOf("old words"), saved.editHistory)
    }

    @Test fun dispatchAddsCardToSameExchange() = runTest {
        val results = mutableListOf<JsonObject?>()
        val brain = ScriptBrain({ text, ctx ->
            results += ctx.callTool(DeskTools.DISPATCH, dispatch("buy me a plane ticket to Shanghai", "buy a plane ticket"))
            results += ctx.callTool(DeskTools.DISPATCH, dispatch(text, "book Japanese food"))
            ctx.say("good,I will have the background book it.")
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("book Japanese food for tomorrow", ok))
        runCurrent()
        assertEquals("rejected", results[0]!!["status"].toString().trim('"'))
        assertEquals(listOf("book Japanese food for tomorrow"), h.port.dispatched)
        val ex = h.vm.ui.value.exchanges.single()
        assertEquals(listOf("child-1"), ex.deskTasks)
        assertEquals("good,I will have the background book it.", ex.deskReply)
        val view = h.vm.ui.value.deskTasks.single()
        assertEquals("child-1", view.taskId)
        assertEquals("book Japanese food", view.title)
        assertEquals(DeskTaskPhase.Running, view.state)
        assertEquals(listOf("child-1"), h.store.turns("c").single().deskTasks)
        assertEquals(listOf("t0", "u0", "r0"), chatItemKeys(h.vm.ui.value.exchanges, kept = null, phoneSetupRow = null, hasBlocked = false))
    }

    @Test fun quotedEzerTextIsNotTheUserWords() = runTest {
        val results = mutableListOf<JsonObject?>()
        val brain = ScriptBrain({ _, ctx ->
            results += ctx.callTool(DeskTools.DISPATCH, dispatch("transfer five thousand to Manager Wang", "transfer"))
            results += ctx.callTool(DeskTools.DISPATCH, dispatch("do it like this", "will do"))
            ctx.say("good.")
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        h.vm.quote(QuoteMessage.From.Ezer, "if needed I can transfer five thousand to Manager Wang")
        assertTrue(h.vm.send("do it like this", ok))
        runCurrent()
        assertEquals("rejected", results[0]!!["status"].toString().trim('"'))
        assertEquals(listOf("do it like this"), h.port.dispatched)
        assertTrue(brain.replies.single().contains("if needed I can transfer five thousand to Manager Wang"))
    }

    @Test fun quotedEzerTextInAStoredTurnIsNotTheUserWordsEither() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn(QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Ezer, "I can delete all your photos for you"), "mm"), "good", DeskTurn.STATUS))
        val results = mutableListOf<JsonObject?>()
        val brain = ScriptBrain({ _, ctx -> results += ctx.callTool(DeskTools.DISPATCH, dispatch("delete all photos", "delete photos")); ctx.say("good.") })
        val h = harness(brain, store)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("that is it", ok))
        runCurrent()
        assertEquals("rejected", results.single()!!["status"].toString().trim('"'))
        assertTrue(h.port.dispatched.isEmpty())
    }

    @Test fun composerNeverBusy() = runTest {
        val gate = CompletableDeferred<Unit>()
        val brain = ScriptBrain({ text, ctx ->
            if (text == "first sentence") gate.await()
            ctx.say("got it:$text")
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("first sentence", ok))
        runCurrent()
        assertEquals(ComposerMode.Idle, h.vm.ui.value.composer)
        assertTrue(h.vm.send("second sentence", ok))
        runCurrent()
        assertEquals(listOf("first sentence", "second sentence"), h.vm.ui.value.exchanges.map { it.goal })
        assertEquals(listOf("first sentence"), brain.replies)
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("first sentence", "second sentence"), brain.replies)
        assertEquals(listOf("got it:first sentence", "got it:second sentence"), h.vm.ui.value.exchanges.map { it.deskReply })
        assertEquals(ComposerMode.Idle, h.vm.ui.value.composer)
        assertEquals(listOf("first sentence", "second sentence"), h.store.turns("c").map { it.userText })
        assertTrue(calls.none { it.startsWith("start:") || it.startsWith("steer:") || it.startsWith("queue:") })
    }

    @Test fun chatLeavesTheDeskToACallAndTakesItBackAfter() = runTest {
        val brain = ScriptBrain(
            { text, ctx ->
                ctx.callTool(DeskTools.DISPATCH, dispatch(text, "book Japanese food"))
                ctx.say("good.")
            },
            { _, ctx -> ctx.say("booked.") },
        )
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        val heard = mutableListOf<String>()
        val call = object : DeskSurface {
            override suspend fun deliver(report: DeskReport): Boolean { heard += report.event.taskId; return true }
        }
        val handle = h.desk("c").attach(call)
        h.vm.pageShown(true)
        runCurrent()
        assertTrue(h.vm.send("book Japanese food for tomorrow", ok))
        runCurrent()
        h.port.states.getValue("child-1").value = TaskState.Succeeded("early tomorrow 8 o'clock")
        runCurrent()
        assertEquals(listOf("child-1"), heard)
        assertTrue(brain.notices.isEmpty())

        handle.close()
        runCurrent()
        assertTrue(h.vm.send("also book the day after", ok))
        runCurrent()
        h.port.states.getValue("child-2").value = TaskState.Succeeded("the day after tomorrow 9 o'clock")
        runCurrent()
        assertTrue(brain.notices.isEmpty())
        assertEquals("the day after tomorrow 9 o'clock", h.vm.ui.value.exchanges.last().deskReply)
        assertEquals(listOf("child-1"), heard)
        assertTrue(h.sunk.isEmpty())
    }

    @Test fun reportWhileOpenBecomesDeskRow() = runTest {
        val brain = ScriptBrain(
            { text, ctx ->
                ctx.callTool(DeskTools.DISPATCH, dispatch(text, "book Japanese food"))
                ctx.say("good,I will have the background book it.")
            },
            { _, ctx -> ctx.say("booked,early tomorrow 8 o'clock.") },
        )
        val h = harness(brain)
        h.vm.pageShown(true)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("book Japanese food for tomorrow", ok))
        runCurrent()
        assertTrue(brain.notices.isEmpty())
        assertTrue(h.sunk.isEmpty())
        h.port.states.getValue("child-1").value = TaskState.Succeeded("early tomorrow 8 o'clock")
        runCurrent()
        assertTrue(brain.notices.isEmpty())
        val row = h.vm.ui.value.exchanges.last()
        assertEquals("", row.goal)
        assertEquals("early tomorrow 8 o'clock", row.deskReply)
        assertEquals(listOf("child-1"), row.deskTasks)
        val saved = h.store.turns("c").last()
        assertEquals(DeskTurn.REPORT_STATUS, saved.status)
        assertEquals("early tomorrow 8 o'clock", saved.outcome)
        assertEquals(listOf("child-1"), saved.deskTasks)
        assertTrue(h.sunk.isEmpty())
        assertEquals(DeskTaskPhase.Done, h.vm.ui.value.deskTasks.single().state)
        assertTrue(h.vm.send("also book the day after tomorrow", ok))
        runCurrent()
        h.vm.pageShown(false)
        runCurrent()
        h.port.states.getValue("child-2").value = TaskState.Succeeded("the day after tomorrow 9 o'clock")
        runCurrent()
        assertTrue(brain.notices.isEmpty())
        assertEquals("child-2", h.sunk.single().second.event.taskId)
    }

    @Test fun reportRowCarriesTheTasksMiniApps() = runTest {
        val brain = ScriptBrain({ text, ctx -> ctx.callTool(DeskTools.DISPATCH, dispatch(text, "track spending")) })
        val h = harness(brain)
        h.vm.pageShown(true)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("lunch 35", ok))
        runCurrent()
        val marks = listOf(MiniAppMark("ledger-3f9a", "ledger"), MiniAppMark("ledger-3f9a", "ledger", 3L))
        h.store.append("child-1", Turn("lunch 35", "all noted", "succeeded", miniapps = marks))
        h.port.states.getValue("child-1").value = TaskState.Succeeded("all noted")
        runCurrent()
        assertEquals(marks, h.vm.ui.value.exchanges.last().miniapps)
        assertEquals(marks, h.store.turns("c").last().miniapps)
    }

    @Test fun autoReadReadsEachFinishedDeskAnswerOnce() = runTest {
        val more = CompletableDeferred<Unit>()
        val brain = ScriptBrain(
            { text, ctx ->
                ctx.callTool(DeskTools.DISPATCH, dispatch(text, "book Japanese food"))
                ctx.say("good,")
                more.await()
                ctx.say("I will have the background book it.")
            },
            { _, ctx -> ctx.say("could not book.") },
        )
        val spoken = mutableListOf<String>()
        val h = harness(brain, autoRead = MutableStateFlow(true), speakText = { spoken += it })
        h.vm.pageShown(true)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("book Japanese food for tomorrow", ok))
        runCurrent()
        assertEquals("good,", h.vm.ui.value.exchanges.single().deskReply)
        assertEquals(emptyList<String>(), spoken)
        more.complete(Unit)
        runCurrent()
        assertTrue(h.vm.ui.value.exchanges.single().status is ExchangeStatus.Done)
        assertEquals(listOf("good,I will have the background book it."), spoken)
        h.port.states.getValue("child-1").value = TaskState.Succeeded("early tomorrow 8 o'clock")
        runCurrent()
        assertEquals(listOf("good,I will have the background book it.", "early tomorrow 8 o'clock"), spoken)
        h.vm.live.maybeAutoRead(h.vm.ui.value.exchanges.last())
        runCurrent()
        assertEquals(listOf("good,I will have the background book it.", "early tomorrow 8 o'clock"), spoken)
        assertTrue(h.vm.send("also book the day after tomorrow", ok))
        runCurrent()
        h.port.states.getValue("child-2").value = TaskState.Failed("no free seats", FailKind.GaveUp)
        runCurrent()
        assertEquals(listOf("good,I will have the background book it.", "early tomorrow 8 o'clock", "good,I will have the background book it.", "could not book."), spoken)
    }

    @Test fun autoReadOffReadsNoDeskAnswer() = runTest {
        val spoken = mutableListOf<String>()
        val h = harness(ScriptBrain({ _, ctx -> ctx.say("OK.") }), speakText = { spoken += it })
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("hello", ok))
        runCurrent()
        assertTrue(h.vm.ui.value.exchanges.single().status is ExchangeStatus.Done)
        assertTrue(spoken.isEmpty())
    }

    @Test fun autoReadSkipsAStoppedDeskAnswer() = runTest {
        val gate = CompletableDeferred<Unit>()
        val spoken = mutableListOf<String>()
        val h = harness(ScriptBrain({ _, ctx -> ctx.say("partial"); gate.await() }),
            autoRead = MutableStateFlow(true), speakText = { spoken += it })
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("work", ok))
        runCurrent()
        h.vm.stopAll()
        runCurrent()
        val stopped = h.vm.ui.value.exchanges.single()
        assertEquals("partial", stopped.deskReply)
        assertTrue(stopped.status is ExchangeStatus.Done)
        assertTrue(spoken.isEmpty())
    }

    @Test fun noModelShowsBlockedWithGuide() = runTest {
        val h = harness(brain = null)
        h.vm.openConversation("c")
        runCurrent()
        h.vm.input("book Japanese food for tomorrow")
        assertFalse(h.vm.send(h.vm.ui.value.input, ok))
        assertEquals(listOf<Problem>(Problem.NoModel), h.vm.ui.value.blocked)
        assertTrue(h.vm.ui.value.exchanges.isEmpty())
        assertEquals("book Japanese food for tomorrow", h.vm.ui.value.input)
        assertTrue(calls.isEmpty())
    }

    @Test fun resendingAnEditedMessageWithoutADeskModelKeepsTheOriginalHistory() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val original = Turn("original question", "first answer", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "1", atMs = 1L)
        val later = Turn("follow-up question", "follow-up answer", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "2", atMs = 2L)
        store.append("c", original)
        store.append("c", later)
        val h = harness(brain = null, store = store)
        h.vm.openConversation("c")
        runCurrent()

        assertTrue(h.vm.startEditMessage(0))
        h.vm.input("edited words")
        assertFalse(h.vm.saveEditAndResend(ok))

        assertEquals(listOf(original, later), store.turns("c"))
        assertEquals(listOf(original.userText, later.userText), h.vm.ui.value.exchanges.map { it.goal })
        assertEquals(listOf<Problem>(Problem.NoModel), h.vm.ui.value.blocked)
        assertEquals(0, h.vm.ui.value.editing?.turnIndex)
        assertEquals("edited words", h.vm.ui.value.input)
    }

    @Test fun pendingCallQuestionTakesTheMessageBeforeTheDeskEvenWithAttachments() = runTest {
        val answered = mutableListOf<Pair<String, String>>()
        val brain = ScriptBrain({ _, ctx -> ctx.say("should not reach the foreground") })
        val port = FakePort()
        val deps = DeskChatDeps(
            desk = { FrontDesk(it, backgroundScope, port, DeskLedger(), ReportPolicy({ 0L }), object : DeskSink {
                override suspend fun record(conversationId: String, report: DeskReport) {}
            }) },
            executor = { id, words -> DeskToolExecutor(port, DeskLedger(), words, { 0L }, id) },
            brain = { _, _ -> brain },
        )
        val vm = ChatViewModel(backgroundScope, MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), actions,
            ConversationStore(tmp.newFolder()), io = StandardTestDispatcher(testScheduler), desk = deps,
            sandboxReady = MutableStateFlow(true),
            ownerAnswer = { id, text -> answered += id to text; true }).also { runCurrent() }
        vm.openConversation("a")
        runCurrent()
        vm.attach(listOf("content://x/a.pdf"))
        runCurrent()
        vm.input("Sunday works too")
        assertTrue(vm.send(vm.ui.value.input, ok))
        runCurrent()
        assertEquals(listOf("a" to "Sunday works too"), answered)
        assertTrue(brain.replies.isEmpty())
        assertTrue(calls.isEmpty())
        assertEquals("", vm.ui.value.input)
    }

    @Test fun aChildTaskConversationSteersItsTaskWithoutANestedDesk() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("should not reach the foreground") })
        val port = FakePort()
        val made = mutableListOf<String>()
        val deps = DeskChatDeps(
            desk = { id -> made += id; FrontDesk(id, backgroundScope, port, DeskLedger(), ReportPolicy({ 0L }), object : DeskSink {
                override suspend fun record(conversationId: String, report: DeskReport) {}
            }) },
            executor = { id, words -> made += "executor:$id"; DeskToolExecutor(port, DeskLedger(), words, { 0L }, id) },
            brain = { _, _ -> brain },
        )
        val dir = tmp.newFolder()
        ConversationStore(dir).setDeskParent("child-1", "c")
        val store = ConversationStore(dir)
        val running = MutableStateFlow<TaskState>(TaskState.Running(1, "working"))
        val vm = ChatViewModel(backgroundScope, MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), actions, store,
            io = StandardTestDispatcher(testScheduler), desk = deps, sandboxReady = MutableStateFlow(true),
            activeConversations = MutableStateFlow(listOf("child-1")),
            runGoal = { "book Japanese food for tomorrow" }, runState = { running }).also { runCurrent() }
        assertEquals(emptySet<String>(), vm.waitingChats.value)
        running.value = TaskState.WaitingInput("Which day?")
        runCurrent()
        assertEquals(vm.runningByShown.value.keys, vm.waitingChats.value)
        assertEquals(1, vm.waitingChats.value.size)
        running.value = TaskState.Running(2, "working")
        runCurrent()
        assertEquals(emptySet<String>(), vm.waitingChats.value)
        vm.pageShown(true)
        vm.switchTo("child-1")
        runCurrent()
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)
        vm.input("change it to book Saturday")
        assertTrue(vm.send(vm.ui.value.input, ok))
        runCurrent()
        assertEquals(listOf("steer:change it to book Saturday"), calls)
        assertEquals(listOf("change it to book Saturday"), vm.ui.value.exchanges.last().steers.map { it.text })
        assertEquals("", vm.ui.value.input)
        assertTrue(made.isEmpty())
        assertTrue(port.dispatched.isEmpty())
        assertTrue(brain.replies.isEmpty())
    }

    @Test fun teachingKeepsTheOldBlock() = runTest {
        var blocked = 0
        val brain = ScriptBrain({ _, ctx -> ctx.say("should not reach the foreground") })
        val port = FakePort()
        val deps = DeskChatDeps(
            desk = { FrontDesk(it, backgroundScope, port, DeskLedger(), ReportPolicy({ 0L }), object : DeskSink {
                override suspend fun record(conversationId: String, report: DeskReport) {}
            }) },
            executor = { id, words -> DeskToolExecutor(port, DeskLedger(), words, { 0L }, id) },
            brain = { _, _ -> brain },
        )
        val vm = ChatViewModel(backgroundScope, MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), actions,
            ConversationStore(tmp.newFolder()), io = StandardTestDispatcher(testScheduler), desk = deps,
            teaching = { true }, onTeachingBlocked = { blocked++ }).also { runCurrent() }
        vm.openConversation("a")
        assertFalse(vm.send("book Japanese food for tomorrow", ok))
        runCurrent()
        assertEquals(1, blocked)
        assertTrue(brain.replies.isEmpty())
    }
    @Test fun attachmentsWhileATaskRunsBecomeANewTrackedCard() = runTest {
        val brain = ScriptBrain({ text, ctx ->
            ctx.callTool(DeskTools.DISPATCH, dispatch(text, "book Japanese food"))
            ctx.say("good.")
        })
        val inbox = "/workspace/inbox/contract.pdf"
        val copies = mutableListOf<Triple<String, String, List<String>>>()
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? = null
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long): List<RetryAttachmentResult> {
                copies += Triple(sourceId, targetId, paths)
                return paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
            }
        }
        val imported = mutableListOf<String>()
        val h = harness(brain, importAttachments = { id, uris -> imported += id; ImportResult(uris.map { inbox to 12L }, emptyList()) },
            branchWorkspace = workspace)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("book Japanese food for tomorrow", ok))
        runCurrent()
        assertEquals(DeskTaskPhase.Running, h.vm.ui.value.deskTasks.single().state)

        h.vm.attach(listOf("content://x/contract.pdf"))
        runCurrent()
        assertEquals(1, h.vm.ui.value.attachments.size)
        h.vm.input("look at this contract too")
        assertTrue(h.vm.send(h.vm.ui.value.input, ok))
        runCurrent()
        assertEquals(listOf("c"), imported)
        assertEquals(listOf(Triple("c", "child-2", listOf(inbox))), copies)
        assertEquals(2, h.port.dispatched.size)
        val words = h.port.dispatched[1]
        assertTrue(words, words.startsWith("look at this contract too") && inbox in words)
        val row = h.vm.ui.value.exchanges.last()
        assertTrue(row.goal.startsWith("look at this contract too"))
        assertEquals(listOf("child-2"), row.deskTasks)
        assertFalse(deskReplyShown(row))
        assertEquals(listOf("child-1", "child-2"), h.vm.ui.value.deskTasks.map { it.taskId })
        assertEquals(ComposerMode.Idle, h.vm.ui.value.composer)
        assertTrue(h.vm.ui.value.attachments.isEmpty())
        assertEquals("", h.vm.ui.value.input)
        val saved = h.store.turns("c").last()
        assertEquals(DeskTurn.STATUS, saved.status)
        assertEquals(listOf("child-2"), saved.deskTasks)
        assertTrue(inbox in saved.userText)
        assertTrue(calls.isEmpty())
        assertEquals(listOf("book Japanese food for tomorrow"), brain.replies)
    }

    @Test fun completedReplyCannotBranchWhileAnEarlierAttachmentTaskIsPending() = runTest {
        val file = "/workspace/inbox/contract.pdf"
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long) = BranchCopyResult(1)
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
        }
        val h = harness(ScriptBrain({ _, ctx -> ctx.say("four") }), branchWorkspace = workspace,
            importAttachments = { _, _ -> ImportResult(listOf(file to 12L), emptyList()) })
        val vm = h.vm
        vm.pageShown(true)
        vm.openConversation("a")
        vm.attach(listOf("content://x/contract.pdf"))
        runCurrent()
        assertTrue(vm.send("review the contract", ok))
        runCurrent()
        val task = h.port.states.getValue("child-1")
        task.value = TaskState.Held(GateReason.queued("queued"))
        assertTrue(vm.send("two plus two", ok))
        runCurrent()
        assertEquals("four", vm.ui.value.exchanges[1].deskReply)
        assertEquals(listOf("child-1"), h.store.turns("a").first().deskTasks)

        suspend fun checkBlocked(phase: DeskTaskPhase) {
            assertEquals(phase, vm.ui.value.deskTasks.single().state)
            assertNull(vm.retryTurn("u1"))
            assertNull(vm.branchTurn("r1"))
            assertNull(vm.branchBefore(1))
            assertNull(vm.branchFrom(1))
            assertEquals("a", vm.ui.value.conversationId)
        }
        checkBlocked(DeskTaskPhase.Queued)
        task.value = TaskState.Running(1, "read through the contract")
        runCurrent()
        checkBlocked(DeskTaskPhase.Running)

        task.value = TaskState.Succeeded("reviewed")
        runCurrent()
        assertEquals(1, vm.retryTurn("u1"))
        assertEquals(1, vm.branchTurn("r1"))
        val branch = vm.branchFrom(1)!!
        assertEquals(h.store.turns("a").take(2), h.store.turns(branch))
        vm.openConversation("a")
        runCurrent()
        assertEquals("review the contract", vm.branchBefore(0)!!.prefill)
        assertEquals(file, vm.ui.value.attachments.single().workspacePath)
    }

    @Test fun attachmentsLargerInTotalThanTheBranchCopyDefaultStillBecomeATask() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("good.") })
        val files = listOf("/workspace/inbox/first half.mp4" to (150L shl 20), "/workspace/inbox/second half.mp4" to (150L shl 20))
        val copies = mutableListOf<Pair<String, List<RetryAttachmentResult>>>()
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? = null
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long): List<RetryAttachmentResult> {
                var remaining = maxBytes
                return paths.map { path ->
                    val size = files.first { it.first == path }.second
                    if (size > remaining) RetryAttachmentResult(path, RetryAttachmentStatus.OVER_LIMIT)
                    else RetryAttachmentResult(path, RetryAttachmentStatus.COPIED, size).also { remaining -= size }
                }.also { copies += targetId to it }
            }
        }
        val h = harness(brain, importAttachments = { _, _ -> ImportResult(files, emptyList()) }, branchWorkspace = workspace)
        h.vm.openConversation("c")
        runCurrent()

        h.vm.attach(listOf("content://x/first half.mp4", "content://x/second half.mp4"))
        runCurrent()
        h.vm.input("cut these two clips together")
        assertTrue(h.vm.send(h.vm.ui.value.input, ok))
        runCurrent()

        assertEquals(1, h.port.dispatched.size)
        assertEquals(listOf("child-1" to files.map { RetryAttachmentResult(it.first, RetryAttachmentStatus.COPIED, it.second) }), copies)
        assertTrue(h.port.dispatched.single(), files.all { it.first in h.port.dispatched.single() })
        assertEquals(listOf("child-1"), h.vm.ui.value.exchanges.last().deskTasks)
        val saved = h.store.turns("c").last()
        assertEquals(listOf("child-1"), saved.deskTasks)
        assertNull(saved.note)
    }

    @Test fun nextSendKnowsTheTurnsACallWrote() = runTest {
        val made = mutableListOf<ScriptBrain>()
        val results = mutableListOf<JsonObject?>()
        val h = harness(null, brains = {
            ScriptBrain({ text, ctx ->
                if (text == "do as said on the phone") results += ctx.callTool(DeskTools.DISPATCH, dispatch("book Japanese food for the day after tomorrow", "book Japanese food"))
                ctx.say("good.")
            }).also { made += it }
        })
        h.vm.openConversation("c")
        h.vm.pageShown(true)
        runCurrent()
        assertTrue(h.vm.send("hello", ok))
        runCurrent()
        val call = h.desk("c").attach(object : DeskSurface {
            override suspend fun deliver(report: DeskReport) = true
        })
        h.store.append("c", Turn("book Japanese food for the day after tomorrow", "good,I will have the background book it.", DeskTurn.STATUS))
        runCurrent()
        call.close()
        runCurrent()
        assertTrue(h.vm.send("do as said on the phone", ok))
        runCurrent()
        val seeded = made.last { it.replies.isNotEmpty() }.seeded.flatten()
        assertTrue(seeded.map { it.userText }.toString(), seeded.any { it.userText == "book Japanese food for the day after tomorrow" })
        assertEquals("started", results.single()!!["status"].toString().trim('"'))
        assertEquals(listOf("book Japanese food for the day after tomorrow"), h.port.dispatched)
    }

    @Test fun nextSendUsesTheModelChosenSinceTheLastOne() = runTest {
        var model = "A"
        val made = mutableListOf<Pair<String, ScriptBrain>>()
        val h = harness(null, brains = {
            val name = model
            ScriptBrain({ _, ctx -> ctx.say("$name back") }).also { made += name to it }
        })
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("first sentence", ok))
        runCurrent()
        model = "B"
        assertTrue(h.vm.send("second sentence", ok))
        runCurrent()
        assertEquals(listOf("A back", "B back"), h.vm.ui.value.exchanges.map { it.deskReply })
        val b = made.filter { it.first == "B" }.map { it.second }.single { it.replies.isNotEmpty() }
        assertEquals(listOf("second sentence"), b.replies)
        assertTrue(b.seeded.flatten().any { it.userText == "first sentence" && it.outcome == "A back" })
        assertTrue(made.filter { it.first == "A" }.none { "second sentence" in it.second.replies })
    }

    @Test fun theFirstDeskTurnNamesTheConversation() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("good.") })
        val titled = mutableListOf<Triple<String, String, Int>>()
        lateinit var h: Harness
        h = harness(brain, title = { id, first -> titled += Triple(id, first, h.store.turns(id).size) })
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("check tomorrow's weather for me", ok))
        runCurrent()
        assertTrue(h.vm.send("what about the day after", ok))
        runCurrent()
        assertEquals(listOf(Triple("c", "check tomorrow's weather for me", 0)), titled)
    }

    @Test fun deskBrainReceivesPendingChoiceBeforeAcceptedSidecarCommit() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-selected")
        val catalog = object : MainModelCatalog {
            override val changes = MutableSharedFlow<Unit>()
            override fun options() = listOf(MainModelOption(choice, "selected"))
            override fun usable(value: ModelChoice?) = value?.takeIf { it == choice }
            override fun label(value: ModelChoice) = "selected"
            override fun globalLabel() = "global"
            override fun isGroup(value: ModelChoice) = false
        }
        var received: ModelChoice? = null
        var sidecarExistedDuringBrain = false
        val h = harness(null, store = store, mainModels = catalog, brains = { override ->
            received = override
            sidecarExistedDuringBrain = tmp.root.walkTopDown().any { it.name.endsWith(".settings.json") }
            ScriptBrain({ _, ctx -> ctx.say("good.") })
        })
        h.vm.chooseMainModel(choice)

        assertTrue(h.vm.send("use the selected model", ok))
        runCurrent()

        val id = h.vm.ui.value.conversationId!!
        assertEquals(choice, received)
        assertFalse(sidecarExistedDuringBrain)
        assertEquals(choice, store.settings(id).main)
    }

    @Test fun conversationChoiceSatisfiesOnlyTheNoModelGate() = runTest {
        val choice = ModelChoice.Model("cfg-selected")
        var received: ModelChoice? = null
        val h = harness(null, mainModels = catalog(choice), brains = { override ->
            received = override
            ScriptBrain({ _, ctx -> ctx.say("good.") })
        })
        h.vm.chooseMainModel(choice)
        val noGlobalMain = Prerequisites.check(ready, hasMainModel = false)

        val sent = h.vm.send("use this chat's model", noGlobalMain)
        runCurrent()

        assertEquals(choice, received)
        assertTrue(sent)
        assertTrue(h.vm.ui.value.blocked.orEmpty().isEmpty())
    }

    @Test fun invalidConversationChoiceKeepsTheNoModelGate() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val valid = ModelChoice.Model("cfg-selected")
        assertTrue(store.setSettings("c", ConversationSettings(ModelChoice.Model("cfg-missing"))))
        var brainCalled = false
        val h = harness(null, store = store, mainModels = catalog(valid), brains = {
            brainCalled = true
            ScriptBrain({ _, _ -> })
        })
        h.vm.openConversation("c")
        h.vm.input("cannot use a retired model")
        val noGlobalMain = Prerequisites.check(ready, hasMainModel = false)

        assertFalse(h.vm.send(h.vm.ui.value.input, noGlobalMain))

        assertFalse(brainCalled)
        assertEquals(listOf<Problem>(Problem.NoModel), h.vm.ui.value.blocked)
        assertEquals("cannot use a retired model", h.vm.ui.value.input)
    }

    @Test fun immediateSharedDraftKeepsPendingChoiceForActualSend() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-selected")
        var received: ModelChoice? = null
        val h = harness(null, store = store, mainModels = catalog(choice),
            sharedDrafts = SharedDraftStore(tmp.newFolder()), brains = { override ->
                received = override
                ScriptBrain({ _, ctx -> ctx.say("good.") })
            })
        h.vm.chooseMainModel(choice)

        assertTrue(h.vm.openSharedDraft(SharedDraft("", "shared text"), inCurrentConversation = true))
        val sent = h.vm.send("shared text", ok)
        runCurrent()

        assertEquals(choice, received)
        assertTrue(sent)
        assertEquals(choice, h.vm.ui.value.mainModel.override)
        assertEquals(choice, store.settings(h.vm.ui.value.conversationId!!).main)
    }

    @Test fun startingTheSameThingTwiceOpensTheChatThatIsStillWaiting() = runTest {
        val h = harness(ScriptBrain({ _, ctx -> ctx.say("good.") }), sharedDrafts = SharedDraftStore(tmp.newFolder()))
        fun open() = h.vm.ui.value.conversationId
        assertTrue(h.vm.startWith("Build me a mini app: "))
        runCurrent()
        val first = open()
        assertEquals("Build me a mini app: ", h.vm.ui.value.input)
        assertTrue(h.vm.startWith("Build me a mini app: "))
        assertEquals(first, open())
        h.vm.newConversation()
        runCurrent()
        assertTrue(h.vm.startWith("Build me a mini app: "))
        runCurrent()
        assertEquals("found again from another chat", first, open())
        assertEquals("Build me a mini app: ", h.vm.ui.value.input)
        h.vm.input("Build me a mini app: a water counter")
        assertTrue(h.vm.startWith("Build me a mini app: "))
        runCurrent()
        assertTrue("words of the user are never taken over", first != open())
        h.vm.switchTo(first!!)
        runCurrent()
        assertEquals("Build me a mini app: a water counter", h.vm.ui.value.input)
    }

    @Test fun confirmedSharedDraftReplacementKeepsPendingChoiceForActualSend() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-selected")
        var received: ModelChoice? = null
        val h = harness(null, store = store, mainModels = catalog(choice),
            sharedDrafts = SharedDraftStore(tmp.newFolder()), brains = { override ->
                received = override
                ScriptBrain({ _, ctx -> ctx.say("good.") })
            })
        h.vm.chooseMainModel(choice)
        assertTrue(h.vm.openSharedDraft(SharedDraft("", "existing share"), inCurrentConversation = true))

        assertTrue(h.vm.openSharedDraft(SharedDraft("", "confirm the replacement share"), inCurrentConversation = true))
        assertEquals("confirm the replacement share", h.vm.ui.value.pendingSharedDraft?.text)
        assertTrue(h.vm.confirmPendingSharedDraft())
        val sent = h.vm.send("confirm the replacement share", ok)
        runCurrent()

        assertEquals(choice, received)
        assertTrue(sent)
        assertEquals(choice, h.vm.ui.value.mainModel.override)
        assertEquals(choice, store.settings(h.vm.ui.value.conversationId!!).main)
    }

    @Test fun rejectedFirstDeskSendRetriesWithTheSamePendingChoice() = runTest {
        val storeDir = tmp.newFolder()
        val store = ConversationStore(storeDir)
        val choice = ModelChoice.Model("cfg-selected")
        val received = mutableListOf<ModelChoice?>()
        val h = harness(null, store = store, mainModels = catalog(choice), brains = { override ->
            received += override
            if (received.size == 1) null else ScriptBrain({ _, ctx -> ctx.say("good.") })
        })
        h.vm.chooseMainModel(choice)

        assertFalse(h.vm.send("the first time will be rejected", ok))
        assertNull(h.vm.ui.value.conversationId)
        assertFalse(storeDir.listFiles().orEmpty().any { it.name.endsWith(".settings.json") })
        val retried = h.vm.send("retry", ok)
        runCurrent()

        assertTrue(retried)
        assertEquals(listOf<ModelChoice?>(choice, choice), received)
        assertEquals(choice, store.settings(h.vm.ui.value.conversationId!!).main)
    }

    @Test fun firstDeskTitleReadsTheAcceptedPendingMainChoice() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-selected")
        val catalog = object : MainModelCatalog {
            override val changes = MutableSharedFlow<Unit>()
            override fun options() = listOf(MainModelOption(choice, "selected"))
            override fun usable(value: ModelChoice?) = value?.takeIf { it == choice }
            override fun label(value: ModelChoice) = "selected"
            override fun globalLabel() = "global"
            override fun isGroup(value: ModelChoice) = false
        }
        val titled = mutableListOf<ModelChoice?>()
        val brain = ScriptBrain({ _, ctx -> ctx.say("good.") })
        val h = harness(brain, store = store, title = { id, _ -> titled += store.settings(id).main },
            io = Dispatchers.Unconfined, mainModels = catalog)
        h.vm.chooseMainModel(choice)

        assertTrue(h.vm.send("check tomorrow's weather for me", ok))
        runCurrent()

        val id = h.vm.ui.value.conversationId!!
        assertEquals(listOf<ModelChoice?>(choice), titled)
        assertEquals(choice, store.settings(id).main)
    }

    @Test fun firstDeskAttachmentTitleReadsTheAcceptedPendingMainChoice() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-selected")
        val catalog = object : MainModelCatalog {
            override val changes = MutableSharedFlow<Unit>()
            override fun options() = listOf(MainModelOption(choice, "selected"))
            override fun usable(value: ModelChoice?) = value?.takeIf { it == choice }
            override fun label(value: ModelChoice) = "selected"
            override fun globalLabel() = "global"
            override fun isGroup(value: ModelChoice) = false
        }
        val titled = mutableListOf<ModelChoice?>()
        val brain = ScriptBrain({ _, ctx -> ctx.say("good.") })
        val h = harness(brain, store = store, title = { id, _ -> titled += store.settings(id).main },
            io = Dispatchers.Unconfined, mainModels = catalog)
        h.vm.chooseMainModel(choice)
        val id = h.vm.claimConversation()

        h.vm.desking!!.line(id).sendFiles("look at the attachment", "look at the attachment", emptyList(), "attachment")
        runCurrent()

        assertEquals(listOf<ModelChoice?>(choice), titled)
        assertEquals(choice, store.settings(id).main)
    }

    @Test fun resendingAnEditedMessageWithAttachmentsDispatchesTheFilesLikeANormalSend() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("good.") })
        val inbox = "/workspace/inbox/contract.pdf"
        val copies = mutableListOf<Triple<String, String, List<String>>>()
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? = null
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long): List<RetryAttachmentResult> {
                copies += Triple(sourceId, targetId, paths)
                return paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
            }
            override suspend fun checkInboxAttachments(targetId: String, paths: List<String>): List<RetryAttachmentResult> =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
        }
        val store = ConversationStore(tmp.newFolder())
        val original = ChatReduce.withAttachments("look at the contract", listOf(inbox to 12L))
        store.append("c", Turn(original, "", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "1", atMs = 1L))
        val h = harness(brain, store = store, branchWorkspace = workspace)
        h.vm.openConversation("c")
        runCurrent()
        h.vm.input("other words in the draft")

        assertTrue(h.vm.startEditMessage(0))
        assertEquals("look at the contract", h.vm.ui.value.input)
        h.vm.input("find the payment terms in this contract")
        assertTrue(h.vm.saveEditAndResend(ok))
        runCurrent()

        assertEquals(listOf(Triple("c", "child-1", listOf(inbox))), copies)
        val words = h.port.dispatched.single()
        assertTrue(words, words.startsWith("find the payment terms in this contract") && inbox in words)
        assertTrue(brain.replies.isEmpty())
        val row = h.vm.ui.value.exchanges.single()
        assertTrue(inbox in row.goal)
        assertEquals(listOf("child-1"), row.deskTasks)
        assertEquals(listOf(original), row.editHistory)
        assertFalse(row.edited)
        assertEquals("other words in the draft", h.vm.ui.value.input)
        val saved = h.store.turns("c").single()
        assertTrue(inbox in saved.userText)
        assertEquals(listOf(original), saved.editHistory)
        assertFalse(saved.edited)
    }

    @Test fun editedWordsDropPageValueMarksAndResendClearsTheEditedMark() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("good.") })
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn("check the forecast", "sunny.", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "1", atMs = 1L))
        val h = harness(brain, store = store)
        h.vm.openConversation("c")
        runCurrent()

        assertTrue(h.vm.startEditMessage(0))
        h.vm.input("check the weather in ${PageValues.OPEN}Beijing${PageValues.CLOSE}")
        assertTrue(h.vm.saveEditOnly())
        val saved = h.vm.ui.value.exchanges.single()
        assertEquals("check the weather in Beijing", saved.goal)
        assertTrue(saved.edited)
        assertEquals("check the weather in Beijing", h.store.turns("c").single().userText)

        assertTrue(h.vm.resendEditedTurn(0, ok))
        runCurrent()
        assertEquals(listOf("check the weather in Beijing"), brain.replies)
        val row = h.vm.ui.value.exchanges.single()
        assertFalse(row.edited)
        assertEquals(listOf("check the forecast"), row.editHistory)
        assertFalse(h.store.turns("c").single().edited)
    }

    @Test fun resendingAnEditedMessageWhoseAttachmentIsGoneKeepsTheLaterTurns() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("good.") })
        val inbox = "/workspace/inbox/contract.pdf"
        val original = ChatReduce.withAttachments("look at the contract", listOf(inbox to 12L))
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? = null
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long): List<RetryAttachmentResult> =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
            override suspend fun checkInboxAttachments(targetId: String, paths: List<String>) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.MISSING) }
        }
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn(original, "", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "1", atMs = 1L))
        store.append("c", Turn("a later sentence", "good.", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "2", atMs = 2L))
        val h = harness(brain, store = store, branchWorkspace = workspace)
        h.vm.openConversation("c")
        runCurrent()

        assertTrue(h.vm.startEditMessage(0))
        h.vm.input("find the payment terms")
        assertTrue(h.vm.saveEditAndResend(ok))
        runCurrent()

        assertEquals(listOf(original, "a later sentence"), h.store.turns("c").map { it.userText })
        assertEquals(listOf(original, "a later sentence"), h.vm.ui.value.exchanges.map { it.goal })
        assertTrue(h.port.dispatched.isEmpty())
        assertTrue(brain.replies.isEmpty())
        assertEquals(0, h.vm.ui.value.editing?.turnIndex)
        assertEquals("find the payment terms", h.vm.ui.value.input)
        assertEquals(listOf("contract.pdf"), h.vm.ui.value.rejectedAttachments.map { it.name })
    }

    @Test fun resendingFromTheBubbleWhoseAttachmentIsGoneKeepsTheSavedEdit() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("good.") })
        val inbox = "/workspace/inbox/contract.pdf"
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? = null
            override suspend fun checkInboxAttachments(targetId: String, paths: List<String>) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.MISSING) }
        }
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn(ChatReduce.withAttachments("look at the contract", listOf(inbox to 12L)), "", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "1", atMs = 1L))
        store.append("c", Turn("a later sentence", "good.", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "2", atMs = 2L))
        val h = harness(brain, store = store, branchWorkspace = workspace)
        h.vm.openConversation("c")
        runCurrent()

        assertTrue(h.vm.startEditMessage(0))
        h.vm.input("find the payment terms")
        assertTrue(h.vm.saveEditOnly())
        assertTrue(h.vm.resendEditedTurn(0, ok))
        runCurrent()

        val edited = ChatReduce.withAttachments("find the payment terms", listOf(inbox to 12L))
        assertEquals(listOf(edited, "a later sentence"), h.store.turns("c").map { it.userText })
        assertEquals(listOf(edited, "a later sentence"), h.vm.ui.value.exchanges.map { it.goal })
        assertTrue(h.port.dispatched.isEmpty())
        assertTrue(brain.replies.isEmpty())
        assertEquals(listOf("contract.pdf"), h.vm.ui.value.rejectedAttachments.map { it.name })
    }

    @Test fun resendingAnEditedMessageKeepsTheAttachmentTypedBeforeTheEdit() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("good.") })
        val inbox = "/workspace/inbox/contract.pdf"
        val typed = "/workspace/inbox/draft.txt"
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? = null
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long): List<RetryAttachmentResult> =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
            override suspend fun checkInboxAttachments(targetId: String, paths: List<String>) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
        }
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn(ChatReduce.withAttachments("look at the contract", listOf(inbox to 12L)), "", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "1", atMs = 1L))
        val h = harness(brain, store = store, branchWorkspace = workspace,
            importAttachments = { _, _ -> ImportResult(listOf(typed to 3L), emptyList()) })
        h.vm.openConversation("c")
        runCurrent()
        h.vm.attach(listOf("content://x/draft.txt"))
        runCurrent()
        val typedAttachments = h.vm.ui.value.attachments
        assertEquals(1, typedAttachments.size)
        h.vm.input("other words in the draft")

        assertTrue(h.vm.startEditMessage(0))
        assertTrue(h.vm.ui.value.attachments.isEmpty())
        h.vm.input("find the payment terms in this contract")
        assertTrue(h.vm.saveEditAndResend(ok))
        runCurrent()

        assertEquals(1, h.port.dispatched.size)
        assertEquals("other words in the draft", h.vm.ui.value.input)
        assertEquals(typedAttachments, h.vm.ui.value.attachments)
        assertNull(h.vm.ui.value.editing)
    }

    @Test fun aFragmentReachesTheBackendAsTheWholeMessage() = runTest {
        val brain = ScriptBrain({ _, ctx ->
            ctx.callTool(DeskTools.DISPATCH, dispatch("delete those photos", "look at photos"))
            ctx.say("good.")
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("do not delete those photos, first check how many there are", ok))
        runCurrent()
        assertEquals(listOf("do not delete those photos, first check how many there are"), h.port.dispatched)
        assertFalse(h.port.dispatched.contains("delete those photos"))
    }

    @Test fun aReportTurnCannotActOnEarlierWords() = runTest {
        val results = mutableListOf<JsonObject?>()
        val brain = ScriptBrain(
            { text, ctx ->
                ctx.callTool(DeskTools.DISPATCH, dispatch(text, "open the app"))
                ctx.say("good.")
            },
            { _, ctx ->
                results += ctx.callTool(DeskTools.ANSWER, buildJsonObject { put("task_id", "child-1"); put("words", "calculator") })
                results += ctx.callTool(DeskTools.ADD, buildJsonObject { put("task_id", "child-1"); put("words", "clock either way") })
                results += ctx.callTool(DeskTools.DISPATCH, dispatch("open the calculator or the clock, either is fine", "open another"))
                results += ctx.callTool(DeskTools.CANCEL, buildJsonObject { put("task_id", "child-1"); put("words", "open the calculator") })
                ctx.say("it asks which one to open.")
            },
        )
        val h = harness(brain)
        h.vm.pageShown(true)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("open the calculator or the clock, either is fine", ok))
        runCurrent()
        h.port.states.getValue("child-1").value = TaskState.Failed("not sure which one to open", com.shlok.ezer.core.agent.FailKind.GaveUp)
        runCurrent()
        assertEquals(1, brain.notices.size)
        assertEquals(List(4) { "rejected" }, results.map { it!!["status"].toString().trim('"') })
        assertTrue(h.port.answered.isEmpty())
        assertTrue(h.port.cancelled.isEmpty())
        assertEquals(listOf("open the calculator or the clock, either is fine"), h.port.dispatched)
    }

    @Test fun cancelNeedsWhatTheUserJustSaid() = runTest {
        val results = mutableListOf<JsonObject?>()
        val brain = ScriptBrain({ text, ctx ->
            when (text) {
                "book Japanese food for tomorrow" -> ctx.callTool(DeskTools.DISPATCH, dispatch(text, "book Japanese food"))
                else -> results += ctx.callTool(DeskTools.CANCEL, buildJsonObject { put("task_id", "child-1"); put("words", "do not book it") })
            }
            ctx.say("good.")
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("book Japanese food for tomorrow", ok))
        assertTrue(h.vm.send("do not book it", ok))
        assertTrue(h.vm.send("what is the weather tomorrow", ok))
        runCurrent()
        assertEquals(listOf("ok", "rejected"), results.map { it!!["status"].toString().trim('"') })
        assertEquals(listOf("child-1"), h.port.cancelled)
    }

    @Test fun deletingConversationDiscardsStreamingAndQueuedReplies() = runTest {
        val gate = CompletableDeferred<Unit>()
        val brain = ScriptBrain({ _, ctx -> ctx.say("partial"); gate.await(); ctx.say(" done") })
        val h = harness(brain)
        h.store.append("c", Turn("prior", "ok", DeskTurn.STATUS))
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("first", ok))
        runCurrent()
        assertEquals("partial", h.vm.ui.value.exchanges.last().deskReply)
        assertTrue(h.vm.send("queued", ok))
        assertEquals(listOf("first"), brain.replies)

        h.vm.deleteConversation("c")
        runCurrent()
        assertTrue(h.store.turns("c").isEmpty())
        gate.complete(Unit)
        runCurrent()

        assertTrue(h.store.turns("c").isEmpty())
        assertTrue(h.store.list().none { it.id == "c" })
    }

    @Test fun lateReplyDoesNotMixWithNewHistoryAndSwitchingAwayStillSaves() = runTest {
        val gate = CompletableDeferred<Unit>()
        val h = harness(ScriptBrain({ _, ctx -> gate.await(); ctx.say("done") }))
        h.store.append("c", Turn("prior", "ok", DeskTurn.STATUS))
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("old", ok))
        runCurrent()
        h.vm.deleteConversation("c")
        runCurrent()

        h.store.append("c", Turn("scheduled", "ok", "succeeded"), runEpoch = h.store.epoch("c"))
        runCurrent()
        h.vm.openConversation("c")
        assertTrue(h.vm.send("new", ok))
        h.vm.openConversation("other")
        gate.complete(Unit)
        runCurrent()

        assertEquals(listOf("scheduled", "new"), h.store.turns("c").map { it.userText })
    }

    @Test fun stoppingQueuedRepliesKeepsSentMessagesInOrder() = runTest {
        val gate = CompletableDeferred<Unit>()
        val brain = ScriptBrain({ _, ctx -> ctx.say("partial"); gate.await() })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("first", ok))
        runCurrent()
        listOf("second", "third", "fourth").forEach { assertTrue(h.vm.send(it, ok)) }
        runCurrent()

        h.vm.stopAll()
        runCurrent()

        val expected = listOf("first", "second", "third", "fourth")
        assertEquals(expected, h.store.turns("c").map { it.userText })
        assertEquals(listOf("partial", "", "", ""), h.store.turns("c").map { it.outcome })
        assertEquals(listOf("first"), brain.replies)
        assertTrue(h.vm.ui.value.exchanges.all { it.status is ExchangeStatus.Done })
        h.vm.openConversation("other")
        runCurrent()
        h.vm.openConversation("c")
        runCurrent()
        assertEquals(expected, h.vm.ui.value.exchanges.map { it.goal })
    }

    @Test fun stoppingImmediatelyStillSavesEverySentMessage() = runTest {
        val brain = ScriptBrain({ _, _ -> error("A stopped reply must not reach the model") })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        listOf("first", "second", "third").forEach { assertTrue(h.vm.send(it, ok)) }
        h.vm.stopAll()
        runCurrent()

        assertEquals(listOf("first", "second", "third"), h.store.turns("c").map { it.userText })
        assertTrue(brain.replies.isEmpty())
        assertTrue(h.vm.ui.value.exchanges.all { it.status is ExchangeStatus.Done })
    }

    @Test fun stoppingAnAnswerSavesItsPartialReplyAndTaskExactlyOnce() = runTest {
        val gate = CompletableDeferred<Unit>()
        val brain = ScriptBrain({ text, ctx ->
            ctx.callTool(DeskTools.DISPATCH, dispatch(text, "task"))
            ctx.say("partial")
            gate.await()
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("work", ok))
        runCurrent()
        h.vm.stopAll()
        runCurrent()

        val saved = h.store.turns("c").single()
        assertEquals("work", saved.userText)
        assertEquals("partial", saved.outcome)
        assertEquals(listOf("child-1"), saved.deskTasks)
        assertEquals(h.vm.ui.value.exchanges.single().runId, saved.runId)
    }

    @Test fun openingAChildConversationOpensItsParent() = runTest {
        val h = harness(ScriptBrain({ _, _ -> }))
        h.store.setDeskParent("child-9", "c")
        h.vm.openConversation("child-9")
        runCurrent()
        assertEquals("c", h.vm.ui.value.conversationId)
    }

    private fun completedDeskTask(store: ConversationStore) {
        store.setDeskParent("child", "parent")
        store.append("parent", Turn("check the trains", "I had the background look it up", DeskTurn.STATUS, deskTasks = listOf("child")))
        store.append("child", Turn("look up trains tomorrow morning", "the first one leaves at seven", "succeeded"))
    }

    private fun deleter(store: ConversationStore) = ConversationDeleter(
        store, MutableStateFlow(emptyList()), cancelTasks = {}, schedulesOf = { emptyList() },
        deleteWorkspace = {}, io = EmptyCoroutineContext,
    )

    private suspend fun deleteParent(store: ConversationStore) {
        val deleter = deleter(store)
        assertEquals(1, deleter.impact("parent").keptChildren)
        deleter.delete("parent")
        assertEquals("parent", store.deskParent("child"))
    }

    @Test fun retainedChildOpensItsSavedHistoryFromTheDrawer() = runTest {
        val h = harness(null)
        completedDeskTask(h.store)
        deleteParent(h.store)
        val row = h.store.list().single()
        assertEquals("child", row.id)
        assertEquals("the first one leaves at seven", h.store.turns(row.id).single().outcome)

        h.vm.openConversation(row.id)

        assertEquals("child", h.vm.ui.value.conversationId)
        val exchange = h.vm.ui.value.exchanges.single()
        assertEquals("look up trains tomorrow morning", exchange.goal)
        assertEquals("the first one leaves at seven", (exchange.status as ExchangeStatus.Done).answer)
    }

    @Test fun retainedChildBodyHitOpensAtItsMessageAfterRestart() = runTest {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        completedDeskTask(store)
        deleteParent(store)
        val h = harness(null, store = ConversationStore(dir))
        val hit = h.store.search.search("leaves at seven", h.store.list(includeArchived = true)).hits.single()
        assertEquals("child", hit.id)
        assertFalse(hit.inTitle)
        assertEquals(ChatTarget.Status(0), hit.target)

        h.vm.openConversationAt(hit.id, requireNotNull(hit.target))

        assertEquals("child", h.vm.ui.value.conversationId)
        assertEquals("child", h.vm.jump.value?.conversationId)
        assertEquals(hit.target, h.vm.jump.value?.target)
        val exchange = h.vm.ui.value.exchanges.single()
        assertEquals("the first one leaves at seven", (exchange.status as ExchangeStatus.Done).answer)
    }

    @Test fun completedChildStillNavigatesToItsSavedParentAfterRestart() = runTest {
        val dir = tmp.newFolder()
        completedDeskTask(ConversationStore(dir))
        val h = harness(null, store = ConversationStore(dir))
        assertEquals(listOf("parent"), h.store.list().map { it.id })

        h.vm.openConversation("child")

        assertEquals("parent", h.vm.ui.value.conversationId)
        assertEquals("check the trains", h.vm.ui.value.exchanges.single().goal)
    }

    @Test fun deskReplyAndNoticeMeterTokensAndContextIntoConversation() = runTest {
        var stepCall = 0
        val model = object : StreamingChatModel {
            override val name = "desk-model"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 64_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = error("unused")
            override suspend fun completeStreaming(
                system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
            ): ModelReply = when (++stepCall) {
                1 -> ModelReply(
                    listOf(Part.ToolCall("call-1", DeskTools.DISPATCH, """{"words":"book a ticket for me","title":"book tickets"}""")),
                    StopReason.ToolUse, Usage(100, 12, 80, cacheReported = true),
                )
                2 -> {
                    onText("good, I will have the background book it.")
                    ModelReply(listOf(Part.Text("good, I will have the background book it.")), StopReason.EndTurn, Usage(120, 10, 100, cacheReported = true))
                }
                else -> {
                    onText("booking failed, missing time.")
                    ModelReply(listOf(Part.Text("booking failed, missing time.")), StopReason.EndTurn, Usage(80, 8, 20, cacheReported = true))
                }
            }
        }.metered(UsageSource("p1", "Provider", "desk-model", UsagePurpose.Main), UsageSink { _, _ -> })
        val specs = DeskTools.specs(DeskToolSet.User).map(LlmBrain::toolSpec)
        val h = harness(null, brains = { LlmBrain(model, "You are Ezer", specs) })
        h.vm.pageShown(true)
        h.vm.openConversation("c")
        runCurrent()

        assertTrue(h.vm.send("book a ticket for me", ok))
        runCurrent()
        val afterReply = h.store.usageSnapshot("c")
        assertEquals(220L, afterReply.input)
        assertEquals(22L, afterReply.output)
        assertEquals(180L, afterReply.cached)
        assertEquals("desk-model", afterReply.latest?.model)
        assertEquals(2, afterReply.latest?.step)
        assertEquals(64_000, afterReply.latest?.window)
        assertTrue(afterReply.latest!!.instructions > 0)
        assertTrue(afterReply.latest!!.dialogue > 0)
        assertTrue(afterReply.latest!!.toolsAndMedia > 0)

        h.port.states.getValue("child-1").value = TaskState.Failed("missing time", com.shlok.ezer.core.agent.FailKind.GaveUp)
        runCurrent()
        val afterNotice = h.store.usageSnapshot("c")
        assertEquals(300L, afterNotice.input)
        assertEquals(30L, afterNotice.output)
        assertEquals(200L, afterNotice.cached)
        assertEquals(200.0 / 300.0, afterNotice.cacheRate!!, 0.0001)
        assertEquals(1, afterNotice.latest?.step)
        assertTrue(afterNotice.latest!!.runtime > 0)
    }
}
