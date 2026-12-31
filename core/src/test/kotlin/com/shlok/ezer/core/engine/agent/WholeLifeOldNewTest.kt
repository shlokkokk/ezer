package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.action.OutwardPacing as OldPacing
import com.shlok.ezer.core.engine.action.OutwardPacing
import com.shlok.ezer.core.engine.phone.AppPacing
import com.shlok.ezer.core.cap.phone.AppPacing as FormerPacing
import com.shlok.ezer.core.person.Chosen
import com.shlok.ezer.core.person.Person
import com.shlok.ezer.core.person.PeoplePort
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.safety.gate.TargetAppRestoreFailed
import com.shlok.ezer.core.safety.gate.ScreenRecoveryRequired
import com.shlok.ezer.core.engine.assembly.toolDispatcher as newDispatcher
import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.core.action.ApprovalSettings
import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.agent.BeforeAccept
import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.assembly.toolDispatcher
import com.shlok.ezer.core.engine.agent.batch.DO_STEPS_TOOL
import com.shlok.ezer.core.engine.agent.model.ModelRetry
import com.shlok.ezer.core.engine.net.RateLimits
import com.shlok.ezer.core.engine.phone.PretendPhone
import com.shlok.ezer.core.engine.run.RunInbox
import com.shlok.ezer.core.engine.safety.verify.Verifier
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.net.RateLimitGovernor
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunInput
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.tool.HandBack
import com.shlok.ezer.core.tool.HandBackOutcome
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.core.agent.AgentLoop as OldLoop
import com.shlok.ezer.core.agent.ModelRouter as OldRouter
import com.shlok.ezer.core.agent.RetryPolicy as OldRetry
import com.shlok.ezer.core.agent.SpeedFlags as OldFlags
import com.shlok.ezer.core.agent.TaskStages as OldStages
import com.shlok.ezer.core.engine.agent.loop.SpeedFlags
import com.shlok.ezer.core.engine.agent.model.ModelRouter
import com.shlok.ezer.core.engine.agent.model.RetryPolicy
import com.shlok.ezer.core.engine.agent.progress.TaskStages

/** The same made-up task in the loop of before and in the present one, with a model that does all kinds of things and a user who gets in between. */
class WholeLifeOldNewTest {
    /** Everything that can be seen from outside, in the order it happened. */
    private class Diary { val lines = ArrayList<String>(); fun add(kind: String, what: Any?) { lines += "$kind ${"$what".replace(REAL_TIME, "(real)").replace(INNER_CALL, "$1.$2").replace(ANY_ORDER, "")}" } }

    /** What the user and the model do in a task. Only depends on [seed] and on how often it was asked. */
    private class Life(val seed: Int, val diary: Diary, val inbox: RunInbox, val now: () -> Long) {
        val r = Random(seed)
        val luck = Random(seed * 31 + 7)
        var steers = 0
        val trouble = listOf(0, 2, 10)[seed % 3]
        private var calls = 0
        private var words = Random(seed * 17 + 3)

        fun <T> List<T>.any() = this[r.nextInt(size)]
        private fun call(name: String, args: String) = Part.ToolCall("c${++calls}", name, args)

