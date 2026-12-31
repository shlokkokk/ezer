package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.progress.CompletionPlanBlock
import com.shlok.ezer.core.engine.agent.progress.TaskStages
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.knowledge.KnowledgeStore
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.testing.answerReply
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class TaskStagesTest {
    private val coffee = "I am meeting a friend for coffee at Riverside Plaza today. Search Google Maps for the exact address, open Yelp, find cafes within 1 km, note the name of the most popular one, then go to Instagram and summarize the top five posts to see which coffee people recommend there."
    private val amap = "com.google.android.apps.maps"
    private val dianping = "com.yelp.android"
    private val insta = "com.instagram.android"
    // Ordinary words in the coffee request can also be launcher app names.
    private val installed = listOf(amap to "Google Maps", dianping to "Yelp", insta to "Instagram",
        "example.search" to "Search", "example.notes" to "Notes")
    private fun stages(words: String) = TaskStages().apply { prepare(words, emptyList(), emptyList()) }

    @Test fun coffeeFollowsTaskToolsWithoutAnyProgressReports() = runTest {
        var pkg = "android"
        val screen = object : ScreenPort by FakeScreen() {
            override suspend fun openApp(packageName: String, cold: Boolean): ActionResult {
                pkg = packageName
                return ActionResult.Ok()
            }
            override suspend fun snapshot() = ScreenSnapshot("page", pkg, emptyList(), 1080, 2400)
            override suspend fun peek() = snapshot()
        }
        fun launch(p: String) = ModelReply(listOf(Part.ToolCall(p, "phone_launch_app", """{"package":"$p"}""")), StopReason.ToolUse, null)
        val model = FakeModel(launch(amap), launch(dianping), launch(insta), answerReply("Search finished"))
        val seen = mutableListOf<String>()
        lateinit var tracker: TaskStages
        tracker = TaskStages { seen += tracker.current!!.compact }
        val end = AgentLoop(model, toolDispatcher(screen), "base", stages = tracker, reviewFinalAnswer = false,
            installedApps = { installed }, knowledge = KnowledgeStore(KnowledgeStore.loadBundled())).run(coffee)
        assertTrue(end.toString(), end is TaskState.Succeeded)
        assertEquals(listOf("1/3 Maps", "2/3 Yelp", "3/3 Instagram"), seen)
        assertEquals(4, model.requests.size)
    }

    @Test fun incidentalAppNamesAreNotNavigationButGenuinelyNamedNotesStillCount() {
        fun first(words: String, apps: List<Pair<String, String>> = installed): String? =
            TaskStages().apply { prepare(words, apps, emptyList()) }.current?.compact
        assertEquals("1/3 Maps", first(coffee))
        assertEquals("1/3 Maps", first(coffee, installed.filter { it.second != "Notes" }))
        assertEquals("1/3 Maps", first(coffee, installed.filter { it.second != "Search" }))
        assertEquals("1/2 Notes", first("Open Notes and write an outline, then go to Instagram for research"))
        assertEquals("1/3 Maps", first("Google Maps Yelp Instagram"))
        assertNull(first("Find a store on Google Maps or Yelp, then go to Instagram for research"))
        assertNull(first("What is the difference between Google Maps, Yelp and Instagram"))
        assertNull(first("Compare the differences between Google Maps, Yelp and Instagram"))
    }

    @Test fun fallbackCanAdvanceAcrossKnownAppsEvenWhenTheModelNeverReportsAStage() = runTest {
        val tracker = stages("Find me a cafe good for meeting up")
        val model = FakeModel(answerReply("""[
            {"goal":"Confirm the address","label":"Locate","app":"Google Maps"},
            {"goal":"Pick a cafe","label":"Pick","app":"Yelp"},
            {"goal":"Read posts","label":"Guide","app":"Instagram"},
            {"goal":"Organize recommendations","label":"Summarize","app":"Instagram"}]"""))
        tracker.planIfNeeded("Find me a cafe good for meeting up", model)
        fun observe(pkg: String, ok: Boolean = true) = tracker.action(Verb.Observe, buildJsonObject {},
            ToolExecution(buildJsonObject { put("ok", ok) }, place = Place.app(pkg)))
        assertEquals("1/4 Locate", tracker.current?.compact)
        observe(amap)
        observe(insta)
        observe(dianping, ok = false)
        assertEquals("1/4 Locate", tracker.current?.compact)
        observe(dianping)
        assertEquals("2/4 Pick", tracker.current?.compact)
        observe(amap)
        observe(insta)
        repeat(3) { observe(insta) }
        assertEquals("3/4 Guide", tracker.current?.compact)
        tracker.reported(4)
        assertEquals("4/4 Summarize", tracker.current?.compact)
    }

    @Test fun onlyTaskOwnedEvidenceOfNextAppCanAdvanceAnExplicitPlan() {
        val tracker = stages(coffee)
        fun launch(p: String, failed: Boolean = false) = tracker.action(Verb.LaunchApp,
            buildJsonObject { put("package", p) }, ToolExecution(buildJsonObject { put("ok", !failed) }))
        fun observe(place: Place) = tracker.action(Verb.Observe, buildJsonObject {},
            ToolExecution(buildJsonObject { put("ok", true) }, place = place))
        launch(insta)
        launch(dianping, failed = true)
        launch("android")
        tracker.reported(2)
        observe(Place.site(dianping))
        assertEquals(1, tracker.current!!.number)
        observe(Place.app(dianping))
        launch(amap)
        assertEquals("2/3 Yelp", tracker.current!!.compact)
        launch(insta)
        assertEquals("3/3 Instagram", tracker.current!!.compact)
        assertEquals("1/3 Maps", stages(coffee).current!!.compact)
    }

    @Test fun usesNamedOrderAliasesAndTheLocalRailwayAction() {
        assertEquals("1/3 Uber", stages("First check rides on Uber, then look at hotels on Booking.com, and finally find guides on Instagram").current?.compact)
        assertEquals("1/2 Uber", stages("Get a ride on Uber, then book a hotel on Booking.com").current?.compact)
        assertEquals("1/2 Uber", stages("Uber → Booking.com").current?.compact)
        assertEquals("Uber", stages("Uber → Booking.com").current?.detail)
        assertEquals("1/2 Booking", stages("Booking.com → Uber").current?.compact)
        assertEquals("1/3 Maps", stages("Search cafes on Google Maps, Yelp, Instagram in that order").current?.compact)
        assertEquals("1/3 Uber", stages("Uber to get there, Booking.com for hotels, Instagram for guides").current?.compact)
        assertEquals("1/2 Uber", stages("Uber for refund rules, Booking.com for hotels").current?.compact)
        assertNull(stages("Which is better, Google Maps, Yelp or Instagram?").current)
        assertNull(stages("You can use Booking.com or Instagram to find guides").current)
        assertNull(stages("Before opening Booking.com, find guides on Instagram first").current)
        assertNull(stages("What is the difference between Booking.com and Instagram").current)
        val tracker = TaskStages()
        tracker.prepare("Write an outline in LiteNotes, then open MonthCal to pick a date", listOf("example.notes" to "LiteNotes", "example.cal" to "MonthCal"), emptyList())
        assertEquals("1/2 LiteNotes", tracker.current?.compact)
    }

    @Test fun ambiguousTaskUsesOneToolFreePlanAndCanChangeOutcomeWithinOneApp() = runTest {
        fun wait(step: Int, say: String) = ModelReply(listOf(Part.Text(say), Part.ToolCall("c$step", "wait", """{"seconds":0.1}""")), StopReason.ToolUse, null)
        val model = FakeModel(wait(1, "Start"), answerReply("""[{"label":"Tickets","goal":"Check train availability"},{"label":"Compare","goal":"Compare fares"}]"""),
            wait(2, """<task_progress>{"stage":2}</task_progress>Start comparing prices"""), answerReply("Organized"))
        val seen = mutableListOf<String>()
        lateinit var tracker: TaskStages
        tracker = TaskStages { seen += tracker.current!!.compact }
        val end = AgentLoop(model, toolDispatcher(FakeScreen()), "base", stages = tracker, reviewFinalAnswer = false).run("Plan my weekend trip")
        assertTrue(end.toString(), end is TaskState.Succeeded)
        assertEquals(listOf("1/2 Tickets", "2/2 Compare"), seen)
        assertEquals(emptyList<String>(), model.offeredTools[1])
        assertTrue(model.requests[2].last().parts.filterIsInstance<Part.Text>().any { "Compare fares" in it.text })
        assertTrue(CompletionPlanBlock.extract("""<task_progress>{"stage":2}</task_progress>""").updates.isEmpty())
    }

    @Test fun missingOrMalformedPlansNeverInventTotalsAndUnknownLabelsStayOffChip() = runTest {
        for (raw in listOf("bad", "[]", """[{"label":"Check tickets"}]""")) {
            val tracker = stages("Look it up")
            val model = FakeModel(answerReply(raw))
            repeat(2) { tracker.planIfNeeded("Look it up", model) }
            assertNull(tracker.current)
            assertEquals(1, model.requests.size)
        }
        val tracker = stages("Look it up")
        tracker.planIfNeeded("Look it up", FakeModel(answerReply("""[{"goal":"First segment","label":"Mr. Chen"},{"goal":"Second segment","label":"Check"}]""")))
        assertEquals("1/2", tracker.current!!.compact)
        for (n in listOf(0, 3, 1)) tracker.reported(n)
        assertEquals(1, tracker.current!!.number)
        tracker.reported(2)
        tracker.reported(1)
        assertEquals(2, tracker.current!!.number)
    }
}
