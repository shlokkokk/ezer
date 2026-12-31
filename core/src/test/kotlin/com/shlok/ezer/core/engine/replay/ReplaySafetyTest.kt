package com.shlok.ezer.core.engine.replay

import com.shlok.ezer.core.action.ActionExecutor
import com.shlok.ezer.core.action.ActionRecorder
import com.shlok.ezer.core.assembly.toolDispatcher
import com.shlok.ezer.core.learn.replay.Anchors as EventAnchors
import com.shlok.ezer.core.learn.replay.Selector as EventSelector
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.engine.safety.guard.OperationGuards
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.ToolInfo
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

    private fun fakeTool(
        name: String,
        verb: Verb,
        routable: Boolean = true,
        capability: String? = "phone",
    ): ToolInfo = object : ToolInfo {
        override val name: String = name
        override val verb: Verb = verb
        override val capability: String? = capability
        override val batchable: Boolean = false
        override val routable: Boolean = routable
        override val label: String? = name
    }

    private class StaticScreen(
        private val snap: ScreenSnapshot,
    ) : ScreenPort {
        var taps = 0
        override suspend fun snapshot(): ScreenSnapshot = snap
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

    @Test
    fun routeRecorderRejectsProtectedAndIncompleteActionTargets() {
        val tools = ToolIndex(listOf(fakeTool("phone_tap", Verb.Tap)))
        val sel = EventSelector("button", "Save", "id/save", listOf(0, 0, 20, 20), 0, true)
        val anchor = EventAnchors("com.example.app", listOf("Home"))

        val protectedRun = listOf(
            RunEvent.ActionTarget(1L, 1, "phone_tap", "{}", sel, anchor, anchor, effective = true, callId = "c1", protected = true),
            RunEvent.TaskEnded(10L, "succeeded", "ok"),
        )
        assertNull(RouteRecorder.record("Tap save", protectedRun, 100L, tools))

        val incompleteRun = listOf(
            RunEvent.ActionTarget(1L, 1, "phone_tap", "{}", sel, anchor, anchor, effective = true, callId = "c1", incomplete = true),
            RunEvent.TaskEnded(10L, "succeeded", "ok"),
        )
        assertNull(RouteRecorder.record("Tap save", incompleteRun, 100L, tools))
    }

    @Test
    fun routeRecorderRejectsBarredTools() {
        val tapTool = fakeTool("phone_tap", Verb.Tap)
        val sel = EventSelector("button", "Next", "id/next", listOf(0, 0, 20, 20), 0, true)
        val anchor = EventAnchors("com.example.app", listOf("Home"))

        val barredPairs = listOf(
            "ask_user" to Verb.AskUser,
            "request_confirmation" to Verb.RequestConfirmation,
            "ask_for_list" to Verb.AskForList,
            "hand_to_user" to Verb.HandToUser,
        )
        for ((name, verb) in barredPairs) {
            val tools = ToolIndex(listOf(tapTool, fakeTool(name, verb, routable = false, capability = null)))
            val events = listOf(
                RunEvent.ActionTarget(1L, 1, "phone_tap", "{}", sel, anchor, anchor, effective = true, callId = "c1"),
                RunEvent.ToolResult(2L, 1, name, """{"ok":true}""", changed = false, screenshotId = null, callId = "c2"),
                RunEvent.TaskEnded(10L, "succeeded", "ok"),
            )
            assertNull("Expected rejection for barred tool $name", RouteRecorder.record("Do task", events, 100L, tools))
        }
    }

    @Test
    fun routeRecorderRejectsSecretTypedTypeText() {
        val tools = ToolIndex(listOf(fakeTool("phone_type", Verb.TypeText)))
        val anchor = EventAnchors("com.example.app", listOf("Login"))
        val maskedArgs = """{"text":"${Redactor.MASK}"}"""

        val maskedEvents = listOf(
            RunEvent.ActionTarget(1L, 1, "phone_type", maskedArgs, null, anchor, anchor, effective = true, callId = "c1"),
            RunEvent.ToolResult(2L, 1, "phone_type", """{"ok":true,"secret":false}""", changed = true, screenshotId = null, callId = "c1"),
            RunEvent.TaskEnded(10L, "succeeded", "ok"),
        )
        assertNull(RouteRecorder.record("Type ${Redactor.MASK}", maskedEvents, 100L, tools))

        val secretResultEvents = listOf(
            RunEvent.ActionTarget(1L, 1, "phone_type", """{"text":"hunter2"}""", null, anchor, anchor, effective = true, callId = "c2"),
            RunEvent.ToolResult(2L, 1, "phone_type", """{"ok":true,"secret":true}""", changed = true, screenshotId = null, callId = "c2"),
            RunEvent.TaskEnded(10L, "succeeded", "ok"),
        )
        assertNull(RouteRecorder.record("Type hunter2", secretResultEvents, 100L, tools))
    }

    @Test
    fun replayerRefusesTapWithoutUniqueTarget() = runBlocking {
        val dup1 = UiElement("@e1", "button", "Delete", 20, 20, listOf(0, 0, 40, 40), "id/del", true, false, false)
        val dup2 = UiElement("@e2", "button", "Delete", 80, 20, listOf(60, 0, 100, 40), "id/del", true, false, false)
        val screen = StaticScreen(ScreenSnapshot("s1", "com.example.app", listOf(dup1, dup2), 100, 100))
        val tools = toolDispatcher(screen)
        val sink = object : RunSink { override fun event(event: RunEvent) {} }
        val exec = ActionExecutor(tools, OperationGuards(), com.shlok.ezer.core.engine.safety.gate.ConfirmationGate(), {}, ActionRecorder(sink) { "1" })

        val ambiguousStep = RouteStep(
            tool = "phone_tap",
            argsJson = "{}",
            target = Selector("button", "Delete", "id/del", listOf(0, 0, 40, 40), 0, true),
            before = Anchors("com.example.app", listOf("Delete")),
            after = Anchors("com.example.app", emptyList()),
        )
        val r1 = Replayer(tools, exec, {}, sink, clock = { 1L })
            .run(RouteChoice(Route("r-dup", "Delete", 0, listOf("com.example.app"), emptyMap(), listOf(ambiguousStep), lastUsedMs = 1L), emptyList()))
        assertTrue(r1 is ReplayOutcome.Diverged)
        assertFalse((r1 as ReplayOutcome.Diverged).executed)
        assertEquals(0, screen.taps)

        val noTargetStep = ambiguousStep.copy(target = null)
        val r2 = Replayer(tools, exec, {}, sink, clock = { 1L })
            .run(RouteChoice(Route("r-null", "Delete", 0, listOf("com.example.app"), emptyMap(), listOf(noTargetStep), lastUsedMs = 1L), emptyList()))
        assertTrue(r2 is ReplayOutcome.Diverged)
        assertFalse((r2 as ReplayOutcome.Diverged).executed)
        assertEquals(0, screen.taps)
    }

    @Test
    fun replayerRefusesDisallowedOpenLink() = runBlocking {
        val screen = StaticScreen(ScreenSnapshot("s1", "com.example.app", emptyList(), 100, 100))
        val tools = toolDispatcher(screen)
        val openLinkName = tools.index.nameOf(Verb.OpenLink)
        assertNotNull(openLinkName)
        val sink = object : RunSink { override fun event(event: RunEvent) {} }
        val exec = ActionExecutor(tools, OperationGuards(), com.shlok.ezer.core.engine.safety.gate.ConfirmationGate(), {}, ActionRecorder(sink) { "1" })

        val step = RouteStep(
            tool = openLinkName!!,
            argsJson = """{"uri":"file:///etc/passwd"}""",
            target = null,
            before = Anchors("com.example.app", emptyList()),
            after = Anchors("com.example.app", emptyList()),
        )
        val route = Route("r-link", "Open bad link", 0, listOf("com.example.app"), emptyMap(), listOf(step), lastUsedMs = 1L)
        val outcome = Replayer(tools, exec, {}, sink, clock = { 1L }).run(RouteChoice(route, emptyList()))
        assertTrue(outcome is ReplayOutcome.Diverged)
        assertFalse((outcome as ReplayOutcome.Diverged).executed)
        assertTrue(outcome.expected.contains("link not allowed"))
    }

    @Test
    fun replayerRefusesToActOnProtectedPageAndRedactsSeenText() = runBlocking {
        val btn = UiElement("@e1", "button", "Confirm", 50, 50, listOf(0, 0, 100, 100), "id/ok", true, false, false)
        val protectedScreen = StaticScreen(ScreenSnapshot("s1", "com.example.bank", listOf(btn), 100, 100, protected = true))
        val tools = toolDispatcher(protectedScreen)
        val sink = object : RunSink { override fun event(event: RunEvent) {} }
        val exec = ActionExecutor(tools, OperationGuards(), com.shlok.ezer.core.engine.safety.gate.ConfirmationGate(), {}, ActionRecorder(sink) { "1" })

        val step = RouteStep(
            tool = "phone_tap",
            argsJson = "{}",
            target = Selector("button", "Confirm", "id/ok", listOf(0, 0, 100, 100), 0, true),
            before = Anchors("com.example.bank", listOf("Confirm")),
            after = Anchors("com.example.bank", emptyList()),
        )
        val route = Route("r-prot", "Confirm", 0, listOf("com.example.bank"), emptyMap(), listOf(step), lastUsedMs = 1L)
        val outcome = Replayer(tools, exec, {}, sink, clock = { 1L }).run(RouteChoice(route, emptyList()))
        assertTrue(outcome is ReplayOutcome.Diverged)
        val diverged = outcome as ReplayOutcome.Diverged
        assertFalse(diverged.executed)
        assertEquals("a protected page", diverged.seen)
        assertEquals(0, protectedScreen.taps)

        val secretEl = UiElement("@e1", "text", "key sk-1234567890abcdef1234567890abcdef", 50, 50, listOf(0, 0, 100, 100), "id/t", false, false, false)
        val normalScreen = StaticScreen(ScreenSnapshot("s2", "com.example.bank", listOf(secretEl), 100, 100, protected = false))
        val normalTools = toolDispatcher(normalScreen)
        val normalExec = ActionExecutor(normalTools, OperationGuards(), null, {}, ActionRecorder(sink) { "1" })
        val redOutcome = Replayer(normalTools, normalExec, {}, sink, clock = { 1L }).run(RouteChoice(route, emptyList()))
        assertTrue(redOutcome is ReplayOutcome.Diverged)
        val seenText = (redOutcome as ReplayOutcome.Diverged).seen
        assertFalse("Expected secret redacted in seen='$seenText'", seenText.contains("sk-1234567890abcdef"))
    }

    @Test
    fun replayerStopsOnConfirmationRequired() = runBlocking {
        val payBtn = UiElement("@e1", "button", "Pay", 50, 50, listOf(0, 0, 100, 100), "id/pay", true, false, false)
        val screen = StaticScreen(ScreenSnapshot("s1", "com.example.shop", listOf(payBtn), 100, 100))
        val tools = toolDispatcher(screen)
        val sink = object : RunSink { override fun event(event: RunEvent) {} }
        val exec = ActionExecutor(tools, OperationGuards(), com.shlok.ezer.core.engine.safety.gate.ConfirmationGate(), {}, ActionRecorder(sink) { "1" })

        val step = RouteStep(
            tool = "phone_tap",
            argsJson = "{}",
            target = Selector("button", "Pay", "id/pay", listOf(0, 0, 100, 100), 0, true),
            before = Anchors("com.example.shop", listOf("Pay")),
            after = Anchors("com.example.shop", emptyList()),
        )
        val route = Route("r-pay", "Pay order", 0, listOf("com.example.shop"), emptyMap(), listOf(step), lastUsedMs = 1L)
        val outcome = Replayer(tools, exec, {}, sink, clock = { 1L }).run(RouteChoice(route, emptyList()))
        assertTrue(
            "Expected StoppedForConfirmation or target_unresolved refusal, got $outcome",
            outcome is ReplayOutcome.StoppedForConfirmation ||
                (outcome is ReplayOutcome.Diverged && outcome.error == "target_unresolved"),
        )
        assertEquals(0, screen.taps)
    }
}