        fun action(): Part.ToolCall = when (r.nextInt(34)) {
            0, 1, 2 -> call("phone_observe", "{}")
            3, 4, 5, 6 -> call("phone_tap", """{"ref":"@e${r.nextInt(1, 14)}","snapshotId":"${snap()}"}""")
            7, 8 -> call("phone_tap", """{"ref":"@e2","snapshotId":"${snap()}","target":"${WORDS.any()}"}""")
            9 -> call("phone_tap", """{"x":${r.nextInt(1000)},"y":${r.nextInt(1000)}}""")
            10, 11, 12 -> call("phone_scroll", """{"direction":"${listOf("down", "down", "up", "sideways").any()}"}""")
            13, 14 -> call("phone_type_text", """{"text":"${WORDS.any()} ${r.nextInt(9)}","ref":"@e${r.nextInt(1, 14)}","snapshotId":"${snap()}"}""")
            15, 16, 17 -> call("phone_back", "{}")
            18 -> call("phone_launch_app", """{"package":"${listOf("com.shop", "com.bank", "com.chat", "none").any()}","reason":"Look there"}""")
            19 -> call("ask_user", """{"prompt":"Which one of ${WORDS.any()}?"${listOf("", ",\"options\":[\"One\",\"Two\"]").any()}}""")
            20 -> call("hand_to_user", """{"reason":"${listOf("captcha", "payment", "login").any()}","message":"Please do this"}""")
            21 -> call("request_confirmation", """{"action":"${listOf("Pay", "Send").any()}","target":"${WORDS.any()}","content":"Hello","amount":"12.99","app":"Shop"}""")
            22 -> call("end_not_done", """{"reason":"It does not work","message":"It stopped at ${WORDS.any()}"}""".replace(if (r.nextInt(4) == 0) "," else "~", if (r.nextInt(4) == 0) ",,," else ","))
            23 -> call("wait", """{"seconds":${listOf(1, 2, -1).any()}}""")
            24 -> if (r.nextInt(3) == 0) call("no_such_tool", """{"a":1}""") else call("phone_list_elements", "{}")
            25 -> if (r.nextInt(3) == 0) call("phone_tap", listOf("{", "[]", "", "{\"ref\":3}").any()) else call("phone_observe", "{}")
            26, 27, 28 -> call(DO_STEPS_TOOL, """{"steps":[${(1..r.nextInt(1, 5)).joinToString(",") { inner() }}]}""")
            29, 30 -> call("do_each", """{"item":{"role":"button"},"body":[{"op":"tap","targetText":"@item"}${listOf(""",{"op":"back"}""", """,{"op":"wait","timeoutMs":100}""", "").any()}],"max_items":${r.nextInt(1, 4)}${listOf("", ",\"on_error\":\"skip\"").any()}}""")
            31 -> call("phone_press_key", """{"key":"${listOf("KEYCODE_DPAD_DOWN", "KEYCODE_ENTER", "x").any()}"}""")
            32 -> call("phone_swipe", """{"startX":500,"startY":800,"endX":500,"endY":${r.nextInt(100, 700)}}""")
            else -> call("phone_wait_for", """{"text":"${WORDS.any()}","timeoutMs":1000}""")
        }

        private fun snap() = "s${r.nextInt(1, 5)}"
        private fun inner() = listOf(
            """{"tool":"phone_tap","args":{"ref":"@e${r.nextInt(1, 9)}","snapshotId":"${snap()}"}}""", """{"tool":"phone_back","args":{}}""", """{"tool":"phone_scroll","args":{"direction":"down"}}""", """{"tool":"wait","args":{"seconds":1}}""",
            """{"tool":"phone_tap","args":{"ref":"@e2","snapshotId":"${snap()}"}}""", """{"tool":"phone_type_text","args":{"text":"${WORDS.any()}","ref":"@e4","snapshotId":"${snap()}"}}""", if (r.nextInt(4) == 0) """{"tool":"nope","args":{}}""" else """{"tool":"phone_back"}""",
        ).any()

        private fun progress() = "<task_progress>" + listOf(
            """{"current":"Step","done":${r.nextInt(4)},"total":3}""", """{"goals":["Find it","Send it"],"confirmed":[${r.nextInt(3)}]}""", """{"stage":${r.nextInt(3)}}""", "{broken", """{"complete":true}""",
        ).any() + "</task_progress>"

        private fun text() = listOf(
            "Done.", "I found ${WORDS.any()} for 12.99 at 10:30.", "", "   ", "The order number is 48213 and it arrives on Friday.", "phone_tap({\"ref\":\"@e1\"})", "<tool_call>{\"name\":\"phone_back\",\"arguments\":{}}</tool_call>",
            "Ich habe die Nachricht geschickt und alles ist erledigt, wie gewünscht.", "- one\n- two\n- three\n" + "Long part with many words. ".repeat(20), "Sent \"Hello\" to ${WORDS.any()}.",
        ).any()

