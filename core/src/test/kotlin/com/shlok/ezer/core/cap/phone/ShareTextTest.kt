package com.shlok.ezer.core.cap.phone

import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ChoiceOption
import com.shlok.ezer.core.screen.uistate.LaunchChoice
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.tool.FAILURE_MESSAGES
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.execute
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareTextTest {
    private class ShareScreen(var result: ActionResult = ActionResult.Ok(changed = true)) : ScreenPort by FakeScreen() {
        val shared = mutableListOf<Pair<String, String>>()
        override suspend fun shareText(packageName: String, text: String): ActionResult { shared += packageName to text; return result }
    }

    private fun call(pkg: String, text: String) = Part.ToolCall("s1", "phone_share_text", buildJsonObject {
        put("package", pkg); put("text", text); put("reason", "message the user asked to send")
    }.toString())

    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    @Test fun opensTheShareScreenAndSaysNothingWasSent() = runTest {
        val screen = ShareScreen()
        val r = toolDispatcher(screen).execute(call("com.example.chat", "See you at 7 tomorrow"))
        assertEquals(listOf("com.example.chat" to "See you at 7 tomorrow"), screen.shared)
        assertEquals("true", r.content.s("ok"))
        assertTrue(r.content.s("hint"), Feedback["share.opened"] in r.content.s("hint"))
    }

    @Test fun appWithoutTextShareIsCannotShare() = runTest {
        val r = toolDispatcher(ShareScreen(ActionResult.Failed("cannot_share"))).execute(call("com.example.notes", "hi"))
        assertEquals("false", r.content.s("ok"))
        assertEquals("cannot_share", r.content.s("error"))
        assertEquals(FAILURE_MESSAGES.getValue("cannot_share"), r.content.s("message"))
    }

    @Test fun chooserIsSuccessWithTheChoiceInsteadOfTheShareHint() = runTest {
        val choice = LaunchChoice("android", listOf(ChoiceOption("Chat", false), ChoiceOption("Chat (Clone app)", true)))
        val r = toolDispatcher(ShareScreen(ActionResult.Ok(chooser = choice))).execute(call("com.example.chat", "hi"))
        assertEquals("true", r.content.s("ok"))
        assertEquals("android", r.content["chooser"]!!.jsonObject.s("package"))
        val hint = r.content.s("hint")
        assertTrue(hint, Feedback.format("launch.chooser", "pkg" to "android") in hint)
        assertFalse(hint, Feedback["share.opened"] in hint)
    }

    @Test fun badPackageIsRejectedBeforeSharing() = runTest {
        val screen = ShareScreen()
        val r = toolDispatcher(screen).execute(call("not a package", "hi"))
        assertEquals("false", r.content.s("ok"))
        assertEquals("invalid_arguments", r.content.s("error"))
        assertTrue(screen.shared.isEmpty())
    }
}
