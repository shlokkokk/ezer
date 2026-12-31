package com.shlok.ezer.task.ui

import com.shlok.ezer.core.engine.assembly.knownTools
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.learn.replay.Anchors
import com.shlok.ezer.core.learn.replay.Selector
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.safety.guard.GuardCode
import com.shlok.ezer.core.safety.guard.GuardVerdict
import com.shlok.ezer.core.safety.guard.Severity
import com.shlok.ezer.core.safety.verify.AnswerSource
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.i18n.ToolLabels
import com.shlok.ezer.record.RunHandle
import com.shlok.ezer.record.RunRecordStore
import com.shlok.ezer.strings.EnglishStrings
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RunTimelineViewModelTest {
    @get:Rule val texts = EnglishStrings()

    @get:Rule val tmp = TemporaryFolder()

    private var clock = 1_760_000_000_000L
    private val store by lazy { RunRecordStore(tmp.root.resolve("files"), { null }, 30, { clock }) { it } }

    private fun run(goal: String, block: RunHandle.() -> Unit): String {
        val h = store.open(goal)
        h.block()
        h.close()
        return h.runId
    }

    private fun ready(runId: String) = RunTimelineViewModel(store, runId).load() as TimelineUi.Ready

    @Test fun recordedGoalsKeepTheirConfirmationsAfterTheTaskEnds() {
        val criteria = listOf("confirm the address", "confirm the store name", "give a recommendation")
        val id = run("find a cafe") {
            event(RunEvent.Criteria(clock, criteria, emptyList(), confirmedIds = setOf(1)))
            event(RunEvent.Criteria(clock, criteria, emptyList(), complete = true, confirmedIds = setOf(1, 2, 3)))
            event(RunEvent.TaskEnded(clock, "succeeded", "latte recommended"))
        }
        assertEquals(criteria, ready(id).header.criteria)
        assertEquals(setOf(1, 2, 3), ready(id).header.confirmedIds)
        val old = run("old task") { event(RunEvent.Criteria(clock, criteria, emptyList())) }
        assertNull(ready(old).header.confirmedIds)
    }

    
    @Test fun anUnfinishedRunOfALiveTaskReadsAsRunning() {
        val h = store.open("open settings")
        store.append(h.runId, RunEvent.ModelReply(clock + 1_000, 1, "", null, null, 500, 10, 0, 900, repliedAtMs = clock + 1_000))
        val live = RunTimelineViewModel(store, h.runId, alive = { it == h.runId }).load() as TimelineUi.Ready
        assertTrue("not ended counts as running", live.header.running)
        store.append(h.runId, RunEvent.TaskEnded(clock + 2_000, "succeeded", "ready"))
        val done = RunTimelineViewModel(store, h.runId, alive = { it == h.runId }).load() as TimelineUi.Ready
        assertFalse("no rereading after it ends", done.header.running)
    }

    
    @Test fun anUnfinishedRunWhoseTaskIsGoneIsNotRunning() {
        val h = store.open("open settings")
        store.append(h.runId, RunEvent.ModelReply(clock + 1_000, 1, "", null, null, 500, 10, 0, 900, repliedAtMs = clock + 1_000))
        val gone = RunTimelineViewModel(store, h.runId, alive = { false }).load() as TimelineUi.Ready
        assertFalse(gone.header.running)
        val other = RunTimelineViewModel(store, h.runId, alive = { it == "another-run" }).load() as TimelineUi.Ready
        assertFalse("another task running does not count this time", other.header.running)
    }

    @Test fun aFinishedRunOffersOnlyThePagesItHasSomethingFor() {
        val plain = run("what time is it") { event(RunEvent.TaskEnded(clock, "succeeded", "noon")) }
        assertEquals(TimelinePages(report = true), ready(plain).pages)

        val full = run("find a cafe") {
            media(1, byteArrayOf(1, 2, 3))
            event(RunEvent.TaskPlayback(clock, 1, "phone_tap", "a", 1, null))
            event(RunEvent.Sources(clock, listOf(AnswerSource(1, "read", null, "Cafe", 1, listOf(1)))))
            event(RunEvent.TaskEnded(clock, "succeeded", "latte recommended"))
        }
        assertEquals(TimelinePages(report = true, replay = true, sources = true), ready(full).pages)
    }

    @Test fun replayIsNotOfferedWhenItsScreenshotsAreGone() {
        val id = run("find a cafe") {
            event(RunEvent.TaskPlayback(clock, 1, "phone_tap", "a", 1, 2))
            event(RunEvent.TaskEnded(clock, "succeeded", "latte recommended"))
        }
        assertEquals(TimelinePages(report = true), ready(id).pages)
    }

    @Test fun aRunningTaskOffersNoReportYet() {
        val h = store.open("open settings")
        store.append(h.runId, RunEvent.ModelReply(clock, 1, "", null, null, 500, 10, 0, 900, repliedAtMs = clock))
        val live = RunTimelineViewModel(store, h.runId, alive = { it == h.runId }).load() as TimelineUi.Ready
        assertEquals(TimelinePages(), live.pages)
    }

    @Test fun usedMemoryAppearsInProcessHeader() {
        val id = run("summary") { event(RunEvent.MemoryUsed(clock, listOf("m1", "m2"))) }
        val ui = RunTimelineViewModel(store, id, resolveMemory = { ids -> ids.map { "memory $it" } }).load() as TimelineUi.Ready
        assertEquals(listOf("memory m1", "memory m2"), ui.header.usedMemory)
    }

    @Test fun headerCarriesRunMetrics() {
        val id = run("check the forecast") {
            event(RunEvent.TaskStarted(clock, "check the forecast", "m1"))
            event(RunEvent.ModelReply(clock + 3_000, 1, "", null, null, 1_000, 100, 0, 2_500, repliedAtMs = clock + 3_000))
            event(RunEvent.TaskEnded(clock + 4_000, "succeeded", "sunny"))
        }
        val m = ready(id).header.metrics!!
        assertEquals(id, m.runId)
        assertEquals(4_000L, m.totalMs)
        assertEquals(3_000L, m.firstFeedbackMs)
        assertEquals(1, m.modelCalls)
    }

    @Test fun headerCarriesTheStepLimit() {
        val limited = run("check the forecast") {
            event(RunEvent.TaskStarted(clock, "check the forecast", "m1", stepLimit = 60))
            event(RunEvent.TaskEnded(clock + 1_000, "succeeded", "sunny"))
        }
        assertEquals(60, ready(limited).header.stepLimit)
        val unlimited = run("look at the battery") {
            event(RunEvent.TaskStarted(clock, "look at the battery", "m1"))
            event(RunEvent.TaskEnded(clock + 1_000, "succeeded", "85%"))
        }
        assertNull(ready(unlimited).header.stepLimit)
    }

    @Test fun headerUsesAllMeteredCallsWhenAvailable() {
        val id = run("check the forecast") {
            event(RunEvent.TaskStarted(clock, "check the forecast", "m1"))
            event(RunEvent.ModelReply(clock + 1_000, 1, "", null, null, 100, 20, 0, 900, repliedAtMs = clock + 1_000))
            event(RunEvent.ModelCalls(clock + 2_000, calls = 3, unreported = 0,
                inputTokens = 300, outputTokens = 80, cachedTokens = 40, httpCalls = 3, httpUnreported = 0))
            event(RunEvent.TaskEnded(clock + 3_000, "succeeded", "sunny"))
        }
        val header = ready(id).header
        assertEquals("main loop and side calls combined; cached input is not added again", 380L, header.tokensUsed)

        val legacy = run("old record") {
            event(RunEvent.TaskStarted(clock, "old record", "m1", tokenBudget = 100_000))
            event(RunEvent.ModelReply(clock + 1_000, 1, "", null, null, 100, 20, 0, 900, repliedAtMs = clock + 1_000))
            event(RunEvent.TaskEnded(clock + 2_000, "succeeded", "ready"))
        }
        assertEquals("old records without a total event fall back to the main loop Token", 120L, ready(legacy).header.tokensUsed)
        assertNull(ready(legacy).header.metrics!!.allInputTokens)
    }

    
    @Test fun stepsUsedNeverExceedsTheLimit() {
        val id = run("track the parcel") {
            event(RunEvent.TaskStarted(clock, "track the parcel", "m1", stepLimit = 3))
            (1..4).forEach { step -> event(RunEvent.ModelReply(clock + step * 1_000L, step, "", null, null, 500, 10, 0, 900, repliedAtMs = clock + step * 1_000L)) }
            event(RunEvent.TaskEnded(clock + 5_000, "failed", "reached 3 step limit"))
        }
        assertEquals(3, ready(id).header.stepsUsed)
        val early = run("look at the battery") {
            event(RunEvent.TaskStarted(clock, "look at the battery", "m1", stepLimit = 30))
            event(RunEvent.ModelReply(clock + 1_000, 1, "", null, null, 500, 10, 0, 900, repliedAtMs = clock + 1_000))
            event(RunEvent.ModelReply(clock + 2_000, 2, "85%", null, null, 500, 10, 0, 900, repliedAtMs = clock + 2_000))
            event(RunEvent.TaskEnded(clock + 3_000, "succeeded", "85%"))
        }
        assertEquals(2, ready(early).header.stepsUsed)
    }

    @Test fun groupsEventsIntoSteps() {
        val long = "i".repeat(100)
        val id = run("look at the battery") {
            event(RunEvent.TaskStarted(clock, "look at the battery", "m1"))
            event(RunEvent.Criteria(clock, listOf("see the battery percentage"), emptyList()))
            event(RunEvent.ModelReply(clock, 1, long, "phone_launch_app", """{"package":"com.android.settings"}""", 10, 1, null))
            event(RunEvent.ToolResult(clock, 1, "phone_launch_app", """{"ok":true}""", true, null))
            event(RunEvent.ModelReply(clock, 2, "have a look", "phone_observe", "{}", 10, 1, null))
            event(RunEvent.ToolResult(clock, 2, "phone_observe", """{"ok":true,"elements":[]}""", null, 1))
            media(1, byteArrayOf(1, 2, 3))
            event(RunEvent.Media(clock, 1, 2, "com.android.settings"))
            event(RunEvent.ModelReply(clock, 3, "", "phone_tap", """{"ref":"@e3"}""", 10, 1, null))
            event(RunEvent.ToolResult(clock, 3, "phone_tap", """{"ok":true}""", false, null))
            event(RunEvent.ModelReply(clock, 4, "", "phone_tap", """{"ref":"@e9"}""", 10, 1, null))
            event(RunEvent.ToolResult(clock, 4, "phone_tap", """{"ok":false,"error":"ref_expired","message":"x"}""", null, null))
            clock += 65_000
            event(RunEvent.TaskEnded(clock, "succeeded", "85%"))
        }
        val ui = ready(id)
        assertEquals(listOf(1, 2, 3, 4), ui.steps.map { it.step })
        val (launch, look, tap, stale) = ui.steps
        assertEquals(long, launch.said)
        assertEquals("Open app", launch.tool)
        assertEquals("com.android.settings", launch.detail)
        assertEquals("Worked", launch.result)
        assertEquals("Look at screen", look.tool)
        assertEquals(1, look.screenshotId)
        assertTrue(store.screen(id, 1)!!.isFile)
        assertEquals("No change", tap.result)
        assertEquals("Error: Screen changed; needs a fresh look", stale.result)
        assertNull(launch.screenshotId)

        val h = ui.header
        assertEquals("look at the battery", h.goal)
        assertEquals(listOf("see the battery percentage"), h.criteria)
        assertEquals("Done", h.outcome)
        assertEquals("1 min 5 s", h.duration)
        assertEquals(4, h.modelCalls)
        assertEquals("Not checked", h.verdict)
    }

    
    @Test fun aStepDetailIsNotCutInsideAnEmoji() {
        val id = run("send a message") {
            event(RunEvent.TaskStarted(clock, "send a message", "m1"))
            event(RunEvent.ModelReply(clock, 1, "", "phone_type_text", """{"text":"${"j".repeat(79)}🎉also"}""", 10, 1, null))
            event(RunEvent.ToolResult(clock, 1, "phone_type_text", """{"ok":true}""", true, null))
            event(RunEvent.TaskEnded(clock, "succeeded", "ready"))
        }
        assertEquals("j".repeat(79) + "…", ready(id).steps.single().detail)
    }

    
    @Test fun anErrorMessageIsNotCutInsideAnEmoji() {
        val message = "j".repeat(239) + "🎉also"
        assertEquals("Error: " + "j".repeat(239), RunTimelineViewModel.failureLabel("""{"ok":false,"error":"odd_code","message":"$message"}"""))
    }

    @Test fun rejectedLightReplyCountsAsCallButNotStep() {
        val id = run("look at the battery") {
            event(RunEvent.ModelReply(clock, 1, "", "phone_observe", "{}", 10, 1, null, model = "light", role = "light_rejected"))
            event(RunEvent.ModelReply(clock, 1, "", "phone_tap", """{"ref":"@e3"}""", 10, 1, null, model = "main", role = "main"))
            event(RunEvent.ToolResult(clock, 1, "phone_tap", """{"ok":true}""", true, null))
            event(RunEvent.TaskEnded(clock, "succeeded", "85%"))
        }
        val ui = ready(id)
        assertEquals(2, ui.header.modelCalls)
        assertEquals(ToolLabels(knownTools()).label("phone_tap"), ui.steps.single().tool)
    }

    @Test fun stepTimingIncludesModelRetryAndToolWithoutCountingBatchChildrenTwice() {
        val id = run("continuous operation") {
            event(RunEvent.ModelReply(clock, 1, "", "phone_observe", "{}", null, null, null,
                latencyMs = 1_200, role = "light_rejected"))
            event(RunEvent.ModelReply(clock, 1, "", "do_steps", "{}", null, null, null,
                latencyMs = 2_300, retryWaitMs = 500))
            event(RunEvent.ToolResult(clock, 1, "phone_tap", """{"ok":true}""", true, null,
                durationMs = 700, source = "batch"))
            event(RunEvent.ToolResult(clock, 1, "phone_type_text", """{"ok":true}""", true, null,
                durationMs = 900, source = "batch"))
            event(RunEvent.ToolResult(clock, 1, "do_steps", """{"ok":true}""", true, null,
                durationMs = 2_000, source = "model"))
        }
        val timing = ready(id).steps.single().timing
        assertEquals(4_000L, timing.modelMs)
        assertEquals(2_000L, timing.toolMs)
        assertEquals(500L, timing.retryMs)
        assertEquals(6_000L, timing.totalMs)
        assertEquals("about 6.0 s · model 4.0 s · action 2.0 s · incl. retries 500 ms",
            RunTimelineViewModel.timingLabel(timing))
    }

    @Test fun replayTimingAndLegacyMissingTimingAreLabeledHonestly() {
        val replay = run("replay") {
            event(RunEvent.ToolResult(clock, 1, "phone_tap", """{"ok":true}""", true, null,
                durationMs = 850, source = "replay"))
        }
        assertEquals("action 850 ms", RunTimelineViewModel.timingLabel(ready(replay).steps.single().timing))

        val legacy = run("old record") {
            event(RunEvent.ModelReply(clock, 1, "", "phone_tap", "{}", null, null, null))
            event(RunEvent.ToolResult(clock, 1, "phone_tap", """{"ok":true}""", true, null))
        }
        assertEquals("Time not recorded", RunTimelineViewModel.timingLabel(ready(legacy).steps.single().timing))
        assertNull(ready(legacy).steps.single().timing.totalMs)
    }

    @Test fun activitiesMergeReadsAndKeepActionsSeparate() {
        val id = run("check the page and act") {
            event(RunEvent.ModelReply(clock, 1, "", "do_steps", "{}", 10, 1, null))
            repeat(3) { i ->
                event(RunEvent.Activity(clock, 1, "observe", "web_read_page", "example.com", "completed", listOf(i + 1), callId = "r$i"))
            }
            event(RunEvent.Activity(clock, 1, "act", "web_tap", "example.com", "done", callId = "a1"))
            event(RunEvent.Activity(clock, 1, "act", "web_tap", "example.com", "no_effect", callId = "a2"))
        }
        val rows = ready(id).steps.single().activities
        assertEquals(3, rows.size)
        assertEquals(3, rows[0].count)
        assertEquals(listOf(1, 2, 3), rows[0].obsIds)
        assertEquals(listOf("act", "act"), rows.drop(1).map { it.kind })
    }

    
    @Test fun mcpCallShowsTheConnectorName() {
        val id = run("check notes") {
            event(RunEvent.ModelReply(clock, 1, "", "mcp_demo__search", "{}", 10, 1, null))
            event(RunEvent.Activity(clock, 1, "observe", "web_read_page", "example.com", "completed", listOf(1), callId = "r1"))
            event(RunEvent.Activity(clock, 1, "act", "mcp_demo__search", null, "completed", callId = "m1", mcpConnector = "Team notes"))
        }
        val rows = ready(id).steps.single().activities
        assertEquals(2, rows.size)
        assertEquals("observe", rows[0].kind)
        assertEquals("mcp", rows[1].kind)
        assertEquals("Called Team notes via MCP", rows[1].label)
    }

    @Test fun showsVerifierAndGuardTags() {
        fun withGuard(vararg v: GuardVerdict) =
            JsonObject(mapOf("ok" to JsonPrimitive(true), "guard" to JsonArray(v.map { it.toJson() }))).toString()
        val warn = withGuard(GuardVerdict(GuardCode.NoProgress, Severity.Warn, buildJsonObject { put("same", 3) }))
        val stop = withGuard(GuardVerdict(GuardCode.TooManyFailures, Severity.Stop, buildJsonObject { put("code", "x"); put("n", 3) }))
        val reordered = """{"ok":true,"guard":[{"evidence":{"a":1},"severity":"warn","code":"too_many_failures"},{"severity":"warn","code":"brand_new"}]}"""
        val id = run("send a message") {
            event(RunEvent.ModelReply(clock, 1, "", "phone_scroll", "{}", null, null, null))
            event(RunEvent.ToolResult(clock, 1, "phone_scroll", warn, false, null))
            event(RunEvent.ModelReply(clock, 2, "", "phone_scroll", "{}", null, null, null))
            event(RunEvent.ToolResult(clock, 2, "phone_scroll", RunEvent.clip(stop + " ".repeat(RunEvent.MAX_FIELD)), false, null))
            event(RunEvent.ModelReply(clock, 4, "", "phone_tap", "{}", null, null, null))
            event(RunEvent.ToolResult(clock, 4, "phone_tap", reordered, null, null))
            event(RunEvent.ModelReply(clock, 5, "", "phone_tap", "{}", null, null, null))
            event(RunEvent.ToolResult(clock, 5, "phone_tap", """{"ok":false,"error":"some_new_code"}""", null, null))
            event(RunEvent.ModelReply(clock, 6, "", "memory_save", "{}", null, null, null))
            event(RunEvent.ToolResult(clock, 6, "memory_save", """{"ok":false,"error":"content_not_from_user","message":"m","recoverable":false,"counts_as_failure":false}""", null, null))
            event(RunEvent.ModelReply(clock, 7, "", "skill_save", "{}", null, null, null))
            event(RunEvent.ToolResult(clock, 7, "skill_save", """{"ok":false,"error":"sensitive","message":"m","recoverable":false}""", null, null))
            event(RunEvent.ModelReply(clock, 3, "ready", "finish", """{"answer":"x"}""", null, null, null))
            event(RunEvent.Verifier(clock, "fail", "{}"))
            event(RunEvent.ToolResult(clock, 3, "finish", """{"ok":false,"error":"verification_failed"}""", null, null))
            event(RunEvent.TaskEnded(clock, "failed", "stopped safely"))
        }
        val ui = ready(id)
        assertEquals(listOf(Tag("Guard warning: Screen isn’t changing", TagTone.Warn)), ui.steps[0].tags)
        assertEquals(listOf(Tag("Guard stopped: Actions keep failing", TagTone.Bad)), ui.steps[1].tags)
        assertEquals(listOf(Tag("Check failed", TagTone.Bad)), ui.steps.single { it.step == 3 }.tags)
        val four = ui.steps.single { it.step == 4 }
        assertEquals(listOf(Tag("Guard warning: Actions keep failing", TagTone.Warn), Tag("Guard warning", TagTone.Warn)), four.tags)
        assertEquals("Error", ui.steps.single { it.step == 5 }.result)
        val declined = ui.steps.single { it.step == 6 }
        assertEquals("Not written: not your own words", declined.result)
        assertFalse(declined.failed)
        assertTrue(ui.steps.single { it.step == 5 }.failed && !ui.steps[0].failed)
        assertEquals("Write to memory", declined.tool)
        assertEquals("Error", ui.steps.single { it.step == 7 }.result)
        assertFalse(ui.toString().contains("brand_new") || ui.toString().contains("some_new_code"))
        assertEquals("Check failed", ui.header.verdict)
        assertEquals("Not finished", ui.header.outcome)
    }

    @Test fun missingRunShowsExpired() {
        assertEquals(TimelineUi.Expired, RunTimelineViewModel(store, "20250101-000000-abcdef").load())
        assertEquals(TimelineUi.Expired, RunTimelineViewModel(store, "../../etc").load())
        val id = run("x") { event(RunEvent.TaskEnded(clock, "cancelled", "")) }
        tmp.root.resolve("files/runs/$id").deleteRecursively()
        assertEquals(TimelineUi.Expired, RunTimelineViewModel(store, id).load())
    }

    @Test fun maskedFieldsStayMasked() {
        val key = "sk-" + "a".repeat(30)
        val id = run("sign in $key") {
            val args = Redactor.args(Verb.TypeText, """{"ref":"@e2","text":"hunter2"}""", secretField = true)
            event(RunEvent.ModelReply(clock, 1, Redactor.text("I enter the password $key"), "phone_type_text", args, null, null, null))
            event(RunEvent.ToolResult(clock, 1, "phone_type_text", """{"ok":true,"secret":true}""", true, null))
        }
        val ui = ready(id)
        val all = ui.toString()
        assertFalse(all.contains("hunter2"))
        assertFalse(all.contains(key))
        assertEquals(Redactor.MASK, ui.steps.single().detail)
        assertTrue(ui.steps.single().said.contains(Redactor.MASK))
        assertTrue(ui.header.goal.contains(Redactor.MASK))
        assertEquals("Didn’t end", ui.header.outcome)
    }
    
    @Test fun tapStepsCarryTheElementName() {
        val id = run("add to the cart") {
            event(
                RunEvent.ActionTarget(
                    clock, 1, "phone_tap", """{"ref":"@e40"}""",
                    Selector("ViewGroup", "Add to cart", null, listOf(0, 0, 10, 10), 0),
                    Anchors("com.jingdong.app.mall", emptyList()),
                    Anchors("com.jingdong.app.mall", emptyList()),
                    true,
                ),
            )
        }
        val step = ready(id).steps.single()
        assertEquals("Add to cart", step.targetName)
    }

    
    @Test fun actionLabelPrefersNamesOverInternalRefs() {
        assertEquals("Tap · Add to cart", RunTimelineViewModel.actionLabel("Tap", "Add to cart", "@e40"))
        assertEquals("open App · Example Shop", RunTimelineViewModel.actionLabel("open App", null, "com.jingdong.app.mall", "Example Shop"))
        assertEquals("Tap", RunTimelineViewModel.actionLabel("Tap", null, "@e40"))
        assertEquals("type text · fleece pants", RunTimelineViewModel.actionLabel("type text", null, "fleece pants"))
        assertEquals("", RunTimelineViewModel.actionLabel(null, null, null))
    }

}