        /** Things a model rarely does several times in a row, unless it is in the mood for it. */
        private fun moody(final: Boolean): ModelReply? {
            if (r.nextInt(100) >= 60) return null
            fun said(vararg p: Part, cut: Boolean = false) = ModelReply(p.toList(), if (cut) StopReason.MaxTokens else StopReason.EndTurn, null)
            return when (seed % 13) {
                0 -> said(Part.Text(listOf("", " ").any()))
                1 -> said(action(), cut = true)
                2 -> said(call("report_progress", """{"current":"Step","done":1,"total":3}"""))
                3 -> said(Part.Text("Half an ans"), cut = true)
                4 -> if (r.nextBoolean()) said(call("phone_back", "{}")) else said(call("end_not_done", """{"message":"I cannot find it"}"""))
                5 -> said(call("phone_tap", """{"ref":"@e2","snapshotId":"s1"}"""))
                6 -> said(Part.Text("The answer. ".repeat(60)), call("phone_observe", "{}"))
                7 -> said(call(listOf("phone_observe", "phone_tap", "phone_back")[calls % 3], if (calls % 3 == 1) """{"x":500,"y":500}""" else "{}"))
                8 -> if (final) said(Part.Text("")) else said(call("phone_observe", "{}"))
                9 -> if (final) said(call("report_progress", """{"current":"Step"}""")) else null
                10 -> said(Part.Text("<tool_call>{\"name\":\"phone_back\",\"arguments\":{}}</tool_call>"))
                else -> null
            }
        }

        fun reply(final: Boolean): ModelReply {
            moody(final)?.let { return it }
            val parts = ArrayList<Part>()
            val n = r.nextInt(100)
            val said = if (r.nextInt(100) < 25) text() + progress() else text()
            when {
                n < (if (final) 25 else 82) -> { if (r.nextInt(3) == 0) parts += Part.Text(said); parts += action() }
                n < (if (final) 30 else 87) -> { parts += action(); parts += action() }
                n < (if (final) 33 else 90) -> parts += call(listOf("task_progress", "report_progress").any(), """{"current":"x"}""")
                else -> parts += Part.Text(said)
            }
            val stop = if (r.nextInt(100) < 4) StopReason.MaxTokens else if (parts.any { it is Part.ToolCall }) StopReason.ToolUse else StopReason.EndTurn
            return ModelReply(parts, stop, if (r.nextBoolean()) Usage(r.nextInt(100, 90_000), r.nextInt(500)) else null)
        }

        fun error(): Exception = when (r.nextInt(12)) {
            0 -> ModelError.Auth(); 1 -> ModelError.QuotaExceeded(); 2, 3 -> ModelError.RateLimited(listOf(null, 500L, 20_000L).any()); 4 -> ModelError.ContextTooLong(); 5, 6 -> ModelError.Network()
            7 -> ModelError.Server(503); 8 -> ModelError.StreamCut(); 9 -> ModelError.ContentRefused(); 10 -> ModelError.BadResponse("bad"); else -> ModelError.ModelNotFound("m")
        }

        /** The user, somewhere in between. */
        fun between(where: String) {
            when (luck.nextInt(60)) {
                0, 1 -> { val said = listOf("Also check ${WORDS[luck.nextInt(WORDS.size)]}", "No, stop that and take the other one", "ok", "/compact", "Bitte auf Deutsch weiter").let { it[luck.nextInt(it.size)] }
                    diary.add("user", "$where: $said"); inbox.steer("m${++steers}", said) }
                2 -> if (luck.nextInt(8) == 0) { diary.add("user", "$where: stops"); inbox.cancel() }
                3 -> if (steers > 0) { diary.add("user", "$where: takes back"); inbox.withdrawSteer("m$steers") }
            }
        }

        suspend fun redirect() { if (luck.nextInt(40) == 0) { diary.add("user", "redirects"); inbox.send(RunInput.Redirect("m${++steers}", "Look for something else")) } }

        suspend fun answer(s: TaskState) {
            delay(100L + luck.nextInt(900))
            when (s) {
                is TaskState.WaitingInput -> when (luck.nextInt(6)) { 0 -> inbox.cancel(); 1 -> inbox.steer("m${++steers}", "Never mind"); else -> inbox.send(RunInput.Answer("The ${WORDS[luck.nextInt(WORDS.size)]} one")) }
                is TaskState.WaitingConfirmation -> inbox.send(RunInput.Confirm(ConfirmChoice.entries[luck.nextInt(3)]))
                is TaskState.WaitingTakeover -> inbox.send(RunInput.HandBack(HandBack(HandBackOutcome.entries[luck.nextInt(4)], luck.nextBoolean(), 700L.takeIf { luck.nextBoolean() }, luck.nextInt(3), note = "It was me".takeIf { luck.nextInt(3) == 0 })))
                else -> Unit
            }
        }
    }

