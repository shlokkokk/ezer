package com.shlok.ezer.core.agent

import com.shlok.ezer.core.cap.sandbox.FakeSandbox
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.batch.DO_STEPS_TOOL
import com.shlok.ezer.core.engine.agent.context.ContextBuilder
import com.shlok.ezer.core.engine.agent.context.ContextKind
import com.shlok.ezer.core.engine.agent.context.SystemPrompt
import com.shlok.ezer.core.engine.agent.loop.SpeedFlags
import com.shlok.ezer.core.engine.agent.say.ReplyLanguage
import com.shlok.ezer.core.engine.agent.talk.AttachedPage
import com.shlok.ezer.core.engine.agent.talk.AttachmentLines
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.knowledge.KnowledgeStore
import com.shlok.ezer.core.engine.run.RunInbox
import com.shlok.ezer.core.engine.safety.verify.Verifier
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.engine.web.FakeWebPort
import com.shlok.ezer.core.engine.web.PageText
import com.shlok.ezer.core.engine.web.ScriptRun
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunInput
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.testing.FakeChatModel
import com.shlok.ezer.core.testing.InterruptibleStream
import com.shlok.ezer.core.testing.LoopSnapshot
import com.shlok.ezer.core.testing.Screen
import com.shlok.ezer.core.testing.ScriptedScreen
import com.shlok.ezer.core.testing.WEB_SCRIPT_TOOL
import com.shlok.ezer.core.testing.button
import com.shlok.ezer.core.testing.fakeModel
import com.shlok.ezer.core.testing.field
import com.shlok.ezer.core.testing.label
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.ScriptWebPort
import java.time.ZoneOffset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LoopScenarioTest {
    private val bundled by lazy { KnowledgeStore(KnowledgeStore.loadBundled()) }
    private val catalog by lazy { GuideCatalog.loadBundled() }

    private fun loop(
        model: FakeChatModel, tools: ToolDispatcher, maxSteps: Int = 20,
        checker: FakeChatModel? = null,
        knowledge: KnowledgeStore? = null, skills: GuideCatalog? = null,
        installed: List<Pair<String, String>> = emptyList(), flags: SpeedFlags = SpeedFlags.OFF,
    ) = AgentLoop(
        model, tools, SystemPrompt.identity(), maxSteps, knowledge = knowledge, installedApps = { installed },
        verifier = checker?.let { Verifier(it, null) },
        flags = flags, clock = { CLOCK }, skills = skills, zone = ZoneOffset.UTC,
    )

    private fun snapshot(name: String, end: TaskState, vararg models: Pair<String, FakeChatModel>) {
        models.forEach { (role, m) -> assertEquals("The script for $role was not used up", 0, m.remaining) }
        LoopSnapshot.check(name, LoopSnapshot.render(end.toString(), models.toList()))
    }

    
    private fun List<com.shlok.ezer.core.model.Message>.runtimeState(): String =
        flatMap { it.parts }.filterIsInstance<Part.Text>().last { ContextBuilder.kindOf(it.text) == ContextKind.RuntimeState }.text

    private fun FakeChatModel.lastResult(i: Int): String =
        requests[i].messages.last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().first().content

    @Test fun simplePhoneTask() = runTest {
        val screen = ScriptedScreen(listOf(
            Screen(SETTINGS, listOf(label("@e1", "Settings", 80), button("@e2", "Bluetooth", 300), button("@e3", "WLAN", 400))),
            Screen(SETTINGS, listOf(label("@e1", "Bluetooth", 80), label("@e2", "On", 300))),
        ))
        val main = fakeModel("main") {
            reply { thinking("Look at the screen first"); text("Look at the Settings home page"); call("phone_observe") }
            call("phone_tap", "ref" to "@e2", "snapshotId" to "s1")
            call("phone_observe")
            answer("Bluetooth is on: the Bluetooth page shows \"On\".")
        }
        val checker = fakeModel("checker") { }
        val end = loop(main, toolDispatcher(screen, skills = catalog), checker = checker,
            knowledge = bundled, skills = catalog, installed = listOf(SETTINGS to "Settings")).run("Check whether Bluetooth is on")
        end as TaskState.Succeeded
        assertEquals("Bluetooth is on: the Bluetooth page shows \"On\".", end.answer)
        assertTrue(end.verified)
        assertEquals(listOf(3), end.sources.map { it.step })
        assertEquals(listOf("tap @e2 s1"), screen.calls)
        assertTrue(checker.requests.isEmpty())
        snapshot("a_simple_phone", end, "main" to main)
    }

    @Test fun webTaskWithSiteKnowledge() = runTest {
        val web = FakeWebPort().apply {
            title = "YouTube"
            page = pageText("https://www.youtube.com/feed/trending", "YouTube", "Popular\n1. Today's topic")
        }
        val main = fakeModel("main") {
            call("web_navigate", "url" to "https://www.youtube.com/feed/trending")
            call("web_read_page")
            answer("The top post on YouTube is \"Today's topic\"")
        }
        val tools = toolDispatcher(FakeScreen(), skills = catalog, web = web, sandbox = FakeSandbox())
        val end = loop(main, tools, knowledge = bundled, skills = catalog).run("Use the web to check YouTube's popular list")
        assertTrue("$end", end is TaskState.Succeeded)
        val refs = main.requests[1].messages.contextBodies(ContextKind.SiteKnowledge)
        assertEquals(1, refs.size)
        snapshot("b_web_site_knowledge", end, "main" to main)
    }

    @Test fun emptyReplyIsNudged() = runTest {
        val main = fakeModel("main") {
            reply { thinking("Thinking") }
            call("phone_observe")
            reply { text("Found it, ", "the home page has a \"Search\" button") }
        }
        val end = loop(main, toolDispatcher(FakeScreen())).run("Find the search button")
        assertEquals("Found it, the home page has a \"Search\" button", (end as TaskState.Succeeded).answer)
        assertEquals(ContextKind.Notice, ContextBuilder.kindOf(main.requests[1].messages.withoutRuntime().last()))
        snapshot("c_empty_reply_nudge", end, "main" to main)
    }

    @Test fun staleRefThenReobserve() = runTest {
        val screen = ScriptedScreen(
            listOf(Screen(APP, listOf(button("@e1", "Search", 100))), Screen(APP, listOf(label("@e1", "Search results", 100)))),
            results = listOf(ActionResult.Failed("ref_expired")),
        )
        val main = fakeModel("main") {
            call("phone_observe")
            call("phone_tap", "ref" to "@e1", "snapshotId" to "s1")
            call("phone_observe")
            call("phone_tap", "ref" to "@e1", "snapshotId" to "s2")
            answer("Opened search")
        }
        val end = loop(main, toolDispatcher(screen)).run("Tap search")
        assertTrue("$end", end is TaskState.Succeeded)
        assertTrue("ref_expired" in main.lastResult(2))
        assertTrue(main.lastResult(2), "\"cause\":\"element_lost\"" in main.lastResult(2))
        snapshot("d_ref_expired", end, "main" to main)
    }

    @Test fun irreversibleDeclined() = runTest {
        val screen = ScriptedScreen(listOf(
            Screen(APP, listOf(label("@e1", "Headphone store", 40), label("@e2", "Total $25", 800), button("@e3", "Place order", 950))),
        ))
        val main = fakeModel("main") {
            call("phone_observe")
            call("phone_tap", "ref" to "@e3", "snapshotId" to "s1")
            call("request_confirmation", "action" to "order", "target" to "Headphone store", "content" to "A pair of headphones", "amount" to "¥25", "app" to APP)
            reportFailure("The user did not agree to place the order")
        }
        val l = loop(main, toolDispatcher(screen))
        val run = async { l.run("Buy a pair of headphones") }
        advanceUntilIdle()
        assertTrue("${l.state.value}", l.state.value is TaskState.WaitingConfirmation)
        l.answerConfirmation(false)
        val end = run.await()
        assertEquals(TaskState.Failed("The user did not agree to place the order", FailKind.GaveUp), end)
        assertFalse(screen.calls.any { it.startsWith("tap @e3") })
        assertTrue("confirmation_required" in main.lastResult(2))
        assertTrue("confirmation_declined" in main.lastResult(3))
        snapshot("e_irreversible_declined", end, "main" to main)
    }

    @Test fun batchSteps() = runTest {
        val screen = ScriptedScreen(listOf(
            Screen(APP, listOf(field("@e1", "Search products", 100), button("@e2", "Search", 200))),
            Screen(APP, listOf(field("@e1", "coffee", 100, hint = false), button("@e2", "Search", 200))),
            Screen(APP, listOf(label("@e1", "Coffee beans $89", 300))),
        ))
        val steps = listOf(
            mapOf("tool" to "phone_type_text", "args" to mapOf("text" to "coffee", "ref" to "@e1", "snapshotId" to "s1")),
            mapOf("tool" to "phone_tap", "args" to mapOf("ref" to "@e2", "snapshotId" to "s1")),
        )
        val main = fakeModel("main") {
            call("phone_observe")
            call(DO_STEPS_TOOL, "steps" to steps)
            call("phone_observe")
            answer("Coffee beans $89")
        }
        val end = loop(main, toolDispatcher(screen), flags = SpeedFlags(batchSteps = true)).run("Search coffee and check prices")
        assertTrue("$end", end is TaskState.Succeeded)
        assertEquals(listOf("type @e1 coffee", "tap @e2 s1"), screen.calls)
        snapshot("f_batch_steps", end, "main" to main)
    }

    @Test fun browserScriptWithGatedSubAction() = runTest {
        val web = FakeWebPort().apply {
            elements = listOf(button("@e1", "Search", 100).copy(resourceId = "#go"), button("@e2", "Place order", 300).copy(resourceId = "#order"))
        }
        val port = ScriptWebPort(web) { b ->
            b.call("snapshot", JsonObject(emptyMap()))
            b.call("tap", buildJsonObject { put("ref", "@e1") })
            b.call("snapshot", JsonObject(emptyMap()))
            b.call("tap", buildJsonObject { put("ref", "@e2") })
            ScriptRun.Done("\"unreachable\"")
        }
        val main = fakeModel("main") {
            call("web_navigate", "url" to "https://shop.example.com/")
            call(WEB_SCRIPT_TOOL, "code" to "await ezer.tap('@e1'); await ezer.tap('@e2')")
            reportFailure("Placing the order needs user confirmation; the script did not run it")
        }
        val end = loop(main, toolDispatcher(FakeScreen(), web = port)).run("Search, then place the order")
        assertTrue("$end", end is TaskState.Failed)
        assertEquals(1, web.calls.count { it.startsWith("tapRef") })
        assertTrue("confirmation_required" in main.lastResult(2))
        snapshot("g_browser_script_gated", end, "main" to main)
    }

    @Test fun providerErrors() = runTest {
        val main = fakeModel("main") {
            rateLimited(retryAfterMs = 500)
            networkError()
            call("phone_observe")
            serverError(503)
            answer("Found it")
        }
        val end = loop(main, toolDispatcher(FakeScreen())).run("Find the search button")
        com.shlok.ezer.core.testing.assertAnswered("Found it", end)
        assertEquals(5, main.requests.size)
        assertEquals(main.requests[3], main.requests[4])
        snapshot("h_provider_errors", end, "main" to main)
    }

    @Test fun contextOverflowCompressesAndContinues() = runTest {
        val main = fakeModel("main") {
            for (i in 1..8) call("wait", "seconds" to 1 + i / 10.0)
            contextOverflow()
            answer("Finished waiting")
        }
        val end = loop(main, toolDispatcher(FakeScreen())).run("Wait a moment")
        assertTrue("$end", end is TaskState.Succeeded)
        assertTrue(main.requests[9].messages.size < main.requests[8].messages.size)
        snapshot("i_context_overflow", end, "main" to main)
    }

    @Test fun stepBudgetExhausted() = runTest {
        val main = fakeModel("main") {
            for (i in 1..3) call("wait", "seconds" to 1 + i / 10.0)
            reportFailure("Checked the home page and menu, not found")
        }
        val end = loop(main, toolDispatcher(FakeScreen()), maxSteps = 3).run("Find dark mode")
        assertEquals(TaskState.Failed("Checked the home page and menu, not found", FailKind.GaveUp), end)
        assertEquals(listOf("end_not_done"), main.requests.last().toolNames)
        snapshot("j_step_budget", end, "main" to main)
    }

    @Test fun truncatedAndMalformed() = runTest {
        val main = fakeModel("main") {
            truncated("Let me open it first")
            malformedCall("phone_tap")
            answer("Found it")
        }
        val end = loop(main, toolDispatcher(FakeScreen())).run("Find the search button")
        assertTrue("$end", end is TaskState.Succeeded)
        assertTrue("invalid_arguments" in main.lastResult(2))
        snapshot("k_truncated_malformed", end, "main" to main)
    }

    @Test fun ungroundedValueIsNudgedOnceThenLabelled() = runTest {
        val screen = ScriptedScreen(listOf(Screen(APP, listOf(label("@e1", "Coffee beans $89", 300)))))
        val main = fakeModel("main") {
            call("phone_observe")
            answer("Coffee beans $79")
            answer("Coffee beans $79 (seen on the page)")
        }
        val checker = fakeModel("checker") {
            verdict("fail", "The screen says $89", "Check the price of coffee beans" to null)
            verdict("fail", "The screen says $89", "Check the price of coffee beans" to null)
        }
        val end = loop(main, toolDispatcher(screen), checker = checker).run("Check the price of coffee beans")
        end as TaskState.Succeeded
        assertFalse(end.verified)
        assertEquals(listOf("79", "The screen says $89"), end.unconfirmed)
        assertEquals(ContextKind.Notice, ContextBuilder.kindOf(main.requests[2].messages.withoutRuntime().last()))
        snapshot("l_unconfirmed_labelled", end, "main" to main, "verifier" to checker)
    }

    @Test fun irreversibleDoneDirectlyIsVerified() = runTest {
        val screen = ScriptedScreen(listOf(
            Screen(CHAT, listOf(label("@e1", "Alex Chen", 40), field("@e2", "Send a message"), button("@e3", "+", 950))),
            Screen(CHAT, listOf(label("@e1", "Alex Chen", 40), field("@e2", "See you tomorrow", hint = false), button("@e3", "Send", 950))),
            Screen(CHAT, listOf(label("@e1", "Alex Chen", 40), label("@e4", "See you tomorrow", 600), label("@e5", "Sent", 640), field("@e2", "Send a message"))),
        ))
        val main = fakeModel("main") {
            call("phone_observe")
            call("phone_type_text", "text" to "See you tomorrow", "ref" to "@e2", "snapshotId" to "s1")
            call("phone_tap", "ref" to "@e3", "snapshotId" to "s1")
            call("phone_observe")
            answer("Sent Alex Chen \"See you tomorrow\"; the chat shows \"Sent\".")
        }
        val checker = fakeModel("checker") { verdict("pass", "The chat shows Sent", "Send Alex Chen 'see you tomorrow'" to "Sent") }
        val end = loop(main, toolDispatcher(screen), checker = checker).run("Send Alex Chen 'see you tomorrow'")
        assertTrue("$end", end is TaskState.Succeeded && end.verified)
        assertTrue(screen.calls.any { it.startsWith("tap @e3") })
        snapshot("m_irreversible_verified", end, "main" to main, "verifier" to checker)
    }

    @Test fun answerInOtherLanguageIsNudgedOnce() = runTest {
        val screen = ScriptedScreen(listOf(Screen(SETTINGS, listOf(label("@e1", "About phone", 80), label("@e2", "Android version 14", 300),
            label("@e3", "Used 250.53 GB / 512 GB", 400)))))
        val main = fakeModel("main") {
            call("phone_observe")
            answer(KOREAN_ANSWER)
            answer("Android version: 14 (Android version). Storage: 250.53 GB of 512 GB is used (Used), as shown on About phone (About phone).")
        }
        val end = loop(main, toolDispatcher(screen)).run("What Android version is this phone on, and how much storage is used?")
        end as TaskState.Succeeded
        assertTrue(end.answer, end.answer.startsWith("Android version: 14"))
        val notice = main.requests[2].messages.withoutRuntime().last()
        assertEquals(ContextKind.Notice, ContextBuilder.kindOf(notice))
        assertTrue("translation (original)" in (notice.parts.single() as Part.Text).text)
        snapshot("n_answer_language_nudge", end, "main" to main)
    }

    @Test fun answerLanguageIsNudgedOnlyOnce() = runTest {
        val screen = ScriptedScreen(listOf(Screen(SETTINGS, listOf(label("@e1", "About phone", 80), label("@e2", "Android version 14", 300),
            label("@e3", "Used 250.53 GB / 512 GB", 400)))))
        val main = fakeModel("main") {
            call("phone_observe")
            answer(KOREAN_ANSWER)
            answer(KOREAN_ANSWER)
        }
        val end = loop(main, toolDispatcher(screen)).run("What Android version is this phone on, and how much storage is used?")
        assertEquals(KOREAN_ANSWER, (end as TaskState.Succeeded).answer)
        assertEquals(0, main.remaining)
        assertEquals(3, main.requests.size)
    }

    @Test fun browserPageAnswerFollowsTheUserWords() = runTest {
        val attached = AttachedPage.Page("https://shop.example.com/s?k=noise-cancelling-headphones", "Noise-cancelling headphones - Search results")
        val web = FakeWebPort().apply {
            title = attached.title
            page = pageText(attached.url, attached.title, "In-ear noise-cancelling headphones B2 Pro $649\nOver-ear noise-cancelling headphones C3 Max $899")
        }
        val answer = "The only one on this page under $700 is the in-ear noise-cancelling B2 Pro at $649; the over-ear C3 Max costs $899, over budget, so B2 Pro it is."
        val main = fakeModel("main") {
            call("web_read_page")
            answer(answer)
        }
        val end = loop(main, toolDispatcher(FakeScreen(), web = web)).run(AttachedPage.compose(attached, "Pick one on this page under 700"))
        assertEquals(answer, (end as TaskState.Succeeded).answer)
        assertEquals(2, main.requests.size)
        val hint = main.requests[0].messages.runtimeState()
        assertTrue(hint, "latest message: \"Pick one on this page under 700\"" in hint)
    }

    @Test fun browserPageSteerFollowsTheUserWords() = runTest {
        browserPageSteer("Just look at the selected one", quoted = "Just look at the selected one")
    }

    @Test fun selectionOnlySteerKeepsTheOpeningWords() = runTest {
        browserPageSteer("", quoted = "Pick one on this page under 700")
    }

    
    private suspend fun browserPageSteer(words: String, quoted: String) {
        val attached = AttachedPage.Page("https://shop.example.com/s?k=headphones", "Noise Cancelling Headphones - Search Results")
        val web = FakeWebPort().apply {
            title = attached.title
            page = pageText(attached.url, attached.title, "In-ear noise-cancelling headphones B2 Pro $649\nOver-ear noise-cancelling headphones C3 Max $899")
        }
        val answer = "The selected one is the in-ear noise-cancelling B2 Pro at $649, under $700; the over-ear C3 Max costs $899, over budget, so B2 Pro it is."
        val main = fakeModel("main") { answer(answer) }
        val inbox = RunInbox().apply { send(RunInput.Steer("m1", AttachedPage.compose(attached.copy(selection = "B2 Pro 649"), words))) }
        val end = loop(main, toolDispatcher(FakeScreen(), web = web))
            .run(RunSpec(RunId("r1"), AttachedPage.compose(attached, "Pick one on this page under 700"), "thread-1"), inbox)
        assertEquals(answer, (end as TaskState.Succeeded).answer)
        assertEquals(1, main.requests.size)
        val hint = main.requests[0].messages.runtimeState()
        assertTrue(hint, "latest message: \"$quoted\"" in hint)
    }

    @Test fun quotedReplyFollowsTheUserWords() = runTest {
        val goal = QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Ezer, KOREAN_REPLY), "So which is better value")
        assertNotNull(ReplyLanguage.mismatch(goal, HEADPHONES_ANSWER))
        val main = fakeModel("main") { answer(HEADPHONES_ANSWER) }
        val end = loop(main, toolDispatcher(FakeScreen())).run(goal)
        assertEquals(HEADPHONES_ANSWER, (end as TaskState.Succeeded).answer)
        assertEquals(1, main.requests.size)
        val hint = main.requests[0].messages.runtimeState()
        assertTrue(hint, "latest message: \"So which is better value\"" in hint)
    }

    @Test fun quotedSteerFollowsTheUserWords() = runTest {
        val steer = QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Ezer, KOREAN_REPLY), "So which is better value")
        assertNotNull(ReplyLanguage.mismatch(steer, HEADPHONES_ANSWER))
        val main = fakeModel("main") { answer(HEADPHONES_ANSWER) }
        val inbox = RunInbox().apply { send(RunInput.Steer("m1", steer)) }
        val end = loop(main, toolDispatcher(FakeScreen())).run(RunSpec(RunId("r1"), "Compare these two noise-cancelling headphones for me", "thread-1"), inbox)
        assertEquals(HEADPHONES_ANSWER, (end as TaskState.Succeeded).answer)
        assertEquals(1, main.requests.size)
        val hint = main.requests[0].messages.runtimeState()
        assertTrue(hint, "latest message: \"So which is better value\"" in hint)
    }

    @Test fun attachedFileFollowsTheUserWords() = runTest {
        val goal = AttachmentLines.compose("Sum it up", listOf("/workspace/inbox/분기_재무_보고서_최종_수정본_검토_완료_본사_제출용_영업팀_공유.pdf" to "2 KB"))
        assertNotNull(ReplyLanguage.mismatch(goal, REPORT_ANSWER))
        val main = fakeModel("main") { answer(REPORT_ANSWER) }
        val end = loop(main, toolDispatcher(FakeScreen())).run(goal)
        assertEquals(REPORT_ANSWER, (end as TaskState.Succeeded).answer)
        assertEquals(1, main.requests.size)
        val hint = main.requests[0].messages.runtimeState()
        assertTrue(hint, "latest message: \"Sum it up\"" in hint)
    }

    @Test fun toolCallLeakedAsTextIsNudgedOnce() = runTest {
        val screen = ScriptedScreen(listOf(Screen(SETTINGS, listOf(label("@e1", "About phone", 80), label("@e2", "Android version 14", 300)))))
        val main = fakeModel("main") {
            answer(LEAKED_OBSERVE)
            call("phone_observe")
            answer(ANDROID_14)
        }
        val end = loop(main, toolDispatcher(screen)).run("What Android version is this phone?")
        assertEquals(ANDROID_14, (end as TaskState.Succeeded).answer)
        val notice = main.requests[1].messages.withoutRuntime().last()
        assertEquals(ContextKind.Notice, ContextBuilder.kindOf(notice))
        assertTrue("`phone_observe`" in (notice.parts.single() as Part.Text).text)
        snapshot("o_tool_call_as_text_nudge", end, "main" to main)
    }

    @Test fun toolCallLeakedTwiceEndsTheTask() = runTest {
        val screen = ScriptedScreen(listOf(Screen(SETTINGS, listOf(label("@e1", "About phone", 80)))))
        val main = fakeModel("main") {
            answer(LEAKED_OBSERVE)
            answer(LEAKED_OBSERVE)
        }
        val end = loop(main, toolDispatcher(screen)).run("What Android version is this phone?")
        end as TaskState.Failed
        assertEquals(FailKind.Model, end.kind)
        assertFalse(end.reason, "<tool_call>" in end.reason)
        assertEquals(2, main.requests.size)
    }

    @Test fun toolCallLeakAfterARealCallIsNudgedAgain() = runTest {
        val screen = ScriptedScreen(listOf(Screen(SETTINGS, listOf(label("@e1", "About phone", 80), label("@e2", "Android version 14", 300)))))
        val main = fakeModel("main") {
            answer(LEAKED_OBSERVE)
            call("phone_observe")
            answer(LEAKED_OBSERVE)
            answer(ANDROID_14)
        }
        val end = loop(main, toolDispatcher(screen)).run("What Android version is this phone?")
        assertEquals(ANDROID_14, (end as TaskState.Succeeded).answer)
        assertEquals(0, main.remaining)
    }

    @Test fun answerAboutToolCallMarkupIsDelivered() = runTest {
        val screen = ScriptedScreen(listOf(Screen(SETTINGS, listOf(label("@e1", "Settings", 80)))))
        val explanation = "Some models wrap tool calls in <tool_call>, with <function=tool name> and several <parameter=param name> inside."
        val main = fakeModel("main") { answer(explanation) }
        val end = loop(main, toolDispatcher(screen)).run("What does the model's tool call format look like?")
        assertEquals(explanation, (end as TaskState.Succeeded).answer)
        assertEquals(1, main.requests.size)
    }

    @Test fun steerKeepsTheInterruptedReply() = runTest {
        val screen = ScriptedScreen(listOf(Screen(SETTINGS, listOf(label("@e1", "Bluetooth", 80), label("@e2", "On", 300)))))
        val main = fakeModel("main") {
            call("phone_observe")
            answer("Bluetooth is on: the Bluetooth page shows \"On\".")
        }
        val model = InterruptibleStream(main, listOf("Let me take a look first", "Let me check whether Wi-Fi is on first"))
        val inbox = RunInbox()
        val running = async {
            AgentLoop(model, toolDispatcher(screen), SystemPrompt.identity(), clock = { CLOCK }, zone = ZoneOffset.UTC, streamReplies = true)
                .run(RunSpec(RunId("r1"), "Check whether Wi-Fi is on", "thread-1"), inbox)
        }
        model.entered.await()
        inbox.send(RunInput.Steer("m1", "Not Wi-Fi, Bluetooth"))
        val end = running.await()
        assertTrue(model.cancelled)
        assertEquals("Bluetooth is on: the Bluetooth page shows \"On\".", (end as TaskState.Succeeded).answer)
        val seen = main.requests[0].messages
        val kept = seen.indexOfFirst { it.role == Role.Assistant }
        assertEquals(listOf(Part.Text("Let me check whether Wi-Fi is on first")), seen[kept].parts)
        assertTrue((seen[kept + 1].parts.first() as Part.Text).text.startsWith(AgentLoop.STEER_MARKER))
        val hint = seen.runtimeState()
        assertTrue(hint, "latest message: \"Not Wi-Fi, Bluetooth\"" in hint)
        snapshot("p_steer_keeps_interrupted_reply", end, "main" to main)
    }

    private companion object {
        const val LEAKED_OBSERVE = "<tool_call>\n<function=phone_observe>\n</function>\n</tool_call>"
        const val ANDROID_14 = "This phone runs Android 14, as seen on the About phone page."
        const val KOREAN_REPLY = "첫 번째 제품은 399달러이고 소음 차단 성능이 가장 좋습니다. " +
            "두 번째 제품은 429달러이고 장거리 비행에서 더 편안합니다. 두 제품 모두 배터리가 오래가고 충전도 빠르며 휴대용 케이스가 함께 제공됩니다."
        const val HEADPHONES_ANSWER = "Depends what you care about: the first pair is 30 dollars cheaper with better noise cancelling; the second is more comfortable for long wear, good for long flights. For value alone, pick the first."
        const val REPORT_ANSWER = "The quarterly report has three key points: revenue grew slightly over last quarter, costs were well controlled, and next quarter focuses on expanding overseas markets."
        const val KOREAN_ANSWER = "휴대전화 정보 페이지를 열어서 직접 확인해 보았습니다. 이 휴대전화의 안드로이드 버전은 14 이고, 저장 공간은 전체 512 GB 중에서 현재 250.53 GB 를 이미 사용하고 있으며, 두 숫자는 모두 이 페이지 화면에 그대로 표시되어 있는 값입니다."
        const val CLOCK = 1_761_300_000_000L
        const val SETTINGS = "com.android.settings"
        const val CHAT = "com.chat"
        const val APP = "com.x"
        fun pageText(url: String, title: String, text: String) =
            PageText(url, title, text, emptyList(), emptyList(), false, null)
    }
}
