package com.shlok.ezer.core.learn.replay

import com.shlok.ezer.core.engine.replay.ReplayOutcome
import com.shlok.ezer.core.engine.replay.RouteChoice

import com.shlok.ezer.core.engine.replay.Replayer
import com.shlok.ezer.core.engine.action.ActionExecutor
import com.shlok.ezer.core.engine.action.ActionRecorder
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.engine.safety.guard.OperationGuards
import com.shlok.ezer.core.engine.screen.map.ScreenGraph
import com.shlok.ezer.core.engine.screen.map.ScreenNode
import com.shlok.ezer.core.engine.screen.map.Transition
import com.shlok.ezer.core.engine.screen.map.TransitionEffect
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.screen.uistate.ScreenPort
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayerScreenMapTest {
    private val graph = ScreenGraph("com.notes", mapOf(
        "home" to ScreenNode("home", "com.notes", anchors = mapOf("Notes" to 1, "All notes" to 1)),
        "editor" to ScreenNode("editor", "com.notes", anchors = mapOf("New note" to 1, "Done" to 1)),
        "settings" to ScreenNode("settings", "com.notes", anchors = mapOf("Settings" to 1),
            transitions = mapOf("s-h" to Transition("tap", "Back", TransitionEffect.NAVIGATED, "home", 1))),
    ))

    private fun replayer(s: ScreenPort, sink: RunSink = Events(), gate: suspend () -> Unit = {}) =
        toolDispatcher(s).also { it.captureTargets = true }.let { d ->
            Replayer(d, ActionExecutor(d, OperationGuards(), ConfirmationGate(), gate, ActionRecorder(sink)), gate = gate, sink = sink, graph = graph)
        }

    @Test fun completesWhenLandingOnExpectedScreen() = runTest {
        val s = Notes.screen()
        val out = replayer(s).run(RouteChoice(Notes.route(), listOf("the weather is nice today")))
        assertEquals(ReplayOutcome.Completed(3), out)
    }

    @Test fun divergesWhenLandingOnWrongScreenAfterRetry() = runTest {
        val s = Notes.screen()
        s.pages["settings"] = listOf(ui("@e1", "text", "Settings", listOf(0, 0, 999, 60), clickable = false))
        s.links["home" to "New"] = "settings"
        val out = replayer(s).run(RouteChoice(Notes.route(), listOf("x")))
        assertTrue(out is ReplayOutcome.Diverged)
        val d = out as ReplayOutcome.Diverged
        assertEquals(1, d.done)
        assertTrue(d.executed)
        assertNotNull(d.screenMap)
        assertTrue(d.screenMap!!.contains("Settings"))
        assertTrue(d.screenMap!!.contains("From this screen you can go"))
    }

    @Test fun aPageThatIsStillComingUpGetsASecondLook() = runTest {
        suspend fun outcome(early: Int): ReplayOutcome {
            val notes = Notes.screen()
            var looks = 0
            val slow = object : ScreenPort by notes {
                override suspend fun tapRef(ref: String, snapshotId: String) = notes.tapRef(ref, snapshotId).also { looks = 0 }
                override suspend fun peek() = notes.peek().let { now ->
                    if (notes.page == "editor" && looks++ < early) now.copy(elements = listOf(ui("@e1", "text", "Settings", listOf(0, 0, 999, 60), clickable = false))) else now
                }
            }
            return replayer(slow).run(RouteChoice(Notes.route(), listOf("the weather is nice today")))
        }
        assertEquals(ReplayOutcome.Completed(3), outcome(early = 2))
        assertTrue(outcome(early = 9) is ReplayOutcome.Diverged)
    }
}
