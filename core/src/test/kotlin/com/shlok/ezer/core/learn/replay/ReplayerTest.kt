package com.shlok.ezer.core.learn.replay

import com.shlok.ezer.core.engine.replay.ReplayOutcome
import com.shlok.ezer.core.engine.replay.RouteChoice

import com.shlok.ezer.core.engine.replay.Replayer
import com.shlok.ezer.core.engine.action.ActionExecutor
import com.shlok.ezer.core.engine.action.ActionRecorder
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.knowledge.Link
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.engine.safety.guard.OperationGuards
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.safety.gate.TargetAppRestoreFailed
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.Verification
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.execute
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun ui(ref: String, role: String, name: String, b: List<Int>, rid: String? = null, clickable: Boolean = true, editable: Boolean = false) =
    UiElement(ref, role, name, (b[0] + b[2]) / 2, (b[1] + b[3]) / 2, b, rid, clickable, editable, false)

internal class PagedScreen(pages: Map<String, List<UiElement>>, start: String = "launcher") : ScreenPort by FakeScreen() {
    val pages = pages.toMutableMap()
    var page = start
    var pkg: String? = null
    val typed = mutableListOf<String>()
    val taps = mutableListOf<String>()
    
    val links = mutableMapOf<Pair<String, String>, String>()
    val log = mutableListOf<String>()
    var failReads = false
    var protectedPage: String? = null
    private var n = 0
    private fun snap() = ScreenSnapshot("s${++n}", pkg, pages[page].orEmpty(), 1000, 1000, protected = page == protectedPage)
    override suspend fun snapshot(): ScreenSnapshot { log += "read"; if (failReads) error("unreadable"); return snap() }
    override suspend fun peek() = ScreenSnapshot("peek", pkg, pages[page].orEmpty(), 1000, 1000)
    override suspend fun openApp(packageName: String, cold: Boolean): ActionResult { pkg = packageName; page = "home"; return ActionResult.Ok() }
    override suspend fun tapRef(ref: String, snapshotId: String): ActionResult {
        val e = pages[page].orEmpty().first { it.ref == ref }
        taps += e.name
        val to = links[page to e.name] ?: return ActionResult.Ok(changed = false)
        page = to
        return ActionResult.Ok(changed = true)
    }
    override suspend fun typeText(ref: String?, snapshotId: String?, text: String): ActionResult {
        typed += text
        return ActionResult.Ok(verification = Verification.MATCH)
    }
}

internal class Events : RunSink {
    val all = mutableListOf<RunEvent>()
    override fun event(e: RunEvent) { all += e }
    override fun media(mediaId: Int, png: ByteArray) {}
}

internal object Notes {
    val home = listOf(
        ui("@e1", "text", "Notes", listOf(0, 0, 999, 60), clickable = false),
        ui("@e2", "button", "New", listOf(800, 900, 999, 999), rid = "n:id/new"),
        ui("@e3", "text", "All notes", listOf(0, 60, 999, 120), clickable = false),
    )
    val editor = listOf(
        ui("@e1", "text", "New note", listOf(0, 0, 700, 60), clickable = false),
        ui("@e2", "button", "Done", listOf(800, 0, 999, 60)),
        ui("@e3", "edit", "", listOf(0, 100, 999, 900), rid = "n:id/body", editable = true),
    )
    val homeA = Anchors("com.notes", listOf("Notes", "All notes"))
    val editorA = Anchors("com.notes", listOf("New note", "Done"))
    val steps = listOf(
        RouteStep("phone_launch_app", """{"package":"com.notes"}""", null, Anchors(null, emptyList()), homeA),
        RouteStep("phone_tap", "{}", Selector("button", "New", "n:id/new", listOf(800, 900, 999, 999), 0, true), homeA, editorA),
        RouteStep("phone_type_text", """{"text":"{1}"}""", Selector("edit", "", "n:id/body", listOf(0, 100, 999, 900), 0, true), editorA, Anchors("com.notes", emptyList())),
    )
    fun route(steps: List<RouteStep> = this.steps) = Route("r1", "Write in Notes: {1}", 1, listOf("com.notes"), emptyMap(), steps, lastUsedMs = 0)
    fun screen() = PagedScreen(mapOf("home" to home, "editor" to editor)).apply { links["home" to "New"] = "editor" }
}

internal fun replayerOn(d: ToolDispatcher, sink: RunSink, gate: suspend () -> Unit = {}) =
    Replayer(d, ActionExecutor(d, OperationGuards(), ConfirmationGate(), gate, ActionRecorder(sink)), gate = gate, sink = sink)

