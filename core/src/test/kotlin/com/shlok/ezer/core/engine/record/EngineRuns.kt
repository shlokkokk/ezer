package com.shlok.ezer.core.engine.record

import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.cap.mcp.McpAnnotations
import com.shlok.ezer.core.cap.mcp.McpConnection
import com.shlok.ezer.core.cap.mcp.McpEndpoint
import com.shlok.ezer.core.cap.mcp.McpResult
import com.shlok.ezer.core.cap.mcp.McpToolDescriptor
import com.shlok.ezer.core.engine.agent.batch.DO_STEPS_TOOL
import com.shlok.ezer.core.engine.agent.loop.SpeedFlags
import com.shlok.ezer.core.engine.run.ChildAgentRunner
import com.shlok.ezer.core.engine.run.RunInbox
import com.shlok.ezer.core.engine.web.FakeWebPort
import com.shlok.ezer.core.engine.web.PageText
import com.shlok.ezer.core.run.MemoryChildRunStore
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunInput
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.testing.InterruptibleStream
import com.shlok.ezer.core.testing.Screen
import com.shlok.ezer.core.testing.ScriptedScreen
import com.shlok.ezer.core.testing.button
import com.shlok.ezer.core.testing.fakeModel
import com.shlok.ezer.core.testing.field
import com.shlok.ezer.core.testing.label
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.HandBack
import com.shlok.ezer.core.tool.HandBackOutcome
import com.shlok.ezer.core.trigger.Scheduled
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Made-up runs: scripted models and fake phones, no real person or content in them. */
@OptIn(ExperimentalCoroutinesApi::class)
internal object EngineRuns {
    class Run(val name: String, val play: suspend TestScope.(EngineStage) -> TaskState)

    private const val APP = "com.x"
    private const val SETTINGS = "com.android.settings"
    private const val CHAT = "com.chat"

