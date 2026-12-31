package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One long random conversation at the front desk. The same file exists for the old and the new code; what they write down must be the same. */
internal class DeskLife(seed: Int, private val scope: CoroutineScope, private val settle: () -> Unit) {
    private val r = Random(seed)
    private var now = 1_000_000L
    val log = ArrayList<String>()

    private fun <T> List<T>.any1(): T = this[r.nextInt(size)]
    private fun yes(p: Int) = r.nextInt(100) < p
    private fun note(what: String, value: Any?) { log += "$what: $value" }

    private val words = listOf(
        "Book a table for two", "open settings and turn on wifi", "Send Alex 3 photos", "stop it", "yes", "", "What is new?", "x".repeat(700),
        "\u0915\u0932 \u0938\u0941\u092C\u0939 7 \u092C\u091C\u0947 \u091C\u0917\u093E \u0926\u0947\u0928\u093E", "\u0E19\u0E31\u0E14 \uD83D\uDE00", "two\nlines", "a </context> b", "say \"hi\"",
    )

    // The tasks

    private val states = LinkedHashMap<String, MutableStateFlow<TaskState>>()
    private var made = 0
    private val port = object : DeskTaskPort {
        override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?): DispatchOutcome {
            note("dispatch", listOf(words, note, parentConversation, resultOf))
            if (yes(5)) error("no room")
            if (yes(5)) return DispatchOutcome.Failed("busy")
            val id = "t${made++}"
            val queued = yes(30)
            states[id] = MutableStateFlow(if (queued) TaskState.Held(GateReason.queued("waits")) else if (yes(30)) TaskState.Idle else TaskState.Running(1, "n"))
            return if (queued) DispatchOutcome.Queued(id, 2) else DispatchOutcome.Started(id)
        }
        override suspend fun dispatchWithFiles(parentConversation: String, prepare: suspend (child: String) -> String?): DispatchOutcome {
            val text = prepare("child") ?: return DispatchOutcome.Failed("files")
            return dispatch(text, "", parentConversation, null)
        }
        override fun named(taskId: String, title: String) = note("named", "$taskId $title")
        override fun documents(taskId: String): List<DeskDocument> =
            if (yes(30)) listOf(DeskDocument("a.txt", "text"), DeskDocument("b.pdf", null)) else emptyList()
        override fun state(taskId: String): StateFlow<TaskState>? = states[taskId]
        override fun queuePosition(taskId: String): Int? = if ((states[taskId]?.value as? TaskState.Held)?.reason?.queued == true) states.keys.indexOf(taskId) else null
        override fun steer(taskId: String, words: String): Boolean = yes(80).also { note("steer", "$taskId $words") }
        override fun answer(taskId: String, words: String): Boolean = yes(80).also { note("answer", "$taskId $words") }
        override fun cancel(taskId: String): Boolean = yes(80).also { note("cancel", taskId) }
        override suspend fun closingNote(taskId: String, end: TaskState.Terminal): String? = listOf(null, " got to step 3 ", " ").any1()
    }

    private fun state(): TaskState = when (r.nextInt(16)) {
        in 0..6 -> TaskState.Running(r.nextInt(9), "note", narration = listOf("Open Maps [10, 20]", "Tap  Go", null, "", "Type (3,4)", "Read ${r.nextInt(5)}").any1())
        7 -> TaskState.Held(GateReason.queued("waits"))
        8 -> TaskState.Held(GateReason("seat", "wait for the other", needsYou = false))
        9 -> TaskState.Held(GateReason(GateReason.WAITING_SEAT, "seat taken", ref = "other"))
        10 -> TaskState.Held(GateReason("login", " Sign in first ", needsYou = true))
        11 -> TaskState.WaitingInput(listOf("Which one?", " ").any1(), listOf(null, emptyList(), listOf("A", "B")).any1())
        12 -> TaskState.WaitingConfirmation(ConfirmationRequest(IrrevAction.pay, "Shop", "Order", "5", "app"))
        13 -> TaskState.WaitingTakeover("pay", " Please pay ")
        14 -> if (yes(40)) TaskState.Succeeded(listOf("Done [1,2] at  7", "", "Long ".repeat(200)).any1()) else TaskState.Idle
        else -> if (yes(40)) listOf(TaskState.Failed("No network", FailKind.Model), TaskState.Cancelled).any1() else TaskState.Idle
    }

    // The desk

    private val ledger = DeskLedger()
    private val sink = object : DeskSink {
        override suspend fun record(conversationId: String, report: DeskReport) { note("record", report); if (yes(5)) error("disk") }
    }
    private val desk = FrontDesk("c", scope, port, ledger, ReportPolicy({ now }), sink) { now }
    private var open: AutoCloseable? = null
    private val said = object : DeskWords {
        override fun said(fragment: String): String? = words.firstOrNull { DeskWords.matches(it, fragment) }
        override fun saidNow(fragment: String): String? = "stop it".takeIf { DeskWords.matches(it, fragment) }
    }
    private val executor = DeskToolExecutor(port, ledger, said, { now }, "c") { desk.track(it.taskId, it.title) }

    // The brain

    private fun parts(tools: Boolean): List<Part> = buildList {
        if (yes(20)) add(Part.Thinking("hm"))
        if (yes(75)) add(Part.Text(listOf("On it.", "Sure, I am booking it now.", " ", "Done", "w".repeat(500)).any1()))
        if (tools && yes(55)) repeat(1 + r.nextInt(2)) { add(call()) }
    }

    private var calls = 0

    /** Without a title the new desk takes the user's sentence cut to one line, and the old one all the model gave. So only where both are the same. */
    private fun title(asked: String): String? =
        listOf("Table", "A title that is much too long for any task and goes on and on and on", null).any1().let { if (asked in words && asked.length < 60 && '\n' !in asked) it else "Table" }

    private fun call(): Part.ToolCall {
        val task = listOf("t${r.nextInt(maxOf(1, made))}", "t0", "nope").any1()
        fun json(vararg f: Pair<String, String?>) = JsonObject(f.filter { it.second != null }.associate { (k, v) -> k to JsonPrimitive(v) }).toString()
        val asked = listOf(words.any1(), "book table for 2", "turn wifi on", "something else entirely").any1()
        val (name, args) = when (r.nextInt(10)) {
            in 0..4 -> DeskTools.DISPATCH to json("words" to asked, "title" to title(asked), "note" to listOf(null, "for 8 pm").any1(), "result_of" to listOf(null, null, task, " ").any1())
            5 -> DeskTools.ADD to json("task_id" to task, "words" to asked, "result_of" to listOf(null, task).any1())
            6 -> DeskTools.ANSWER to json("task_id" to task, "words" to asked)
            7 -> DeskTools.CANCEL to json("task_id" to task, "words" to listOf("stop it", asked).any1())
            8 -> DeskTools.READ_RESULT to json("task_id" to task)
            else -> listOf("other" to "{}", DeskTools.DISPATCH to "not json", DeskTools.DISPATCH to "[]").any1()
        }
        return Part.ToolCall("call${calls++}", name, args)
    }

    private fun told(messages: List<Message>) = messages.joinToString("\n") { "${it.role} ${it.author} ${it.uncached} ${it.parts}" }

    private val window = listOf(0, 800, 4_000, 128_000).any1()
    private val streaming = yes(60)
    private open inner class Model : ChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = window, reasoning = false)
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            note("request", system + "\n" + told(messages) + "\n" + tools)
            if (yes(3)) error("no answer")
            return ModelReply(parts(tools.isNotEmpty()), StopReason.EndTurn, null)
        }
    }
    private inner class Streaming : Model(), StreamingChatModel {
        override suspend fun completeStreaming(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit): ModelReply {
            val reply = complete(system, messages, tools)
            val text = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
            for (end in listOf(2, 5, 1, text.length)) if (end <= text.length && yes(80)) { onText(text.substring(0, end)); kotlinx.coroutines.yield() }
            return reply
        }
    }
    private val judge = object : ChatModel {
        override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 0, reasoning = false)
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            note("judge", system + told(messages))
            if (yes(5)) error("judge away")
            return ModelReply(listOf(Part.Text(listOf("STARTED_NOTHING", " `started_nothing`", "FINE").any1())), StopReason.EndTurn, null)
        }
    }
    /** Without a word of the user in reach the old desk forgot everything. The new one does not, so there is always one here. */
    private val short = yes(60)
    private var sinceUser = 0
    private val brain = LlmBrain(
        if (streaming) Streaming() else Model(), DeskPrompt.user(spoken = yes(50), DeskPersona(listOf("Ezer", "Nova").any1(), listOf(null, "Be brief.").any1()), listOf("", "Tools: x").any1(), listOf(null, "Helper", "!!").any1()),
        DeskTools.specs(DeskToolSet.User).map(LlmBrain::toolSpec).let { if (yes(80)) it else emptyList() },
        maxMessages = if (short) 12 else 40,
        background = deskBackground({ desk.active.value }, { if (yes(20)) null else "likes $it" }, { if (it.length % 2 == 0) "apps" else null }),
        log = { note("log", it) }, judge = judge,
    )
    private val ctx = object : ReplyContext {
        override suspend fun say(delta: String) = note("say", delta)
        override suspend fun nextRound() = note("round", "")
        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject? {
            if (yes(4)) throw CancellationException("spoken over")
            if (yes(4)) return null
            return executor.execute(name, arguments).also { note("result", it) }
        }
    }

    private suspend fun tried(run: suspend () -> Unit) = try { run() } catch (e: Exception) { note("ended", e.message) }

    private val rows = ArrayList<DeskTranscript.Row>()
    private var cursor: DeskFeed.Cursor? = null

    suspend fun live(steps: Int) {
        if (yes(50)) brain.seed(List(r.nextInt(6)) { turn() })
        note("opening", deskBackground({ emptyList() }, { it }) { null }.opening(List(3) { turn() }))
        repeat(steps) {
            now += r.nextLong(40_000)
            step()
            settle()
            note("cards", desk.active.value.map { "${it.taskId}|${it.title}|${it.state}|${it.line}|${it.position}|${it.goal}|${it.startedAt}|${it.steps}|${it.need}|${it.updatedAt}|${it.jumpTo}" })
        }
        note("ledger", ledger.all())
    }

    private suspend fun step() {
        var what = r.nextInt(20)
        if (what in 5..6 && (short || ++sinceUser > 2)) what = 0
        if (what in 0..4) sinceUser = 0
        when (what) {
            in 0..4 -> tried { brain.reply(words.any1(), ctx) }
            5 -> tried { brain.notice("Task done: ${words.any1()}", ctx) }
            6 -> tried { brain.lateResult("read_task_result", JsonObject(mapOf("text" to JsonPrimitive(words.any1()))), ctx) }
            7 -> brain.remember(listOf("Hello!", "Bye").any1())
            8 -> brain.heard(words.any1())
            in 9..13 -> states.values.toList().randomOrNull(r)?.let { if (it.value !is TaskState.Terminal) it.value = state() }
            14 -> {
                open?.close()
                open = if (yes(70)) desk.attach(object : DeskSurface {
                    override suspend fun deliver(report: DeskReport): Boolean {
                        note("deliver", report)
                        if (yes(8)) error("gone")
                        if (yes(8)) throw CancellationException("closed")
                        return yes(85)
                    }
                }) else null
            }
            15 -> note("files", executor.dispatchWithFiles(listOf("", "Book a table for two", "never said this at all").any1(), listOf("Title", " ").any1()) { if (yes(80)) "text for $it" else null })
            16 -> note("do", "${desk.answer("t0", "yes")} ${desk.cancel("t1")} ${desk.tracks("t2")}")
            17 -> {
                val old = "old${r.nextInt(4)}"
                states.getOrPut(old) { MutableStateFlow(state()) }
                desk.restore(listOf(DeskTaskEntry(old, "Old task", "", 5L)))
            }
            else -> read()
        }
    }

    private fun turn(): Turn {
        val status = listOf("desk", "desk_report", "succeeded", "failed").any1()
        return Turn(
            words.any1(), outcome = words.any1(), status = status, note = listOf(null, "No key").any1(), runId = "r${r.nextInt(99)}", atMs = now,
            deskTasks = List(r.nextInt(3)) { "t$it" }, via = listOf(null, null, "Helper").any1(),
        )
    }

    /** Another assistant reads along. */
    private fun read() {
        if (yes(70)) rows += DeskTranscript.Row(turn(), if (yes(20)) listOf(DeskTranscript.Item("f1", "a.png", listOf(null, 12L, 5_000L, 7_000_000L).any1()), DeskTranscript.Item("p1", "Page", null, "page")) else emptyList())
        if (yes(5) && rows.isNotEmpty()) rows[rows.lastIndex] = DeskTranscript.Row(turn())
        if (yes(3)) rows.clear()
        if (yes(5)) rows += DeskTranscript.Row(turn().copy(outcome = List(9_000) { "line $it \" \uD83D\uDE00 " + "z".repeat(60) }.joinToString("\n")))
        val views = desk.active.value
        val delta = DeskFeed.since(rows, views, if (yes(5)) null else cursor)
        note("delta", "${delta.text.length} ${delta.text.hashCode()} ${delta.text.take(3_000)} ${delta.urgent} ${delta.more} ${delta.cursor}")
        val code = delta.cursor.encode()
        note("code", code)
        cursor = DeskFeed.Cursor.decode(code)
        note("decoded", cursor)
        note("now", DeskFeed.cursor(rows, views))
        note("whole", DeskTranscript.render(rows.takeLast(5), views))
        note("phone", DeskPrompt.phone("brief", "policy"))
        note("specs", DeskToolSet.entries.map { DeskTools.specs(it) })
        val a = words.any1(); val b = words.any1()
        note("words", "${DeskWords.normalize(a)} ${DeskWords.normalize("Twenty two, three-one \u096B")}")
        note("line", "${deskLine(a)} ${stripDetails("tap[1,2]it  ( 3 , 4 ) $b")} ${LlmBrain.isLateResultNote(LlmBrain.lateResultNote("x", b))} ${LlmBrain.isLateResultNote(b)}")
    }
}
