package com.shlok.ezer.core.engine.replay

import com.shlok.ezer.core.action.ActionExecutor
import com.shlok.ezer.core.action.ActionRecorder
import com.shlok.ezer.core.assembly.toolDispatcher
import com.shlok.ezer.core.run.record.Redactor
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.safety.guard.OperationGuards
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplaySafetyTest {
    private val emptyTools = ToolIndex(emptyList())

    @Test
    fun routeRecorderRejectsFailedIntervenedAndPaymentRuns() {
        val failed = listOf(RunEvent.TaskEnded(10L, "failed", "err"))
        assertNull(RouteRecorder.record("Open app", failed, 100L, emptyTools))

        val withTakeover = listOf(
            RunEvent.Takeover(5L, "user", "done", 100L, 1),
            RunEvent.TaskEnded(10L, "succeeded", "ok"),
        )
        assertNull(RouteRecorder.record("Open app", withTakeover, 100L, emptyTools))

        val withPayment = listOf(
            RunEvent.Barrier(5L, "payment"),
            RunEvent.TaskEnded(10L, "succeeded", "ok"),
        )
        assertNull(RouteRecorder.record("Buy item", withPayment, 100L, emptyTools))

        val withConfirmation = listOf(
            RunEvent.Confirmation(5L, "send", "user", "hi", null, "approved"),
            RunEvent.TaskEnded(10L, "succeeded", "ok"),
        )
        assertNull(RouteRecorder.record("Send message", withConfirmation, 100L, emptyTools))

        val withWaitingState = listOf(
            RunEvent.State(5L, "waiting_input", "need pin"),
            RunEvent.TaskEnded(10L, "succeeded", "ok"),
        )
        assertNull(RouteRecorder.record("Open app", withWaitingState, 100L, emptyTools))

        val withProtectedResult = listOf(
            RunEvent.ToolResult(5L, 1, "tap", """{"ok":true,"protected":true}""", true, null),
            RunEvent.TaskEnded(10L, "succeeded", "ok"),
        )
        assertNull(RouteRecorder.record("Open bank", withProtectedResult, 100L, emptyTools))
    }

    @Test
    fun routeAnchorsRejectVolatileNumbersAndCurrency() {
        assertTrue(RouteAnchors.stable("Settings"))
        assertFalse(RouteAnchors.stable("Total $12"))
        assertFalse(RouteAnchors.stable("100%"))
        assertFalse(RouteAnchors.stable("   "))
        assertFalse(RouteAnchors.stable("a".repeat(25)))
    }

    @Test
    fun routeSlotsRejectsAmbiguousAndOversizedInputs() {
        val route = Route(
            id = "r1",
            template = "Send {1} to {2}",
            slots = 2,
            packages = emptyList(),
            appVersions = emptyMap(),
            steps = emptyList(),
            lastUsedMs = 1L,
        )
        assertEquals(listOf("hello", "world"), RouteSlots.extract(route, "Send hello to world"))
        assertNull(RouteSlots.extract(route, "Send a to b to c"))
        assertNull(RouteSlots.extract(route.copy(template = "{1}{2}"), "ab"))
        assertNull(RouteSlots.extract(route, "a".repeat(8_001)))
    }

    @Test
    fun selectorMarksUniqueOnlyWhenSingleNamedOrIdentifiedElement() {
        val el1 = UiElement("r1", "button", "Save", 10, 10, listOf(0, 0, 20, 20), "id/save", true, false, false)
        val el2 = UiElement("r2", "button", "Save", 50, 10, listOf(40, 0, 60, 20), "id/save", true, false, false)
        val dupSnap = ScreenSnapshot("s1", "com.example.app", listOf(el1, el2), 100, 100)
        assertFalse(RouteAnchors.selector(dupSnap, el1).uniqueAtRecord)

        val uniqueSnap = ScreenSnapshot("s2", "com.example.app", listOf(el1), 100, 100)
        assertTrue(RouteAnchors.selector(uniqueSnap, el1).uniqueAtRecord)
    }

    @Test
    fun routeStoreReplacingPreservesHistoryAndCounters() {
        val step = RouteStep("tap", "{}", null, Anchors("com.a", listOf("Home")), Anchors("com.a", listOf("Next")))
        val old = Route(
            id = "old",
            template = "Open settings",
            slots = 0,
            packages = listOf("com.a"),
            appVersions = emptyMap(),
            steps = listOf(step),
            successes = 5,
            consecutiveMisses = 2,
            missStep = 0,
            disabled = true,
            lastUsedMs = 10L,
            title = "Settings Route",
        )
        val fresh = old.copy(id = "new", successes = 1, consecutiveMisses = 0, missStep = null, disabled = false, title = null)
        val merged = replacing(fresh, listOf(old))
        assertEquals(5, merged.successes)
        assertEquals("Settings Route", merged.title)
        assertEquals(2, merged.consecutiveMisses)
        assertTrue(merged.disabled)
        assertFalse(merged.restored().disabled)
    }

    @Test
    fun effectiveWriteChecksOkAndChangeOrOpen() {
        assertFalse(effectiveWrite(Verb.Tap, buildJsonObject { put("ok", false); put("changed", true) }))
        assertTrue(effectiveWrite(Verb.Tap, buildJsonObject { put("ok", true); put("changed", true) }))
        assertTrue(effectiveWrite(Verb.Tap, buildJsonObject { put("ok", true); put("verification", "match") }))
        assertFalse(effectiveWrite(Verb.Tap, buildJsonObject { put("ok", true); put("changed", false) }))
        assertTrue(effectiveWrite(Verb.LaunchApp, buildJsonObject { put("ok", true) }))
        assertFalse(effectiveWrite(Verb.LaunchApp, buildJsonObject { put("ok", true); put("changed", false) }))
    }

    @Test
    fun redactorMaskConstantIsStable() {
        assertNotNull(Redactor.MASK)
        assertTrue(Redactor.MASK.isNotEmpty())
    }

    @Test
    fun replayerSettlesChangingScreenAndDivergesIfStillChanging() = runBlocking {
        val btn = UiElement("@e1", "button", "Save", 50, 50, listOf(0, 0, 100, 100), "id/save", true, false, false)
        val afterEl = UiElement("e2", "text", "Saved", 50, 50, listOf(0, 0, 100, 100), "id/done", false, false, false)
        val step = RouteStep(
            tool = "phone_tap",
            argsJson = "{}",
            target = Selector("button", "Save", "id/save", listOf(0, 0, 100, 100), 0, true),
            before = Anchors("com.example.app", listOf("Save")),
            after = Anchors("com.example.app", listOf("Saved")),
        )
        val route = Route("r-settle", "Tap save", 0, listOf("com.example.app"), emptyMap(), listOf(step), lastUsedMs = 1L)

        class ChangingScreen(private val settleOnRetry: Boolean) : ScreenPort {
            var reads = 0
            var taps = 0
            override suspend fun snapshot(): ScreenSnapshot {
                val n = ++reads
                val changing = n == 1 || !settleOnRetry
                val els = if (taps > 0) listOf(afterEl) else listOf(btn)
                return ScreenSnapshot("s$n", "com.example.app", els, 100, 100, changedDuringRead = changing)
            }
            override suspend fun screenshotPng(): ByteArray? = null
            override suspend fun tapRef(ref: String, snapshotId: String): ActionResult { taps++; return ActionResult.Ok() }
            override suspend fun tapXY(x: Int, y: Int): ActionResult { taps++; return ActionResult.Ok() }
            override suspend fun typeText(ref: String?, snapshotId: String?, text: String): ActionResult = ActionResult.Ok()
            override suspend fun clearText(ref: String?, snapshotId: String?): ActionResult = ActionResult.Ok()
            override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean): ActionResult = ActionResult.Ok()
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): ActionResult = ActionResult.Ok()
            override suspend fun back(): ActionResult = ActionResult.Ok()
            override suspend fun pressKey(keyCode: Int): ActionResult = ActionResult.Ok()
            override suspend fun openApp(packageName: String, cold: Boolean): ActionResult = ActionResult.Ok()
            override suspend fun waitStable(timeoutMs: Long): Boolean = true
            override suspend fun listApps(): List<Pair<String, String>> = emptyList()
        }

        val sink = object : RunSink { override fun event(event: RunEvent) {} }

        val settling = ChangingScreen(settleOnRetry = true)
        val settlingTools = toolDispatcher(settling)
        val settlingExec = ActionExecutor(settlingTools, OperationGuards(), null, {}, ActionRecorder(sink) { "1" })
        val okOutcome = Replayer(settlingTools, settlingExec, {}, sink, clock = { 1L }).run(RouteChoice(route, emptyList()))
        assertTrue("got $okOutcome", okOutcome is ReplayOutcome.Completed)
        assertTrue(settling.reads >= 2)
        assertEquals(1, settling.taps)

        val stillChanging = ChangingScreen(settleOnRetry = false)
        val badTools = toolDispatcher(stillChanging)
        val badExec = ActionExecutor(badTools, OperationGuards(), null, {}, ActionRecorder(sink) { "1" })
        val badOutcome = Replayer(badTools, badExec, {}, sink, clock = { 1L }).run(RouteChoice(route, emptyList()))
        assertTrue(badOutcome is ReplayOutcome.Diverged)
        assertFalse((badOutcome as ReplayOutcome.Diverged).executed)
        assertTrue(badOutcome.blocked)
        assertEquals(0, stillChanging.taps)
    }
}
