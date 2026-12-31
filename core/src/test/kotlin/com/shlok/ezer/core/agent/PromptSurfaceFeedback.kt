package com.shlok.ezer.core.agent

import com.shlok.ezer.core.cap.sandbox.FakeSandbox
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.loop.ANSWER_OR_FAILURE
import com.shlok.ezer.core.engine.agent.loop.Closeout
import com.shlok.ezer.core.engine.agent.loop.EachLoopDetector
import com.shlok.ezer.core.engine.agent.loop.NoticePolicy
import com.shlok.ezer.core.engine.agent.loop.StuckAdvice
import com.shlok.ezer.core.engine.agent.loop.StuckInput
import com.shlok.ezer.core.engine.agent.loop.StuckState
import com.shlok.ezer.core.engine.agent.loop.TurnPolicy
import com.shlok.ezer.core.engine.agent.loop.TurnSnapshot
import com.shlok.ezer.core.engine.agent.loop.UserExchange
import com.shlok.ezer.core.engine.agent.say.ReplyLanguage
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.memory.MemoryItem
import com.shlok.ezer.core.engine.memory.MemoryPersistence
import com.shlok.ezer.core.engine.memory.MemoryStore
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.engine.screen.ScreenCheck
import com.shlok.ezer.core.engine.screen.ScreenDiagnosis
import com.shlok.ezer.core.engine.screen.ScreenState
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.engine.web.FakeWebPort
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.safety.guard.GuardCode
import com.shlok.ezer.core.safety.guard.GuardVerdict
import com.shlok.ezer.core.safety.guard.Severity
import com.shlok.ezer.core.sandbox.SandboxStatus
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.Verification
import com.shlok.ezer.core.testing.PromptSurface
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.execute
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject

internal object PromptSurfaceFeedback {
    private fun call(name: String, args: String = "{}") = Part.ToolCall("c1", name, args)

    
    private val FAILURE_CODES = listOf(
        "app_in_use_by_user", "app_in_use_by_other_task", "app_not_found", "no_focus", "not_editable", "no_app_open", "no_history",
        "tab_crashed", "obscured", "offscreen", "key_not_allowed", "no_tab_open", "handed_over", "site_mode_unavailable",
        "downloads_unavailable", "devtools_unavailable", "input_uncertain", "not_a_select", "no_such_option", "option_disabled",
        "select_disabled", "select_not_applied", "web_surface_inactive", "upload_not_opened", "upload_unavailable", "focus_moved",
        "link_unresolved", "invalid_link", "phone_unavailable", "ref_expired", "keep_open_unavailable", "users_page", "some_new_code", "Not A Code!",
    )

    private class Checked(private val c: ScreenCheck?, private val base: FakeScreen = FakeScreen()) : ScreenPort by base {
        override suspend fun checkScreen() = c
    }

