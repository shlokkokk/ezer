package com.shlok.ezer.core.action

import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.engine.action.ActionExecutor
import com.shlok.ezer.core.engine.action.ActionOutcome
import com.shlok.ezer.core.engine.action.ActionRecorder
import com.shlok.ezer.core.engine.action.Origin
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.engine.safety.guard.OperationGuards
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.Verification
import com.shlok.ezer.core.screen.vision.JvmTestImageOps
import com.shlok.ezer.core.screen.vision.LocScreen
import com.shlok.ezer.core.screen.vision.VisionService
import com.shlok.ezer.core.screen.vision.uiEl
import com.shlok.ezer.core.testing.field
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DescribedBySightTest {
    private val sink = object : RunSink { override fun event(e: RunEvent) {} }

    
    private class Blind(inner: LocScreen = LocScreen()) : ScreenPort by inner {
        val calls = mutableListOf<String>()
        override suspend fun typeText(ref: String?, snapshotId: String?, text: String): ActionResult { calls += "type $ref $text"; return ActionResult.Ok(changed = true) }
        override suspend fun typeAt(x: Int, y: Int, text: String): ActionResult {
            calls += "typeAt $x,$y $text"; return ActionResult.Ok(changed = true, verification = Verification.MATCH)
        }
        override suspend fun pressKey(keyCode: Int): ActionResult { calls += "key $keyCode"; return ActionResult.Ok() }
    }

    private fun model(vararg replies: String) = FakeModel(
        *replies.map { ModelReply(listOf(Part.Text(it)), StopReason.EndTurn, null) }.toTypedArray(), groundingVerified = false)

    private fun executor(screen: ScreenPort, vision: FakeModel) = ActionExecutor(
        toolDispatcher(screen, vision = VisionService(vision, JvmTestImageOps)), OperationGuards(), ConfirmationGate(), gate = {},
        recorder = ActionRecorder(sink))

    private suspend fun type(e: ActionExecutor, args: String) = e.run(Part.ToolCall("c", "phone_type_text", args), Origin.Model(1))

    private fun content(o: ActionOutcome): JsonObject = (o as ActionOutcome.Ran).content
    private fun JsonObject.s(k: String) = (this[k] as JsonPrimitive).content

    @Test fun blindScreenFindsTheBoxBySightAndTypesThere() = runTest {
        val screen = Blind()
        val vision = model("""{"bbox_2d":[0,880,800,940],"seen":"Input box"}""", "Yes")
        val c = content(type(executor(screen, vision), """{"element":"Message input box at the bottom","text":"See you tomorrow"}"""))
        assertEquals(c.toString(), "true", c.s("ok"))
        assertEquals(listOf("typeAt 432,2183 See you tomorrow"), screen.calls)
        assertEquals("true", c.s("foundBySight"))
        assertEquals("Message input box at the bottom", c.s("resolvedFrom"))
        assertEquals("Input box", c.s("seen"))
        assertEquals("true", c.s("unverifiedPoint"))
        assertEquals(2, vision.requests.size)
    }

    @Test fun notSeenIsReportedAndNothingIsTyped() = runTest {
        val screen = Blind()
        val c = content(type(executor(screen, model("null", "null")), """{"element":"Message input box at the bottom","text":"See you tomorrow"}"""))
        assertEquals("element_not_found", c.s("error"))
        assertTrue(c.s("message"), "not_found" in c.s("message") && Feedback["described.not_seen.retry"] in c.s("message"))
        assertTrue(screen.calls.isEmpty())
    }

    @Test fun boxFoundOnASendButtonIsUsedWithoutAsking() = runTest {
        val screen = Blind()
        val vision = model("""{"bbox_2d":[800,880,999,940],"seen":"Send"}""", "Yes")
        val o = type(executor(screen, vision), """{"element":"The box at the bottom right","text":"See you tomorrow"}""")
        assertTrue("$o", o is ActionOutcome.Ran)
        assertTrue(screen.calls.isNotEmpty())
    }

    @Test fun readableTreeWithoutAMatchDoesNotLookBySight() = runTest {
        val inner = LocScreen(List(8) { i -> uiEl("@e$i", "Setting $i", listOf(0, i * 100, 999, i * 100 + 80)) } +
            field("@e9", "Search", y = 900))
        val screen = Blind(inner)
        val vision = model()
        val c = content(type(executor(screen, vision), """{"element":"Message box","text":"See you tomorrow"}"""))
        assertEquals("element_not_found", c.s("error"))
        assertTrue(c.s("message"), "phone_observe" in c.s("message"))
        assertTrue(vision.requests.isEmpty())
        assertTrue(screen.calls.isEmpty())
    }

    @Test fun namedCustomEditorInReadableTreeUsesVisualConfirmation() = runTest {
        val inner = LocScreen(List(8) { i -> uiEl("@e$i", "Setting $i", listOf(0, i * 100, 999, i * 100 + 80)) } +
            uiEl("@e9", "Message input area", listOf(0, 880, 800, 940)).copy(role = "View", editable = false))
        val screen = Blind(inner)
        val box = """{"bbox_2d":[0,880,800,940],"seen":"Message input area"}"""
        val vision = model(box, "Yes")
        val c = content(type(executor(screen, vision), """{"element":"Message input area","text":"See you tomorrow"}"""))
        assertEquals(c.toString(), "true", c.s("ok"))
        assertEquals(listOf("typeAt 432,2183 See you tomorrow"), screen.calls)
        assertEquals(2, vision.requests.size)
    }
}