    val ALL = listOf(
        Run("simple_answer") { s ->
            val main = s.model("main") { answer("A leap year has 366 days.") }
            s.loop(main, s.tools()).run(s.given("goal", "How many days does a leap year have?"))
        },
        Run("web") { s ->
            val web = FakeWebPort().apply {
                url = "https://news.example.com/top"; title = "News"
                page = PageText(url, title, "Top stories\n1. A new bridge opens", emptyList(), emptyList(), false, null)
            }
            val main = s.model("main") {
                call("web_navigate", "url" to "https://news.example.com/top")
                call("web_read_page")
                answer("The first story is \"A new bridge opens\".")
            }
            s.loop(main, s.tools(web = web)).run(s.given("goal", "What is the first story on news.example.com?"))
        },
        Run("phone") { s ->
            val main = s.model("main") {
                reply { thinking("Look first"); text("I look at the settings."); call("phone_observe") }
                call("phone_tap", "ref" to "@e2", "snapshotId" to "s1")
                call("phone_observe")
                answer("Bluetooth is on.")
            }
            s.loop(main, s.tools(bluetooth())).run(s.given("goal", "Is Bluetooth on?"))
        },
        Run("batch") { s ->
            val screen = ScriptedScreen(listOf(
                Screen(APP, listOf(field("@e1", "Search products", 100), button("@e2", "Search", 200))),
                Screen(APP, listOf(field("@e1", "coffee", 100, hint = false), button("@e2", "Search", 200))),
                Screen(APP, listOf(label("@e1", "Coffee beans $89", 300))),
            ))
            val steps = listOf(
                mapOf("tool" to "phone_type_text", "args" to mapOf("text" to "coffee", "ref" to "@e1", "snapshotId" to "s1")),
                mapOf("tool" to "phone_tap", "args" to mapOf("ref" to "@e2", "snapshotId" to "s1")),
            )
            val main = s.model("main") {
                call("phone_observe")
                call(DO_STEPS_TOOL, "steps" to steps)
                call("phone_observe")
                answer("Coffee beans cost $89.")
            }
            s.loop(main, s.tools(screen), SpeedFlags(batchSteps = true)).run(s.given("goal", "Search for coffee and check the price"))
        },
        Run("stopped") { s ->
            lateinit var stream: InterruptibleStream
            val main = s.tape.model("main") { InterruptibleStream(fakeModel("main") {}, listOf("Let me", "Let me look at the")).also { stream = it } }
            val loop = s.loop(main, s.tools())
            val goal = s.given("goal", "Find the search button")
            val run = async { loop.run(goal) }
            runCurrent()
            s.given("stop", "")
            loop.cancel()
            run.await()
        },
        Run("steering") { s ->
            val main = s.tape.model("main") {
                InterruptibleStream(fakeModel("main") {
                    call("phone_observe")
                    answer("Bluetooth is on.")
                }, listOf("Let me look", "Let me look at Wi-Fi first"))
            }
            val inbox = RunInbox()
            val loop = s.loop(main, s.tools(ScriptedScreen(listOf(Screen(SETTINGS, listOf(label("@e1", "Bluetooth", 80), label("@e2", "On", 300)))))))
            val goal = s.given("goal", "Is Wi-Fi on?")
            val run = async { loop.run(RunSpec(RunId("r1"), goal, "thread"), inbox) }
            runCurrent()
            inbox.send(RunInput.Steer("m1", s.given("message", "Not Wi-Fi, Bluetooth")))
            run.await()
        },
        Run("backup_model") { s ->
            val main = s.model("main") { networkError(); serverError(401); }
            val backup = s.model("backup") { answer("Paris is the capital of France.") }
            s.loop(main, s.tools(), backups = listOf(backup)).run(s.given("goal", "What is the capital of France?"))
        },
        Run("context_too_long") { s ->
            val main = s.model("main") {
                for (i in 1..8) call("wait", "seconds" to 1 + i / 10.0)
                contextOverflow()
                answer("I have waited.")
            }
            s.loop(main, s.tools()).run(s.given("goal", "Wait a moment"))
        },
        Run("declined") { s ->
            val screen = ScriptedScreen(listOf(Screen(APP, listOf(label("@e1", "Headphone store", 40), label("@e2", "Total $25", 800), button("@e3", "Place order", 950)))))
            val main = s.model("main") {
                call("phone_observe")
                call("phone_tap", "ref" to "@e3", "snapshotId" to "s1")
                call("request_confirmation", "action" to "order", "target" to "Headphone store", "content" to "A pair of headphones", "amount" to "$25", "app" to APP)
                reportFailure("You did not agree to the order")
            }
            val loop = s.loop(main, s.tools(screen))
            val goal = s.given("goal", "Buy a pair of headphones")
            val run = async { loop.run(goal) }
            advanceUntilIdle()
            check(loop.state.value is TaskState.WaitingConfirmation) { "${loop.state.value}" }
            loop.answerConfirmation(s.given("confirm", "false").toBoolean())
            run.await()
        },
        Run("expired_reference") { s ->
            val screen = ScriptedScreen(
                listOf(Screen(APP, listOf(button("@e1", "Search", 100))), Screen(APP, listOf(label("@e1", "Search results", 100)))),
                results = listOf(ActionResult.Failed("ref_expired")),
            )
            val main = s.model("main") {
                call("phone_observe")
                call("phone_tap", "ref" to "@e1", "snapshotId" to "s1")
                call("phone_observe")
                call("phone_tap", "ref" to "@e1", "snapshotId" to "s2")
                answer("Search is open.")
                answer("Search is open.")
            }
            s.loop(main, s.tools(screen)).run(s.given("goal", "Tap search"))
        },
        Run("takeover") { s ->
            val main = s.model("main") {
                call("hand_to_user", "reason" to "login", "message" to "Please sign in")
                answer("You are signed in.")
            }
            val loop = s.loop(main, s.tools())
            val goal = s.given("goal", "Open my account page")
            val run = async { loop.run(goal) }
            advanceUntilIdle()
            check(loop.state.value is TaskState.WaitingTakeover) { "${loop.state.value}" }
            loop.resumeAfterTakeover(HandBack(HandBackOutcome.valueOf(s.given("hand back", "complete")), durationMs = 4200, inputCount = 3))
            run.await()
        },
        Run("schedule") { s ->
            val main = s.model("main") {
                call("schedule_task", "goal" to "Water the plants", "at" to "2099-05-04T08:00:00Z")
                answer("I will remind you on 4 May 2099.")
                answer("I will remind you on 4 May 2099.")
            }
            s.loop(main, s.tools(schedule = { Scheduled(true) })).run(s.given("goal", "Remind me to water the plants on 4 May 2099 at 8:00"))
        },
        Run("subtask") { s ->
            val child = s.model("child") { call("wait", "seconds" to 1); answer("The bridge is 300 m long.") }
            val host = ChildAgentRunner({ _: RunSpec -> s.loop(child, s.tools()) }, MemoryChildRunStore(), clock = s.clock)
            val main = s.model("main") {
                call("spawn_agent", "goal" to "How long is the new bridge?")
                answer("The new bridge is 300 m long.")
            }
            val spec = RunSpec(RunId("r1"), s.given("goal", "Find out how long the new bridge is"), "thread")
            s.loop(main, s.tools(childHost = host, spec = spec)).run(spec, RunInbox())
        },
        Run("mcp") { s ->
            val main = s.model("main") {
                call("mcp_demo__search", "query" to "opening hours")
                answer("The library opens at 9:00.")
            }
            s.loop(main, s.tools(mcp = listOf(McpConnection(Library, trust = com.shlok.ezer.core.cap.mcp.McpTrust.TrustAnnotations)))).run(s.given("goal", "When does the library open?"))
        },
        Run("same_action_again") { s ->
            val main = s.model("main") {
                repeat(6) { call("phone_back") }
                reportFailure("The page does not close")
            }
            s.loop(main, s.tools(FakeScreen())).run(s.given("goal", "Close this page"))
        },
        Run("message") { s ->
            val screen = ScriptedScreen(listOf(
                Screen(CHAT, listOf(label("@e1", "Robin Example", 40), field("@e2", "Send a message"), button("@e3", "+", 950))),
                Screen(CHAT, listOf(label("@e1", "Robin Example", 40), field("@e2", "See you tomorrow at the lake", hint = false), button("@e3", "Send", 950))),
                Screen(CHAT, listOf(label("@e1", "Robin Example", 40), label("@e4", "See you tomorrow at the lake", 600), label("@e5", "Sent", 640), field("@e2", "Send a message"))),
            ))
            val main = s.model("main") {
                call("phone_observe")
                call("phone_type_text", "text" to "See you tomorrow at the lake", "ref" to "@e2", "snapshotId" to "s1")
                call("phone_observe")
                call("phone_tap", "ref" to "@e3", "snapshotId" to "s2")
                call("phone_observe")
                answer("Sent to Robin Example: \"See you tomorrow at the lake\".")
            }
            val loop = s.loop(main, s.tools(screen))
            val goal = s.given("goal", "Send Robin Example the message 'See you tomorrow at the lake'")
            val run = async { loop.run(goal) }
            advanceUntilIdle()
            if (loop.state.value is TaskState.WaitingConfirmation) loop.answerConfirmation(s.given("confirm", "true").toBoolean())
            run.await()
        },
        Run("two_calls_at_once") { s ->
            val main = s.model("main") {
                reply { call("phone_observe"); call("phone_back") }
                answer("There is a search button.")
            }
            s.loop(main, s.tools()).run(s.given("goal", "What is on the screen?"))
        },
    )

    private fun bluetooth() = ScriptedScreen(listOf(
        Screen(SETTINGS, listOf(label("@e1", "Settings", 80), button("@e2", "Bluetooth", 300))),
        Screen(SETTINGS, listOf(label("@e1", "Bluetooth", 80), label("@e2", "On", 300))),
    ))

    private object Library : McpEndpoint {
        override val serverId = "demo"
        override fun tools() = listOf(McpToolDescriptor("search", "Searches the library site",
            buildJsonObject { put("type", "object"); put("properties", buildJsonObject { put("query", buildJsonObject { put("type", "string") }) }) },
            McpAnnotations(readOnlyHint = true)))
        override suspend fun call(name: String, arguments: JsonObject) = McpResult("Open from 9:00 to 18:00")
    }
}