    suspend fun tools(): String {
        val out = mutableListOf<Pair<String, String>>()
        suspend fun add(label: String, d: ToolDispatcher, name: String, args: String = "{}") {
            out += label to d.execute(call(name, args)).content.toString()
        }
        val phone = toolDispatcher(FakeScreen())
        add("unknown tool", phone, "phone_fly")
        add("invalid: unknown argument", phone, "phone_tap", """{"x":1,"y":1,"bogus":1}""")
        add("invalid: unknown argument (no refs)", phone, "phone_launch_app", """{"package":"com.x","bogus":1}""")
        add("invalid: not json", phone, "phone_tap", "{")
        add("invalid: not an object", phone, "phone_tap", "[]")
        add("invalid: required", phone, "phone_type_text", "{}")
        add("invalid: located ref elsewhere", phone, "phone_type_text", """{"text":"a","ref":"@v1","snapshotId":"s"}""")
        add("finish without evidence", phone, "finish", """{"answer":"done"}""")
        add("pay via confirmation", phone, "request_confirmation", """{"action":"pay","target":"x","content":"y","app":"com.x"}""")
        add("order without amount", phone, "request_confirmation", """{"action":"order","target":"x","content":"y","app":"com.x"}""")
        for (k in listOf("popup", "login", "captcha", "access_blocked", "payment")) add("barrier $k", phone, "handle_obstacle", """{"kind":"$k"}""")
        add("recall unknown", phone, "view_past_screens", """{"ids":[99]}""")
        add("phone_open_link not listed", toolDispatcher(FakeScreen(), deepLinks = true), "phone_open_link", """{"uri":"https://a.example.com/x","package":"com.x"}""")
        add("phone_launch_app bad package", phone, "phone_launch_app", """{"package":"nope"}""")

        for (code in FAILURE_CODES) {
            val s = FakeScreen().apply { result = ActionResult.Failed(code) }
            add("tap failed $code", toolDispatcher(s), "phone_tap", """{"x":1,"y":1}""")
        }
        add("tap failed with port hint", toolDispatcher(FakeScreen().apply { result = ActionResult.Failed("obscured", "It is covered by a sign-in popup") }), "phone_tap", """{"x":1,"y":1}""")
        add("tap unchanged", toolDispatcher(FakeScreen().apply { result = ActionResult.Ok(changed = false) }), "phone_tap", """{"x":1,"y":1}""")
        add("back unchanged", toolDispatcher(FakeScreen().apply { result = ActionResult.Ok(changed = false) }), "phone_back")
        add("scroll unchanged", toolDispatcher(FakeScreen().apply { result = ActionResult.Ok(changed = false, appSwitched = "com.y") }), "phone_scroll", """{"direction":"down"}""")
        add("tap switched app", toolDispatcher(FakeScreen().apply { result = ActionResult.Ok(changed = true, appSwitched = "com.y") }), "phone_tap", """{"x":1,"y":1}""")
        add("tap switched by target", toolDispatcher(FakeScreen().apply { result = ActionResult.Ok(changed = true, appSwitched = "com.y", switchedByTarget = true) }), "phone_tap", """{"x":1,"y":1}""")
        add("tap not settled", toolDispatcher(FakeScreen().apply { result = ActionResult.Ok(changed = true, settled = false) }), "phone_tap", """{"x":1,"y":1}""")
        add("type mismatch", toolDispatcher(FakeScreen().apply { result = ActionResult.Ok(verification = Verification.MISMATCH) }), "phone_type_text", """{"text":"a"}""")
        add("type unknown + enter", toolDispatcher(FakeScreen().apply { result = ActionResult.Ok(verification = Verification.UNKNOWN) }), "phone_type_text", """{"text":"a","pressEnter":true}""")
        add("type switched + enter", toolDispatcher(FakeScreen().apply { result = ActionResult.Ok(verification = Verification.MATCH, appSwitched = "com.y") }), "phone_type_text", """{"text":"a","pressEnter":true}""")
        add("double tap", phone, "phone_tap", """{"x":1,"y":1,"clicks":2}""")

        val shot = toolDispatcher(FakeScreen())
        shot.execute(call("phone_observe"))
        add("screenshotId as snapshotId", shot, "phone_tap", """{"ref":"@e1","snapshotId":"1"}""")

        for ((label, c) in listOf(
            "blank" to ScreenCheck(ScreenState.BLANK, "com.x", false),
            "blank no window" to ScreenCheck(ScreenState.BLANK, null, false, cause = ScreenDiagnosis.NO_WINDOW),
            "loading" to ScreenCheck(ScreenState.LOADING, "com.x", false),
            "protected" to ScreenCheck(ScreenState.PROTECTED, "com.x", false),
            "capture unavailable" to ScreenCheck(ScreenState.CAPTURE_UNAVAILABLE, "com.x", true, takeoverReason = ScreenDiagnosis.DISPLAY_CAPTURE),
            "needs human" to ScreenCheck(ScreenState.NEEDS_HUMAN, "com.x", true, takeoverReason = "login"),
            "unsupported browser" to ScreenCheck(ScreenState.NORMAL, "com.x", false, takeoverReason = ScreenDiagnosis.UNSUPPORTED_BROWSER),
        )) add("phone_diagnose $label", toolDispatcher(Checked(c)), "phone_diagnose")

        val web = FakeWebPort()
        val onWeb = toolDispatcher(FakeScreen(), web = web, workspacePath = { com.shlok.ezer.core.workspace.WorkspacePathCheck.NotFound })
        add("interact on phone", onWeb, "web_interact", """{"action":"key","key":"Enter"}""")
        add("script on phone", onWeb, "web_script", """{"code":"return 1"}""")
        add("navigate", onWeb, "web_navigate", """{"url":"https://shop.example.com/"}""")
        add("tabs switch unknown", onWeb, "web_tabs", """{"action":"switch","tabId":"zz"}""")
        add("capture without devtools", onWeb, "web_capture")
        add("wait without devtools", onWeb, "web_wait_for", """{"condition":"network_idle"}""")
        web.devtools = true
        web.waitOutcome = com.shlok.ezer.core.engine.web.WaitOutcome(false, 5000, web.url)
        add("wait not met", onWeb, "web_wait_for", """{"condition":"text_present","value":"x"}""")
        add("capture unknown id", onWeb, "web_capture", """{"id":"r9"}""")
        add("upload outside", onWeb, "web_upload", """{"ref":"@e1","snapshotId":"w1","paths":["/sdcard/a.jpg"]}""")
        add("upload missing", onWeb, "web_upload", """{"ref":"@e1","snapshotId":"w1","paths":["/workspace/a.jpg"]}""")
        add("downloads", onWeb, "web_downloads")
        web.crash = true
        add("read page crashed", onWeb, "web_read_page")
        web.crash = false
        web.handedOver = true
        add("read page handed over", onWeb, "web_read_page")
        web.handedOver = false
        web.downloadsAvailable = false
        add("downloads unavailable", onWeb, "web_downloads")

        val mem = MemoryStore(object : MemoryPersistence {
            override fun load(): List<MemoryItem> = emptyList()
            override fun save(items: List<MemoryItem>) {}
        }, clock = { 1L }, ids = { "m" })
        val withMem = toolDispatcher(FakeScreen(), memory = mem, utterances = UserUtterances().apply { add("Check my orders") })
        add("memory quote not from user", withMem, "memory_save", """{"kind":"fact","content":"x","quote":"Other words"}""")
        val withSkills = toolDispatcher(FakeScreen(), skills = com.shlok.ezer.core.engine.knowledge.GuideCatalog.loadBundled(), utterances = UserUtterances().apply { add("Create a skill for me") },
            personalSkills = com.shlok.ezer.core.engine.skills.InMemoryPersonalSkills())
        add("skill save missing section", withSkills, "skill_save",
            """{"markdown":"---\nname: order-coffee\ndisplay: Order coffee\ndescription: Use when ordering coffee\n---\n## Entry point\nOpen the app","quote":"Create a skill for me"}""")

        val withHistory = toolDispatcher(FakeScreen(), runSpec = com.shlok.ezer.core.run.RunSpec(com.shlok.ezer.core.run.RunId("t"), "t", "thread",
            priorTurns = listOf(Turn("Earlier", "OK", "succeeded", runId = "r1"))), runRecords = object : com.shlok.ezer.core.run.record.RunRecords {
                override suspend fun summary(runId: String): com.shlok.ezer.core.run.record.RunSummary? = null
                override suspend fun events(runId: String) = emptyList<com.shlok.ezer.core.run.record.RunEvent>()
            })
        add("history turn not found", withHistory, "history_read", """{"turn":5}""")
        add("history not recorded", withHistory, "history_read", """{"turn":1}""")

        val notReady = toolDispatcher(FakeScreen(), sandbox = FakeSandbox(SandboxStatus.NotInstalled), workspace = { "w" })
        add("sandbox not ready", notReady, "run_command", """{"command":"ls"}""")

        out += "read refuses a write" to phone.executeRead(call("phone_tap", """{"x":1,"y":1}""")).content.toString()
        return PromptSurface.entries(out)
    }

    
    fun loop(): String {
        fun fileCall(cls: String, name: String, vararg args: Any): String {
            val m = Class.forName("com.shlok.ezer.core.agent.$cls").declaredMethods.first { it.name == name }.apply { isAccessible = true }
            return m.invoke(null, *args) as String
        }
        val empty = TurnPolicy.afterEmpty(already = false, truncated = false)!!
        val truncated = TurnPolicy.afterEmpty(already = false, truncated = true)!!
        val unconfirmed = TurnPolicy.unconfirmed(listOf("¥89", "\"Sent\""))
        val language = TurnPolicy.language(ReplyLanguage.Mismatch(ReplyLanguage.CHINESE, ReplyLanguage.Family("Latin script")))
        val leaked = TurnPolicy.leakedToolCall("ask_user")
        val progress = TurnPolicy.beforeStep(TurnSnapshot(11, 20))!!
        val final = TurnPolicy.finalTurn()
        val completed = TurnPolicy.closeout(Closeout.Completed)
        val noNewData = TurnPolicy.closeout(Closeout.NoNewData, RunProgress.Task("Collected", 12, null, "2026-10-31"))
        val stuck = GuardVerdict(GuardCode.NoProgress, Severity.Warn, JsonObject(emptyMap()))
        val giveUp = StuckAdvice.next(StuckState(warnings = 1), StuckInput(listOf(stuck), null, null)).second!!
        val typedAgain = StuckAdvice.next(StuckState(typed = mapOf("null\u0000takeout" to 2)), StuckInput(listOf(stuck), "takeout", null)).second!!
        val items = listOf(
            "empty_reply" to empty.text,
            "truncated_reply" to truncated.text,
            "unconfirmed_nudge" to unconfirmed.text,
            "language_nudge" to language.text,
            "leaked_call_nudge" to leaked.text,
            "answer_or_failure" to ANSWER_OR_FAILURE,
            "give_up_advice" to giveUp,
            "repeated_input_advice" to typedAgain,
            "progress_check" to progress.text,
            "final_turn" to final.text,
            "completed_closeout" to completed.text,
            "no_new_data_closeout" to noNewData.text,
            "screenshot_note" to NoticePolicy.imageNote(Verb.Screenshot, offScreen = false),
            "file_image_note" to NoticePolicy.imageNote(Verb.ReadFile, offScreen = true),
            "action_frame_note" to NoticePolicy.imageNote(Verb.Tap, offScreen = false),
            "batch_view_note" to fileCall("AgentLoopKt", "batchViewNote", ""),
            "recalled_note" to NoticePolicy.imageNote(Verb.ViewPastScreens, offScreen = false),
            "nudge_source" to empty.source,
            "unconfirmed_source" to unconfirmed.source,
            "language_source" to language.source,
            "leaked_call_source" to leaked.source,
            "progress_source" to progress.source,
            "final_source" to final.source,
            "closeout_source" to completed.source,
            "replay_source" to fileCall("RouteReplayKt", "getREPLAY_SOURCE"),
            "approved_step_first" to AgentLoop.APPROVED_STEP_FIRST,
            "replay_screen_header" to fileCall("RouteReplayKt", "getREPLAY_SCREEN_HEADER"),
            "replay_no_screen" to fileCall("RouteReplayKt", "getREPLAY_NO_SCREEN"),
            "confirmation_declined" to UserExchange.CONFIRMATION_DECLINED,
            "confirmation_approved" to UserExchange.CONFIRMATION_APPROVED,
            "no_answer_message" to UserExchange.INPUT_TIMEOUT_MESSAGE,
            "handback_note" to UserExchange.HANDBACK_NOTE,
            "no_handback_note" to UserExchange.NO_HANDBACK_NOTE,
            "user_finished_note" to AgentLoop.USER_FINISHED_NOTE,
            "user_finished_prompt" to UserExchange.USER_FINISHED_PROMPT,
            "loop.repeating_items" to Feedback.format("loop.repeating_items", "count" to EachLoopDetector.REPEATS),
        )
        return PromptSurface.entries(items + loopResults())
    }

    
    private fun loopResults(): List<Pair<String, String>> = runBlocking {
        fun reply(vararg calls: Part.ToolCall) = ModelReply(calls.toList(), StopReason.ToolUse, null)
        val done = com.shlok.ezer.core.testing.answerReply("ok")
        val confirm = Part.ToolCall("c", "request_confirmation", "{\"action\":\"send\",\"target\":\"x\",\"content\":\"y\",\"app\":\"com.y\"}")
        val a = FakeModel(reply(Part.ToolCall("o1", "phone_observe", "{}"), Part.ToolCall("o2", "phone_observe", "{}")), reply(confirm), done)
        AgentLoop(a, toolDispatcher(FakeScreen()), "BASE").run("t")
        val b = FakeModel(reply(confirm), done)
        AgentLoop(b, toolDispatcher(FakeScreen()), "BASE", confirmations = null).run("t")
        listOf(a, b).flatMapIndexed { i, m ->
            m.requests.last().flatMap { it.parts }.filterIsInstance<Part.ToolResult>().map { "loop result ${i + 1}.${it.callId}" to it.content }
        }
    }
}
