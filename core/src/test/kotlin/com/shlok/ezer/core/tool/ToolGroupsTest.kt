package com.shlok.ezer.core.tool

import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.cap.sandbox.FakeSandbox
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.context.SystemPrompt
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.web.FakeWebPort
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.sandbox.SandboxStatus
import com.shlok.ezer.core.testing.fakeModel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolGroupsTest {
    private var seq = 0
    private fun call(name: String, args: String = "{}") = Part.ToolCall("g${++seq}", name, args)
    private fun all() = toolDispatcher(FakeScreen(), web = FakeWebPort(), sandbox = FakeSandbox(), workspace = { "w" })
    private fun names(specs: List<ToolSpec>) = specs.map { it.name }

    
    private val chatOnly = listOf(
        "wait", "ask_user", "request_confirmation", "ask_for_list", "end_not_done",
        "phone_system_command", "phone_list_apps", "phone_launch_app", "phone_take_user_app", "phone_set_alarm", "phone_set_timer", "phone_show_alarms", "phone_add_calendar_event",
        "phone_calendar_bulk_insert", "web_navigate", "web_read_page", "run_command",
    )

    @Test fun chatOnlyGetsBaseAndEntries() {
        val d = all()
        assertEquals(chatOnly, names(d.offeredNow()))
        assertEquals(emptySet<String>(), d.expanded)
        val now = d.offeredNow().associateBy { it.name }
        val full = d.definitions().associateBy { it.name }
        for (e in listOf("phone_launch_app", "phone_list_apps", "phone_set_alarm", "phone_set_timer", "phone_show_alarms", "phone_add_calendar_event", "phone_calendar_bulk_insert", "web_navigate", "web_read_page", "run_command")) {
            assertEquals(Prompts.entry(e), now.getValue(e).description)
            assertEquals(full.getValue(e).parametersJsonSchema, now.getValue(e).parametersJsonSchema)
            assertTrue(e, now.getValue(e).description.length < full.getValue(e).description.length)
        }
        assertTrue(names(d.definitions()).containsAll(listOf("phone_tap", "web_tap", "read_file", "hand_to_user", "handle_obstacle", "view_past_screens")))
    }

    
    @Test fun offScreenToolsAreNamedWhileTheirGroupIsFolded() {
        val d = allCapabilitiesDispatcher()
        val now = d.offeredNow()
        val shown = names(now).toSet()
        val folded = (now.map { it.description } + d.promptSections(now)).joinToString("\n")
        val unnamed = d.definitions().map { it.name }
            .filter { it !in shown && d.offScreen(it) && !Regex("\\b$it\\b").containsMatchIn(folded) }
        assertEquals(emptyList<String>(), unnamed)
        assertTrue("phone_system_command" in shown)
        assertTrue(now.first { it.name == "run_command" }.description.contains("not the phone's own Android shell"))
    }

    @Test fun entryCallExpandsItsGroup() = runTest {
        val d = all()
        val r = d.execute(call("phone_launch_app", """{"package":"com.x"}""")).content
        assertTrue("phone" in r["moreTools"]!!.jsonPrimitive.content)
        assertEquals(setOf("phone"), d.expanded)
        val now = d.offeredNow()
        assertTrue(names(now).containsAll(listOf("phone_observe", "phone_tap", "hand_to_user", "handle_obstacle", "view_past_screens")))
        assertEquals(d.definitions().single { it.name == "phone_launch_app" }, now.single { it.name == "phone_launch_app" })
        assertFalse("web_tap" in names(now))
        assertEquals(Prompts.entry("web_navigate"), now.single { it.name == "web_navigate" }.description)
        assertNull(d.execute(call("phone_launch_app", """{"package":"com.x"}""")).content["moreTools"])
        assertEquals(setOf("phone"), d.used)
    }

    @Test fun readersAloneDoNotExpand() = runTest {
        val d = all()
        d.execute(call("phone_list_apps"))
        d.execute(call("phone_set_alarm", """{"hour":9,"minute":40}"""))
        d.execute(call("phone_set_timer", """{"seconds":600}"""))
        d.execute(call("phone_calendar_bulk_insert", """{"events":[{"title":"t","start":"2026-11-02T14:30"}]}"""))
        d.execute(call("web_read_page", """{"url":"https://example.com"}"""))
        assertEquals(emptySet<String>(), d.expanded)
        assertEquals(emptySet<String>(), d.used)
        assertEquals(chatOnly, names(d.offeredNow()))
    }

    @Test fun collapsedToolCalledFromMemoryRunsAndExpands() = runTest {
        val d = all()
        val r = d.execute(call("phone_observe")).content
        assertEquals("true", r["ok"]!!.jsonPrimitive.content)
        assertTrue(r["moreTools"] != null)
        assertEquals(setOf("phone"), d.expanded)
        val w = d.execute(call("web_tap", """{"bogus":1}""")).content
        assertEquals("false", w["ok"]!!.jsonPrimitive.content)
        assertTrue(w["moreTools"] != null)
        assertEquals(setOf("phone", "web"), d.expanded)
    }

    @Test fun orderIsFixedAndExpandingOnlyChangesFromItsGroup() = runTest {
        val d = all()
        val collapsed = d.offeredNow()
        d.execute(call("web_navigate", """{"url":"https://example.com"}"""))
        val web = d.offeredNow()
        d.execute(call("phone_launch_app", """{"package":"com.x"}"""))
        val both = d.offeredNow()
        d.execute(call("run_command", """{"command":"ls"}"""))
        val everything = d.offeredNow()
        val base = collapsed.takeWhile { it.name !in setOf("phone_system_command", "phone_list_apps", "phone_launch_app") }
        for (l in listOf(web, both, everything)) assertEquals(base, l.take(base.size))
        assertEquals(both, toolDispatcher(FakeScreen(), web = FakeWebPort(), sandbox = FakeSandbox(), workspace = { "w" }).also {
            it.expand("phone"); it.expand("web")
        }.offeredNow())
        val runCommandAt = both.indexOfFirst { it.name == "run_command" }
        assertEquals(both.take(runCommandAt), everything.take(runCommandAt))
        assertEquals(d.definitions().map { it.name }.toSet(), names(everything).toSet())
        assertEquals(everything, d.offeredNow(all = true))
        val i = names(everything)
        assertTrue(i.indexOf("end_not_done") < i.indexOf("hand_to_user") && i.indexOf("view_past_screens") < i.indexOf("phone_observe"))
    }

    @Test fun batchSpecGoesWithScreenGroups() {
        val d = all()
        val batch = ToolSpec("do_steps", "d", "{}")
        assertFalse("do_steps" in names(d.offeredNow(listOf(batch))))
        d.expand("sandbox")
        assertFalse("do_steps" in names(d.offeredNow(listOf(batch))))
        d.expand("web")
        val now = names(d.offeredNow(listOf(batch)))
        assertEquals(now.indexOf("handle_obstacle") + 1, now.indexOf("do_steps"))
        assertEquals("phone_system_command", now[now.indexOf("do_steps") + 1])
    }

    @Test fun preloadRules() {
        assertEquals(listOf("phone", "web"), all().preload("Look once more", listOf("web", "phone")))
        assertEquals(listOf("sandbox"), all().preload("Sum it up\nAttachment: /workspace/inbox/a.pdf (12 KB)", emptyList()))
        val page = com.shlok.ezer.core.engine.agent.talk.AttachedPage.compose(com.shlok.ezer.core.engine.agent.talk.AttachedPage.Page("https://shop.example.com/", "Shop"), "Pick one")
        assertEquals(listOf("web"), all().preload(page, emptyList()))
        val none = toolDispatcher(FakeScreen(), sandbox = FakeSandbox(SandboxStatus.Unsupported("x86")), workspace = { "w" })
        assertEquals(emptyList<String>(), none.preload("Attachment: /workspace/inbox/a.pdf", listOf("sandbox")))
        assertEquals(emptyList<String>(), toolDispatcher(FakeScreen()).preload("Look", listOf("web")))
        assertEquals(emptyList<String>(), all().preload("What is 1+1", emptyList()))
    }

    @Test fun loopPreloadsFromPreviousTurnAndRecordsUsedGroups() = runTest {
        val m = fakeModel("main") { call("phone_launch_app", "package" to "com.x"); answer("Done") }
        val loop = AgentLoop(m, all(), SystemPrompt.identity())
        loop.run("Open it and look")
        assertEquals(setOf("phone"), loop.usedGroups)
        val m2 = fakeModel("main") { answer("OK") }
        AgentLoop(m2, all(), SystemPrompt.identity()).run("Look once more", listOf(Turn("Open it and look", "Done", "succeeded", groups = loop.usedGroups.toList())))
        val first = m2.requests.first()
        assertTrue("phone_tap" in first.tools.map { it.name })
        assertFalse("web_tap" in first.tools.map { it.name })
        assertTrue(SystemPrompt.read("phone").lineSequence().first() in first.system)
    }

    @Test fun childAndScheduledRunsUseTheSameLayers() = runTest {
        val child = toolDispatcher(FakeScreen(), web = FakeWebPort(), sandbox = FakeSandbox(), workspace = { "w" },
            runSpec = RunSpec(RunId("c"), "Query", "t", provenance = RunProvenance(RunOrigin.Child, Attendance.Unattended),
                capabilities = setOf("web", "sandbox"), parallelChild = true))
        val start = names(child.offeredNow())
        assertEquals(listOf("web_navigate", "web_read_page"), start.filter { it.startsWith("web_") || it.startsWith("phone_") })
        assertTrue("run_command" in start)
        assertTrue(child.expanded.isEmpty())
        child.execute(call("web_navigate", """{"url":"https://example.com"}"""))
        assertEquals(setOf("web"), child.expanded)
        assertTrue("web_observe" in names(child.offeredNow()) && "web_tap" in names(child.offeredNow()))
        val scheduled = toolDispatcher(FakeScreen(), web = FakeWebPort(), runSpec = RunSpec(RunId("s"), "Query", "t",
            provenance = RunProvenance(RunOrigin.Trigger, Attendance.Unattended)))
        assertFalse("phone_observe" in names(scheduled.offeredNow()))
        scheduled.execute(call("phone_launch_app", """{"package":"com.x"}"""))
        val now = names(scheduled.offeredNow())
        assertTrue("phone_observe" in now && "handle_obstacle" in now && "hand_to_user" !in now)
    }
}