    private class Model(override val name: String, val life: Life, val quiet: Int = 0, vision: Boolean, context: Int) : StreamingChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = vision, contextTokens = context, reasoning = false)
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply = completeStreaming(system, messages, tools) {}
        override suspend fun completeStreaming(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit): ModelReply {
            life.diary.add("$name at", life.now())
            life.diary.add("system", system)
            messages.forEach { life.diary.add("  ", it) }
            life.diary.add("tools", tools.map { it.name })
            life.between("asked")
            delay(50L + life.r.nextInt(400))
            life.redirect()
            if (life.r.nextInt(100) < life.trouble) throw life.error()
            val reply = life.reply(final = tools.size < 8)
            reply.parts.filterIsInstance<Part.Text>().forEach { onText(it.text.take(5)); delay(20); onText(it.text) }
            return reply
        }
    }

    private class Judge(val life: Life) : ChatModel {
        override val name = "judge"
        override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 32_000, reasoning = false)
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            life.diary.add("judge", messages)
            delay(30)
            val said = with(life) { listOf(
                """{"verdict":"pass","criteria":[],"reason":"fine"}""", """{"verdict":"fail","criteria":[{"criterion":"It is sent","status":"unmet","evidence":"nothing"}],"reason":"not seen"}""", "no idea",
                """{"verdict":"insufficient","criteria":[],"reason":"too little"}""", """[{"goal":"Find it","label":"Find","app":"Shop"},{"goal":"Send it","label":"","app":"Chat"}]""",
            ).any() }
            return ModelReply(listOf(Part.Text(said)), StopReason.EndTurn, null)
        }
    }

    private class Settings(seed: Int) {
        private val r = Random(seed * 101 + 5)
        val steps = listOf(3, 8, 25)[r.nextInt(3)]
        val task = listOf("Open Shop and send Hello to Chat", "Find the price of tea and tell me", "/compact", "Call the number 12345", "Bitte suche nach Tee", "Hi")[r.nextInt(6)]
        val turns = List(r.nextInt(4)) { Turn("t$it", "Earlier question $it", "Earlier answer $it " + "words ".repeat(r.nextInt(400)), if (it == 1) "stopped" else "completed", runId = "run$it") }
        val vision = r.nextBoolean()
        val context = listOf(4_000, 12_000, 128_000)[r.nextInt(3)]
        val stream = r.nextBoolean(); val review = r.nextInt(3) > 0; val judged = r.nextBoolean(); val light = r.nextInt(2) == 0; val next = r.nextInt(3) == 0
        val picky = r.nextInt(4) == 0; val held = r.nextInt(4) == 0; val stages = r.nextBoolean(); val label = "Ezer".takeIf { r.nextBoolean() }
        val shaky = r.nextInt(3) == 0; val human = r.nextInt(3) == 0; val known = r.nextInt(3) > 0
        val flags = List(7) { r.nextBoolean() }
        val mode = ApprovalMode.entries[r.nextInt(ApprovalMode.entries.size)]
        val from = RunProvenance(listOf(RunOrigin.Ui, RunOrigin.Ui, RunOrigin.Trigger, RunOrigin.Channel)[r.nextInt(4)], Attendance.entries[r.nextInt(5).coerceAtMost(2).let { if (it == 2) r.nextInt(3) else 0 }])
        val note = "Said to the desk".takeIf { r.nextInt(4) == 0 }
        val apps = listOf("com.shop" to "Shop", "com.chat" to "Chat", "com.bank" to "Bank")
    }

    /** Two of the same name, and one who is only alike. */
    private class People(val diary: Diary) : PeoplePort {
        private val chosen = HashMap<String, Chosen>()
        override suspend fun contacts() = listOf("Anna", "Anna", "Annabel", "Row").mapIndexed { i, n -> Person(n, listOf("+4915100000$i")) }
        override fun remembered(said: String, app: String) = chosen["$said $app"]
        override fun remember(said: String, app: String, chosen: Chosen) { diary.add("people", "$said $app $chosen"); this.chosen["$said $app"] = chosen }
        override fun question(said: String, similar: Boolean, text: String) = "Which $said? $similar $text"
        override fun option(person: Person) = "$person"
        override val nobody = "Nobody"
        override fun alwaysSend(people: List<Person>) = Triple("Always to $people?", "Yes", "No")
        override fun outside(to: String, text: String) = Triple("To $to: $text?", "Yes", "No")
        override fun secret(text: String) = Triple("Secret $text?", "Yes", "No")
    }

    private suspend fun TestScope.live(seed: Int, new: Boolean): List<String> {
        val diary = Diary(); val inbox = RunInbox(); val s = Settings(seed)
        val start = currentTime
        val now = { currentTime - start }
        val life = Life(seed, diary, inbox, now)
        ModelRetry.limits = RateLimits(now); RateLimitGovernor.reset(now)
        val phone = PretendPhone(seed, calm = seed % 3 != 0)
        val sink = object : RunSink {
            override fun event(e: RunEvent) { diary.add("event", e) }
            override fun media(mediaId: Int, png: ByteArray) { diary.add("picture", "$mediaId ${png.size}") }
        }
        val spec = RunSpec(RunId("r$seed"), s.task, "chat", s.turns, s.from)
        val main = Model("main", life, vision = s.vision, context = s.context)
        val light = if (s.light) Model("light", life, vision = false, context = 32_000) else null
        val more = if (s.next) listOf(Model("next", life, vision = s.vision, context = 32_000)) else emptyList()
        val judge = if (s.judged) Verifier(Judge(life), null) else null
        val gate: suspend ((TaskState?) -> Unit) -> Unit = { waiting ->
            // Before, a stop at this very moment was noticed one step later.
            if (s.shaky) when (life.luck.nextInt(12)) { 0 -> throw ScreenRecoveryRequired(); 1 -> throw TargetAppRestoreFailed("com.shop", "It was closed") }
            life.between("gate")
            if (s.held && life.luck.nextInt(5) == 0) { waiting(TaskState.Held(GateReason("paused"))); delay(300); waiting(null) }
        }
        val last: suspend (String) -> BeforeAccept = { if (s.picky && life.r.nextInt(3) == 0) BeforeAccept.Continue("The page is not written yet") else BeforeAccept.Accept }
        val approvals = ApprovalSettings { s.mode }
        val f = s.flags
        val states: StateFlow<TaskState>; val run: suspend () -> TaskState
        val changed = { diary.add("stage", "changed") }
        if (new) {
            val tools = newDispatcher(phone, visionEnabled = s.vision, runSpec = spec, utterances = UserUtterances().takeIf { s.known }, people = People(diary).takeIf { s.known }, appPacing = { if (s.human) STEADY else AppPacing.Off })
            val loop = AgentLoop(main, tools, "BASE", s.steps, gate, sink = sink, installedApps = { s.apps }, verifier = judge, approvals = approvals, selfPackage = "com.me", flags = SpeedFlags(f[0], f[1], f[2], f[3], f[4] || s.light, f[5], f[6]), clock = now,
                router = light?.let { ModelRouter(main, it) }, stagePlanner = Judge(life).takeIf { s.stages }, retry = RetryPolicy(jitter = { 1.0 }), beforeAccept = last, deskNote = s.note, streamReplies = s.stream, reviewFinalAnswer = s.review,
                modelFallbacks = more, personaLabel = s.label, zone = java.time.ZoneOffset.UTC, outwardPacing = if (s.human) OutwardPacing.human(Random(seed)) else OutwardPacing.Off, stages = TaskStages(changed).takeIf { s.stages })
            states = loop.state; run = { loop.run(spec, inbox) }
        } else {
            val tools = toolDispatcher(phone, visionEnabled = s.vision, runSpec = spec, utterances = UserUtterances().takeIf { s.known }, people = People(diary).takeIf { s.known }, appPacing = { if (s.human) FORMER_STEADY else FormerPacing.Off })
            val loop = OldLoop(main, tools, "BASE", s.steps, gate, sink = sink, installedApps = { s.apps }, verifier = judge, approvals = approvals, selfPackage = "com.me", flags = OldFlags(f[0], f[1], f[2], f[3], f[4] || s.light, f[5], f[6]), clock = now,
                router = light?.let { OldRouter(main, it) }, stagePlanner = Judge(life).takeIf { s.stages }, retry = OldRetry(jitter = { 1.0 }), beforeAccept = last, deskNote = s.note, streamReplies = s.stream, reviewFinalAnswer = s.review,
                modelFallbacks = more, personaLabel = s.label, zone = java.time.ZoneOffset.UTC, outwardPacing = if (s.human) OldPacing.human(Random(seed)) else OldPacing.Off, stages = OldStages(changed).takeIf { s.stages })
            states = loop.state; run = { loop.run(spec, inbox) }
        }
        val watch = launch { states.collect { diary.add("state", it); if (it is TaskState.WaitingInput || it is TaskState.WaitingConfirmation || it is TaskState.WaitingTakeover) launch { life.answer(it) } } }
        val end = try { run() } catch (e: CancellationException) { "cancelled" } catch (e: Exception) { "$e" }
        delay(5_000)
        watch.cancel()
        diary.add("end", end)
        diary.add("left", inbox.nextTaskMessages())
        diary.add("phone", phone.calls)
        diary.add("at", now())
        // Before, a question that was broken off left no trace.
        return diary.lines.filter { "resultJson={\"ok\":false,\"error\":\"cancelled\"}" !in it }.map { if (s.human) it.replace(PACED, "$1=(paced)") else it }
    }

    @Test fun theSameLifeGoesTheSameWay() {
        val ends = java.util.TreeMap<String, Int>(); val apart = ArrayList<String>(); val seen = java.util.TreeMap<String, Int>(); val bad = java.util.TreeMap<String, Int>()
        val seeds = System.getProperty("lives")?.toInt() ?: 400
        for (seed in 0 until seeds) runTest {
            val was = live(seed, new = false); val now = live(seed, new = true)
            ends.merge(was.first { it.startsWith("end") }.let { Regex("kind=\\w+|code=\\w+").findAll(it).joinToString(" ") { m -> m.value }.ifEmpty { it.substringBefore("(") } }, 1, Int::plus)
            was.filter { it.startsWith("event ToolResult") || it.startsWith("event State") }.forEach { seen.merge(it.substringAfter("tool=").substringAfter("name=").substringBefore(","), 1, Int::plus) }
            was.filter { it.startsWith("event ToolResult") }.forEach { e -> e.substringAfter("\"error\":\"", "").substringBefore('"').ifEmpty { null }?.let { bad.merge(if (it != "invalid_arguments") it else e.substringAfter("tool=").substringBefore(",") + ": " + e.substringAfter("\"message\":\"", "").take(110), 1, Int::plus) } }
            if (was != now) {
                val at = was.zip(now).indexOfFirst { it.first != it.second }.let { if (it < 0) minOf(was.size, now.size) else it }
                val a = was.getOrElse(at) { "-" }; val b = now.getOrElse(at) { "-" }; val c = (a.commonPrefixWith(b).length - 50).coerceAtLeast(0)
                apart += "#$seed line $at of ${was.size}\n   before: ${a.take(20)}..${a.drop(c).take(260)}\n   now:    ${b.take(20)}..${b.drop(c).take(260)}\n   after:  ${was.getOrElse(at - 1) { "" }.take(200)}"
            }
        }
        println("ENDS $ends\nSEEN $seen\nSEEN ERRORS $bad")
        assertEquals("${apart.size} of $seeds went another way\n" + apart.take(12).joinToString("\n"), 0, apart.size)
        assertTrue("$ends", ends.size > 8)
    }

    private companion object {
        /** What was read carries the time of the machine. */
        /** Before, the second step inside another one was counted as a step inside the first. */
        val INNER_CALL = Regex("\\b(c[0-9]+)\\.(?:[0-9]+\\.)+([0-9]+)\\b")
        /** They stand at another place in the answer. */
        val ANY_ORDER = Regex(",\"executed\":false|,\"package\":\"com.shop\"")
        /** The assembler takes its own dice, so there is nothing to roll. */
        val STEADY = AppPacing.Limits(sameScreenMs = 700L..700L, newScreenMs = 1_500L..1_500L, pauseChance = 0.0).let { AppPacing.human(Random(1), it, it) }
        val FORMER_STEADY = FormerPacing.Limits(sameScreenMs = 700L..700L, newScreenMs = 1_500L..1_500L, pauseChance = 0.0).let { FormerPacing.human(Random(1), it, it) }
        /** Pauses count from the clock of the machine, so they are a little longer or shorter each time. */
        val PACED = Regex("\\b(at|atMs|repliedAtMs|latencyMs|durationMs|waitMs|pacedMs|paceMs)[ =][0-9]+")
        val REAL_TIME = Regex("(atMs=1[0-9]{12}|age=[0-9]+ms|timing=null|timing=StepTiming\\(.*?\\))")
        val WORDS = listOf("Tea", "Coffee", "Send", "Pay now", "OK", "Search", "Delete", "Anna", "Row 3", "Cart", "Next")
    }
}