class ReplayerTest {
    private fun replayer(s: ScreenPort, sink: RunSink = Events(), gate: suspend () -> Unit = {}) = toolDispatcher(s).also { it.captureTargets = true }.let { d ->
        replayerOn(d, sink, gate)
    }

    @Test fun completesWhenAllAnchorsMatch() = runTest {
        val s = Notes.screen(); val sink = Events()
        val out = replayer(s, sink).run(RouteChoice(Notes.route(), listOf("the weather is nice today")))
        assertEquals(ReplayOutcome.Completed(3), out)
        assertEquals(listOf("the weather is nice today"), s.typed)
        assertEquals(listOf("New"), s.taps)
        val replays = sink.all.filterIsInstance<RunEvent.Replay>()
        assertEquals(3, replays.size); assertTrue(replays.all { it.matched })
        val targets = sink.all.filterIsInstance<RunEvent.ActionTarget>()
        assertEquals(3, targets.size)
        assertTrue(targets.all { t -> sink.all.filterIsInstance<RunEvent.ToolResult>().any { it.callId == t.callId && it.source == "replay" } })
    }

    @Test fun divergesOnMissingAnchor() = runTest {
        val s = Notes.screen()
        s.pages["home"] = listOf(Notes.home[1], ui("@e4", "text", "Sign in", listOf(0, 0, 999, 60), clickable = false))
        val out = replayer(s).run(RouteChoice(Notes.route(), listOf("x weather"))) as ReplayOutcome.Diverged
        assertEquals(1, out.done)
        assertFalse(out.executed)
        assertFalse(out.blocked)
        assertTrue(s.taps.isEmpty()); assertTrue(s.typed.isEmpty())
    }

    @Test fun stopsWhenTargetNotUnique() = runTest {
        val s = Notes.screen()
        s.pages["home"] = Notes.home + ui("@e9", "button", "New", listOf(820, 880, 999, 980), rid = "n:id/new")
        val out = replayer(s).run(RouteChoice(Notes.route(), listOf("the weather is nice today")))
        assertTrue(out is ReplayOutcome.Diverged); assertEquals(1, out.done)
        assertTrue(s.taps.isEmpty())
    }

    @Test fun stopsBeforeIrreversible() = runTest {
        val s = Notes.screen()
        s.pages["home"] = Notes.home + ui("@e5", "button", "Place order", listOf(0, 900, 300, 999), rid = "n:id/send")
        val steps = Notes.steps.take(1) + RouteStep("phone_tap", "{}", Selector("button", "Place order", "n:id/send", listOf(0, 900, 300, 999), 0, true), Notes.homeA, Notes.editorA)
        val out = replayer(s).run(RouteChoice(Notes.route(steps), listOf("x")))
        assertEquals(ReplayOutcome.StoppedForConfirmation(1), out)
        assertTrue(s.taps.isEmpty())
    }

    @Test fun typedTextOnlyFromRouteOrGoal() = runTest {
        val s = Notes.screen()
        val steps = Notes.steps + RouteStep("phone_type_text", """{"text":"Fixed word"}""", Notes.steps[2].target, Anchors("com.notes", listOf("New note")), Anchors("com.notes", emptyList()))
        val out = replayer(s).run(RouteChoice(Notes.route(steps), listOf("Go hiking on the weekend")))
        assertEquals(ReplayOutcome.Completed(4), out)
        assertEquals(listOf("Go hiking on the weekend", "Fixed word"), s.typed)
    }

    @Test fun slotNamedTargetResolvedFromNewGoal() = runTest {
        val s = Notes.screen()
        s.pages["home"] = Notes.home + ui("@e6", "button", "shopping", listOf(0, 200, 999, 260), rid = "n:id/folder") +
            ui("@e7", "button", "Work", listOf(0, 260, 999, 320), rid = "n:id/folder")
        s.links["home" to "Work"] = "editor"
        val steps = Notes.steps.take(1) + RouteStep("phone_tap", "{}", Selector("button", "{1}", "n:id/folder", listOf(0, 200, 999, 260), 0, true), Notes.homeA, Notes.editorA)
        val route = Route("r2", "Open the {1} folder", 1, listOf("com.notes"), emptyMap(), steps, lastUsedMs = 0)
        assertEquals(ReplayOutcome.Completed(2), replayer(s).run(RouteChoice(route, listOf("Work"))))
        assertEquals(listOf("Work"), s.taps)
    }

    @Test fun divergesWhenActionHasNoEffect() = runTest {
        val s = Notes.screen()
        s.links.clear()
        val out = replayer(s).run(RouteChoice(Notes.route(), listOf("x")))
        assertTrue(out is ReplayOutcome.Diverged); assertEquals(1, out.done)
        assertTrue((out as ReplayOutcome.Diverged).executed)
        assertFalse(out.blocked)
        assertEquals(listOf("New"), s.taps)
    }

