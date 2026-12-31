package com.shlok.ezer.task

import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.RunOutcome
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.assembly.knownTools
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.skills.PersonalSkill
import com.shlok.ezer.core.engine.skills.SkillDrafter
import com.shlok.ezer.core.engine.skills.SkillStatus
import com.shlok.ezer.core.learn.replay.ROUTE_DISABLED_STATE
import com.shlok.ezer.core.learn.replay.Route
import com.shlok.ezer.core.learn.replay.RouteStore
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.settings.MemorySwitches
import com.shlok.ezer.strings.EnglishStrings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SedimentationWiringTest {
    @get:Rule val texts = EnglishStrings()

    private val catalog = GuideCatalog.loadBundled()
    private val tools = setOf("phone_launch_app", "phone_observe", "phone_tap", "phone_type_text", "hand_to_user", "finish")
    private val draftMd = "---\nname: send-chatapp-message\ndisplay: send a chat message\ndescription: send a chat message to a given contact\napps: [com.tencent.mm]\nsource: learned\n---\n" +
        "## Entry point\nuse `phone_launch_app` open.\n## Steps\n1. tap search\n## Common pitfalls\ngroup with the same name.\n## What counts as done (evidence)\nthe message appears in the chat.\n## When to stop and hand over to the user\nwhen sign-in is needed."

    
    private fun events(verdict: String = "pass", extra: List<RunEvent> = emptyList(), app: String = "com.tencent.mm"): List<RunEvent> {
        var t = 99L
        val ev = mutableListOf<RunEvent>(RunEvent.TaskStarted(1, "send a chat", "m"))
        listOf("phone_launch_app", "phone_tap", "phone_tap", "phone_type_text", "phone_tap", "phone_tap").forEachIndexed { i, tool ->
            ev += RunEvent.ModelReply(++t, i + 1, "", tool, "{}", null, null, null)
            val result = if (tool == "phone_launch_app") """{"ok":true,"opened":{"package":"$app"}}"""
                else """{"ok":true,"screen":{"currentApp":"$app"}}"""
            ev += RunEvent.ToolResult(++t, i + 1, tool, result, true, null)
            ev += RunEvent.Observed(++t, i + 1, "interface", place = Place.app(app))
        }
        ev += extra
        ev += RunEvent.Verifier(++t, verdict, """{"reason":"","checks":[]}""")
        ev += RunEvent.TaskEnded(++t, "succeeded", "ok")
        return ev
    }

    private fun learning(skills: MapSkills, learn: Boolean, model: TextModel = TextModel(draftMd), routes: RouteStore? = null) =
        RunLearning(MemorySwitches(learnSkills = learn), null, skills, GuideCatalog.withPersonal(catalog, skills), null, SkillDrafter(model), { "draft-1" }, routes = routes)

    private fun after(ev: List<RunEvent>, end: TaskState = TaskState.Succeeded("ok"), outcome: RunOutcome = RunOutcome.Done) = RunAftermath(
        "c1", "run-1", "message Max", end, emptyList(), emptyList(), emptyList(), tools, knownTools(), events = { ev }, outcome = outcome,
    )

    @Test fun draftOnlyWhenEnabledAndEligible() {
        val off = MapSkills()
        val offModel = TextModel(draftMd)
        runBlocking { learning(off, learn = false, model = offModel).learn(after(events())) }
        assertTrue(off.drafted.isEmpty() && offModel.requests.isEmpty())

        val unreviewed = MapSkills()
        runBlocking { learning(unreviewed, learn = true).learn(after(events(), end = TaskState.Succeeded("ok", verified = false, reviewed = false))) }
        assertEquals(listOf("draft-1"), unreviewed.drafted.toList())
        val doubtful = MapSkills()
        runBlocking { learning(doubtful, learn = true).learn(after(events(), end = TaskState.Succeeded("ok", verified = false, note = "x"))) }
        assertTrue(doubtful.drafted.isEmpty())

        for (o in listOf(RunOutcome.Partial, RunOutcome.NotPossible, RunOutcome.Unknown)) {
            val notDone = MapSkills()
            val model = TextModel(draftMd)
            runBlocking { learning(notDone, learn = true, model = model).learn(after(events(), outcome = o)) }
            assertTrue(o.wire, notDone.drafted.isEmpty() && model.requests.isEmpty())
        }

        val replayed = MapSkills()
        runBlocking { learning(replayed, learn = true).learn(after(events(extra = listOf(RunEvent.Replay(50, "r", 1, 3, true, ""))))) }
        assertTrue(replayed.drafted.isEmpty())

        val on = MapSkills()
        val notes = runBlocking { learning(on, learn = true).learn(after(events())) }
        assertEquals(listOf("draft-1"), on.drafted.toList())
        assertTrue(on.drafts.isEmpty())
        assertNotNull(on.get("send-chatapp-message"))
        assertEquals("Ezer learned a skill, now on trial: send a chat message to a given contact", notes.skillNotes.single().text)
        assertEquals("draft-1", notes.skillNotes.single().draftId)
    }

    @Test fun draftUpdatingPendingDraftReplacesIt() {
        val skills = MapSkills()
        skills.putPending("draft-0", PersonalSkill("send-chatapp-message", draftMd, SkillStatus.pending, "r0", null, 0, emptyList()))
        val updated = draftMd.replace("source: learned", "updates: send-chatapp-message\nsource: learned")
        val notes = runBlocking { learning(skills, learn = true, model = TextModel(updated)).learn(after(events())) }
        assertEquals(listOf("draft-0"), skills.drafted.toList())
        assertEquals("run-1", skills.get("send-chatapp-message")!!.learnedFrom)
        assertEquals("draft-0", notes.skillNotes.single().draftId)
    }

    @Test fun draftingRunsAfterResultNotification() = runTest {
        val order = mutableListOf<String>()
        RunLearning.launchAfter(this, notify = { order += "notify" }) { order += "learn" }
        assertEquals(listOf("notify"), order)
        runCurrent()
        assertEquals(listOf("notify", "learn"), order)
    }

    @Test fun usedSkillOutcomeRecordedAndSuspensionNoted() {
        val skill = PersonalSkill("chatapp-msg", draftMd.replace("send-chatapp-message", "chatapp-msg"), SkillStatus.active, "r0", null, 0, emptyList())
        val skills = MapSkills(skill)
        val used = listOf(RunEvent.SkillUsed(41, "chatapp-msg", "viewed"))
        val notes = runBlocking {
            learning(skills, learn = true).learn(after(events(verdict = "fail", extra = used), TaskState.Failed("Verification failed: the message was not sent", FailKind.GaveUp)))
        }
        assertEquals(SkillStatus.suspended, skills.get("chatapp-msg")!!.status)
        assertEquals(listOf("verifier_rejected"), skills.get("chatapp-msg")!!.outcomes)
        assertEquals("chatapp-msg", notes.skillNotes.single().suspended)
        val ok = MapSkills(skill)
        runBlocking { learning(ok, learn = true).learn(after(events(extra = used))) }
        assertEquals(listOf("verified"), ok.get("chatapp-msg")!!.outcomes)
        assertTrue(ok.drafted.isEmpty())
        val unreviewed = MapSkills(skill)
        runBlocking { learning(unreviewed, learn = true).learn(after(events(extra = used), TaskState.Succeeded("ok", verified = false, reviewed = false))) }
        assertEquals(listOf("verified"), unreviewed.get("chatapp-msg")!!.outcomes)
        val partial = MapSkills(skill)
        runBlocking { learning(partial, learn = true).learn(after(events(extra = used), outcome = RunOutcome.Partial)) }
        assertEquals(listOf("failed"), partial.get("chatapp-msg")!!.outcomes)
        val cancelled = MapSkills(skill)
        runBlocking { learning(cancelled, learn = false).learn(after(events(extra = used), TaskState.Cancelled)) }
        assertNull(cancelled.get("chatapp-msg")!!.outcomes.firstOrNull())
    }

    @Test fun skillsOnlyBrowsedTogetherAreNotBlamed() {
        val md = draftMd.replace("send-chatapp-message", "chatapp-msg")
        val keepOn = PersonalSkill("keep-screen-on", md.replace("chatapp-msg", "keep-screen-on"), SkillStatus.active, "r0", null, 0, emptyList())
        val drama = PersonalSkill("drama-coins", md.replace("chatapp-msg", "drama-coins"), SkillStatus.active, "r0", null, 0, emptyList())
        val browsed = listOf(RunEvent.SkillUsed(41, "keep-screen-on", "viewed"), RunEvent.SkillUsed(42, "drama-coins", "viewed"), RunEvent.SkillUsed(43, "keep-screen-on", "viewed"))
        val rejected = TaskState.Failed("Verification failed: did not work", FailKind.GaveUp)
        val both = MapSkills(keepOn, drama)
        repeat(2) {
            val notes = runBlocking { learning(both, learn = false).learn(after(events(verdict = "fail", extra = browsed), rejected)) }
            assertTrue(notes.skillNotes.isEmpty())
        }
        assertEquals(emptyList<String>(), both.get("keep-screen-on")!!.outcomes)
        assertEquals(emptyList<String>(), both.get("drama-coins")!!.outcomes)
        assertEquals(SkillStatus.active, both.get("keep-screen-on")!!.status)
        assertEquals(SkillStatus.active, both.get("drama-coins")!!.status)
        val skills = MapSkills(keepOn, drama)
        val once = listOf(RunEvent.SkillUsed(41, "keep-screen-on", "viewed"), RunEvent.SkillUsed(43, "keep-screen-on", "viewed"))
        val notes = runBlocking { learning(skills, learn = false).learn(after(events(verdict = "fail", extra = once), rejected)) }
        assertEquals(listOf("verifier_rejected"), skills.get("keep-screen-on")!!.outcomes)
        assertEquals(SkillStatus.suspended, skills.get("keep-screen-on")!!.status)
        assertEquals(emptyList<String>(), skills.get("drama-coins")!!.outcomes)
        assertTrue(notes.skillNotes.single().text.endsWith("keep-screen-on"))
    }

    @Test fun skillReadButNotFollowedIsNotBlamed() {
        val skill = PersonalSkill("chatapp-msg", draftMd.replace("send-chatapp-message", "chatapp-msg"), SkillStatus.active, "r0", null, 0, emptyList())
        val rejected = TaskState.Failed("Verification failed: did not work", FailKind.GaveUp)
        val elsewhere = MapSkills(skill)
        val browsedChat = listOf(RunEvent.SkillUsed(41, "chatapp-msg", "viewed"),
            RunEvent.Observed(50, 1, "only read the chat app screen", place = Place.app("com.tencent.mm")))
        runBlocking { learning(elsewhere, learn = false).learn(after(events(verdict = "fail", extra = browsedChat, app = "com.ss.android.ugc.aweme"), rejected)) }
        assertEquals(emptyList<String>(), elsewhere.get("chatapp-msg")!!.outcomes)
        val late = MapSkills(skill)
        runBlocking { learning(late, learn = false).learn(after(events(verdict = "fail", extra = listOf(RunEvent.SkillUsed(500, "chatapp-msg", "viewed"))), rejected)) }
        assertEquals(emptyList<String>(), late.get("chatapp-msg")!!.outcomes)
        assertEquals(SkillStatus.active, late.get("chatapp-msg")!!.status)
    }

    @Test fun skillReadButNotFollowedStillDrafts() {
        val skill = PersonalSkill("chatapp-msg", draftMd.replace("send-chatapp-message", "chatapp-msg"), SkillStatus.active, "r0", null, 0, emptyList())
        val skills = MapSkills(skill)
        runBlocking { learning(skills, learn = true).learn(after(events(extra = listOf(RunEvent.SkillUsed(41, "chatapp-msg", "viewed")), app = "com.ss.android.ugc.aweme"))) }
        assertEquals(emptyList<String>(), skills.get("chatapp-msg")!!.outcomes)
        assertEquals(listOf("draft-1"), skills.drafted.toList())
    }

    @Test fun outcomeGoesToTheSkillWhoseAppWasUsed() {
        val md = draftMd.replace("send-chatapp-message", "chatapp-msg")
        val chatapp = PersonalSkill("chatapp-msg", md, SkillStatus.active, "r0", null, 0, emptyList())
        val douyin = PersonalSkill("douyin-like", md.replace("chatapp-msg", "douyin-like").replace("com.tencent.mm", "com.ss.android.ugc.aweme"), SkillStatus.active, "r0", null, 0, emptyList())
        val skills = MapSkills(chatapp, douyin)
        val read = listOf(RunEvent.SkillUsed(41, "douyin-like", "viewed"), RunEvent.SkillUsed(42, "chatapp-msg", "viewed"))
        runBlocking { learning(skills, learn = true).learn(after(events(extra = read))) }
        assertEquals(listOf("verified"), skills.get("chatapp-msg")!!.outcomes)
        assertEquals(emptyList<String>(), skills.get("douyin-like")!!.outcomes)
    }

    @Test fun viewedTrialSkillPromotesOnDoneRun() {
        val skill = PersonalSkill("chatapp-msg", draftMd.replace("send-chatapp-message", "chatapp-msg"), SkillStatus.trial, "r0", null, 0, emptyList())
        val skills = MapSkills(skill)
        runBlocking { learning(skills, learn = true).learn(after(events(extra = listOf(RunEvent.SkillUsed(41, "chatapp-msg", "viewed"))))) }
        assertEquals(SkillStatus.active, skills.get("chatapp-msg")!!.status)
        assertEquals(listOf("verified"), skills.get("chatapp-msg")!!.outcomes)
        assertTrue(skills.drafted.isEmpty())
    }

    @Test fun oldInjectedRecordCountsAsUse() {
        val skill = PersonalSkill("chatapp-msg", draftMd.replace("send-chatapp-message", "chatapp-msg"), SkillStatus.active, "r0", null, 0, emptyList())
        val skills = MapSkills(skill)
        val rejected = TaskState.Failed("Verification failed: not sent", FailKind.GaveUp)
        val notes = runBlocking { learning(skills, learn = false).learn(after(events(verdict = "fail", extra = listOf(RunEvent.SkillUsed(40, "chatapp-msg", "injected"))), rejected)) }
        assertEquals(listOf("verifier_rejected"), skills.get("chatapp-msg")!!.outcomes)
        assertEquals(SkillStatus.suspended, skills.get("chatapp-msg")!!.status)
        assertEquals("chatapp-msg", notes.skillNotes.single().suspended)
    }

    
    private class SavedRoutes(vararg routes: Route) : RouteStore {
        private val saved = routes.associateBy { it.id }.toMutableMap()
        override fun all(): List<Route> = saved.values.toList()
        override fun put(route: Route) { saved[route.id] = route }
        override fun remove(id: String) { saved.remove(id) }
        override fun clear() = Unit
        override fun count() = saved.size
    }

    @Test fun disabledRouteIsNotNotedOnTheResultCard() {
        val route = Route("r1", "write in the memo{1}", 1, listOf("com.notes"), emptyMap(), emptyList(), disabled = true, lastUsedMs = 0, title = "write a memo")
        val stated = listOf(RunEvent.State(60, ROUTE_DISABLED_STATE, "r1"))
        val notes = runBlocking { learning(MapSkills(), learn = false, routes = SavedRoutes(route)).learn(after(events(extra = stated))) }
        assertTrue(notes.skillNotes.isEmpty())
    }

    /** It used to be replaced at once, and nobody saw it. */
    @Test fun aSkillTheUserHasOnlyChangesAfterTheirYes() {
        val skill = PersonalSkill("chatapp-msg", draftMd.replace("send-chatapp-message", "chatapp-msg"), SkillStatus.active, "r0", null, 0, emptyList())
        val better = skill.markdown.replace("1. tap search", "1. tap the magnifier")
        val used = RunEvent.SkillUsed(41, "chatapp-msg", "viewed")
        val slips = List(2) { RunEvent.ToolResult(60L + it, 3, "phone_tap", """{"ok":false,"error":"not_found"}""", null, null) }

        val followed = MapSkills(skill)
        val note = runBlocking { learning(followed, learn = true, model = TextModel(better)).learn(after(events(extra = listOf(used) + slips))) }.skillNotes.last()
        assertEquals(skill.markdown, followed.get("chatapp-msg")!!.markdown)
        assertEquals(better, followed.drafts.getValue(note.draftId!!).markdown)

        val smooth = MapSkills(skill)
        val model = TextModel(better)
        runBlocking { learning(smooth, learn = true, model = model).learn(after(events(extra = listOf(used)))) }
        assertTrue(smooth.drafted.isEmpty() && model.requests.isEmpty())

        val other = MapSkills(skill)
        runBlocking { learning(other, learn = true, model = TextModel(better.replace("source: learned", "updates: chatapp-msg\nsource: learned"))).learn(after(events())) }
        assertEquals(skill.markdown, other.get("chatapp-msg")!!.markdown)
        assertEquals("chatapp-msg", other.drafts.values.single().replacesDraftOf)
    }
}