    @Test fun placeholderInAnyStringArgIsFilledOrRefused() = runTest {
        val s = Notes.screen()
        val bad = listOf(RouteStep("phone_launch_app", """{"package":"{2}"}""", null, Anchors(null, emptyList()), Notes.homeA))
        val out = replayer(s).run(RouteChoice(Notes.route(bad), listOf("x")))
        assertTrue(out is ReplayOutcome.Diverged); assertEquals(null, s.pkg)
        val ok = listOf(RouteStep("phone_launch_app", """{"package":"{1}"}""", null, Anchors(null, emptyList()), Notes.homeA))
        assertEquals(ReplayOutcome.Completed(1), replayer(s).run(RouteChoice(Notes.route(ok), listOf("com.notes"))))
        assertEquals("com.notes", s.pkg)
        val nested = listOf(RouteStep("phone_swipe", """{"startX":{"v":"{1}"}}""", null, Anchors(null, emptyList()), Notes.homeA))
        assertTrue(replayer(s).run(RouteChoice(Notes.route(nested), listOf("1"))) is ReplayOutcome.Diverged)
    }

    @Test fun gateBeforeReadAndProtectedPageSeenHidden() = runTest {
        val s = Notes.screen()
        val out = replayer(s, gate = { s.log += "gate" }).run(RouteChoice(Notes.route(), listOf("the weather is nice today")))
        assertEquals(ReplayOutcome.Completed(3), out)
        assertEquals("gate", s.log.first())
        assertEquals(3, s.log.windowed(2).count { it == listOf("gate", "read") })

        val p = Notes.screen().apply { protectedPage = "home" }
        val hidden = replayer(p).run(RouteChoice(Notes.route(), listOf("x"))) as ReplayOutcome.Diverged
        assertEquals("a protected page", hidden.seen)
    }

    @Test fun stableRefsTranslatedToPortRefs() = runTest {
        val s = Notes.screen().apply {
            pages["launcher"] = listOf(ui("@e1", "text", "Home screen", listOf(0, 0, 999, 60), clickable = false), ui("@e2", "button", "Camera", listOf(0, 100, 200, 200)))
        }
        val sink = Events()
        val d = toolDispatcher(s, stableRefs = true).also { it.captureTargets = true }
        d.execute(com.shlok.ezer.core.model.Part.ToolCall("o", "phone_observe", "{}"))
        val out = replayerOn(d, sink)
            .run(RouteChoice(Notes.route(), listOf("the weather is nice today")))
        assertEquals(ReplayOutcome.Completed(3), out)
        assertEquals(listOf("New"), s.taps)
        assertEquals(listOf("the weather is nice today"), s.typed)
        val tap = sink.all.filterIsInstance<RunEvent.ToolResult>().single { it.tool == "phone_tap" && it.source == "replay" }
        assertTrue(tap.resultJson, "\"portRef\":\"@e2\"" in tap.resultJson)
    }

    private fun linkRoute() = Notes.route(listOf(
        RouteStep("phone_open_link", """{"uri":"notes://new","package":"com.notes"}""", null, Anchors(null, emptyList()), Notes.editorA),
    ))

    private class LinkScreen(val result: ActionResult) : ScreenPort by Notes.screen() {
        var opened = 0
        override suspend fun openLink(action: String?, uri: String?, packageName: String?): ActionResult { opened++; return result }
    }

    @Test fun linkNoLongerAllowedStopsBeforeOpening() = runTest {
        val s = LinkScreen(ActionResult.Ok(changed = true))
        val d = toolDispatcher(s, deepLinks = true).also { it.captureTargets = true }
        val out = replayerOn(d, Events()).run(RouteChoice(linkRoute(), emptyList()))
        assertTrue(out is ReplayOutcome.Diverged)
        assertFalse((out as ReplayOutcome.Diverged).executed)
        assertEquals(0, s.opened)
    }

    @Test fun lockCycleDuringWaitDivergesBeforeAnyStep() = runTest {
        val s = Notes.screen()
        val out = replayer(s, gate = { throw com.shlok.ezer.core.safety.gate.ScreenRecoveryRequired() })
            .run(RouteChoice(Notes.route(), listOf("x")))
        assertTrue(out is ReplayOutcome.Diverged)
        assertEquals(0, (out as ReplayOutcome.Diverged).done)
        assertFalse(out.executed)
        assertTrue(s.taps.isEmpty()); assertTrue(s.typed.isEmpty())
    }

    @Test fun targetRestoreFailureReturnsToModelBeforeAnyStep() = runTest {
        val s = Notes.screen()
        val message = "Could not reopen com.notes."
        val out = replayer(s, gate = { throw TargetAppRestoreFailed("com.notes", message) })
            .run(RouteChoice(Notes.route(), listOf("x"))) as ReplayOutcome.Diverged
        assertEquals(0, out.done)
        assertFalse(out.executed)
        assertEquals("target_app_restore_failed", out.error)
        assertEquals(message, out.seen)
        assertTrue(s.taps.isEmpty())
    }

    @Test fun preExecutionRejectionIsNotExecuted() = runTest {
        val s = LinkScreen(ActionResult.Failed("app_in_use_by_other_task"))
        val d = toolDispatcher(s, deepLinks = true).also { it.captureTargets = true; it.allowLinks(listOf(Link("New note", "notes://new", "com.notes"))) }
        val out = replayerOn(d, Events()).run(RouteChoice(linkRoute(), emptyList()))
        out as ReplayOutcome.Diverged
        assertFalse(out.executed)
        assertEquals("app_in_use_by_other_task", out.error)
        assertEquals(1, s.opened)
    }

    @Test fun environmentalRejectionsAreBlockedNotMisses() = runTest {
        for ((code, blocked) in listOf("app_in_use_by_user" to true, "app_wait_timed_out" to true, "skipped_for_new_message" to true, "app_not_found" to false)) {
            val s = Notes.screen()
            val busy = object : ScreenPort by s {
                override suspend fun openApp(packageName: String, cold: Boolean): ActionResult = ActionResult.Failed(code)
            }
            val out = replayer(busy).run(RouteChoice(Notes.route(), listOf("the weather is nice today"))) as ReplayOutcome.Diverged
            assertEquals(code, 0, out.done)
            assertFalse(code, out.executed)
            assertEquals(code, blocked, out.blocked)
            assertTrue(s.taps.isEmpty())
        }
    }

    @Test fun manualTakeoverIsBlockedNotACrash() = kotlinx.coroutines.runBlocking {
        val s = Notes.screen().apply { page = "home"; pkg = "com.notes" }
        val control = com.shlok.ezer.core.engine.run.ManualControl()
        var reads = 0
        val taken = object : ScreenPort by s {
            override suspend fun snapshot(): ScreenSnapshot = s.snapshot().also {
                if (++reads == 1) {
                    kotlin.concurrent.thread { kotlinx.coroutines.runBlocking { control.begin(); control.end() } }
                    while (control.state.value == com.shlok.ezer.core.engine.run.ManualControl.State.Automatic) Thread.sleep(5)
                }
            }
        }
        val d = toolDispatcher(taken).also { it.captureTargets = true; it.manualControl = control }
        val out = replayerOn(d, Events()).run(RouteChoice(Notes.route(listOf(Notes.steps[1])), emptyList())) as ReplayOutcome.Diverged
        assertEquals(0, out.done)
        assertEquals(com.shlok.ezer.core.engine.run.ManualControl.CHANGED, out.error)
        assertTrue(out.blocked)
        assertTrue(s.taps.isEmpty())
    }

    @Test fun changingPageIsReadAgainAfterSettling() = runTest {
        val s = Notes.screen()
        var stable = false
        val loading = object : ScreenPort by s {
            override suspend fun snapshot(): ScreenSnapshot = s.snapshot().let {
                if (!stable && s.page == "home") it.copy(elements = it.elements.take(1), changedDuringRead = true) else it
            }
            override suspend fun waitStable(timeoutMs: Long): Boolean { stable = true; return true }
        }
        val out = replayer(loading).run(RouteChoice(Notes.route(), listOf("the weather is nice today")))
        assertEquals(ReplayOutcome.Completed(3), out)
        assertTrue(stable)
        assertEquals(listOf("New"), s.taps)
    }

    @Test fun pageStillLoadingBeforeActionIsBlocked() = runTest {
        val s = Notes.screen()
        s.pages["home"] = listOf(Notes.home[1], ui("@e4", "text", "Sign in", listOf(0, 0, 999, 60), clickable = false))
        val loading = object : ScreenPort by s {
            override suspend fun snapshot() = s.snapshot().copy(changedDuringRead = true)
        }
        val out = replayer(loading).run(RouteChoice(Notes.route(), listOf("x weather"))) as ReplayOutcome.Diverged
        assertEquals(1, out.done)
        assertFalse(out.executed)
        assertTrue(out.blocked)
        assertTrue(s.taps.isEmpty()); assertTrue(s.typed.isEmpty())
    }
}
