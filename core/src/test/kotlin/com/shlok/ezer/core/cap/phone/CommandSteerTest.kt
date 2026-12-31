package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.safety.gate.CommandSteer
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.SystemCommandResult
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.ToolExecution
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandSteerTest {
    @Test fun recognisesCommandsThatEmulateDedicatedTools() {
        assertEquals(CommandSteer.Purpose.Gesture, CommandSteer.purpose("input -d \"\$EZER_DISPLAY_ID\" tap 500 800"))
        assertEquals(CommandSteer.Purpose.Gesture, CommandSteer.purpose("input touchscreen -d 7 swipe 1 2 3 4 300"))
        assertEquals(CommandSteer.Purpose.Type, CommandSteer.purpose("input -d 7 tap 500 900; input -d 7 text hello"))
        assertEquals(CommandSteer.Purpose.Key, CommandSteer.purpose("sleep 1 && input -d 7 keyevent KEYCODE_ENTER"))
        assertEquals(CommandSteer.Purpose.Launch, CommandSteer.purpose("am start --display 7 -n com.example/.Main"))
        assertEquals(CommandSteer.Purpose.Launch, CommandSteer.purpose("monkey -p com.example -c android.intent.category.LAUNCHER 1"))
        assertEquals(CommandSteer.Purpose.Launch, CommandSteer.purpose("cmd activity start-activity -n com.example/.Main"))
        assertEquals(CommandSteer.Purpose.Share, CommandSteer.purpose("am start --display 7 -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT 'hi' -p com.example.chat"))
        assertEquals(CommandSteer.Purpose.Share, CommandSteer.purpose("am start -a SEND -t text/plain --es android.intent.extra.TEXT hi"))
        assertEquals(CommandSteer.Purpose.Launch, CommandSteer.purpose("am start -a android.intent.action.SENDTO -d smsto:10086"))
        assertEquals(CommandSteer.Purpose.Launch, CommandSteer.purpose("am start -a android.intent.action.SEND -t image/png --eu android.intent.extra.STREAM content://x/1"))
        assertNull(CommandSteer.purpose("pm list packages"))
        assertNull(CommandSteer.purpose("dumpsys input_method | grep mInputShown"))
        assertNull(CommandSteer.purpose("settings get system screen_off_timeout"))
    }

    private fun screen(vararg codes: Int) = object : ScreenPort by FakeScreen() {
        private val queue = ArrayDeque(codes.toList())
        override suspend fun systemCommand(command: String) = SystemCommandResult(queue.removeFirstOrNull() ?: 0, "out")
    }

    private suspend fun ToolDispatcher.run(command: String): ToolExecution =
        PhoneCommand.execute(Args(PhoneCommand.def, buildJsonObject { put("command", command) }), ctx)

    private fun ToolExecution.hint() = content["hint"]?.jsonPrimitive?.content

    private class Counting : ScreenPort by FakeScreen() {
        val ran = mutableListOf<String>()
        override suspend fun systemCommand(command: String): SystemCommandResult { ran += command; return SystemCommandResult(0, "out") }
    }

    private fun ToolExecution.ok() = content["ok"]!!.jsonPrimitive.content == "true"
    private fun ToolExecution.error() = content["error"]?.jsonPrimitive?.content

    @Test fun emulatingCommandsAreSteeredButStillRun() = runTest {
        val d = toolDispatcher(screen(0))
        val r = d.run("input -d 7 text hi")
        assertEquals("true", r.content["ok"]!!.jsonPrimitive.content)
        assertEquals(Feedback["system_command.use_type"], r.hint())
        assertNull(d.run("pm list packages").hint())
    }

    @Test fun afterTheFirstHintEmulatingCommandsAreRefused() = runTest {
        val screen = Counting()
        val d = toolDispatcher(screen)
        assertTrue(d.run("input -d 7 tap 500 900").ok())
        for ((command, key) in listOf(
            "input -d 7 keyevent 66" to "system_command.use_key",
            "am start --display 7 -n com.example/.Main" to "system_command.use_launch",
        )) {
            val r = d.run(command)
            assertFalse(command, r.ok())
            assertEquals("use_phone_tool", r.error())
            assertEquals(Feedback.format("system_command.refused", "use" to Feedback[key]), r.hint())
        }
        val text = d.run("input -d 7 text hi")
        assertTrue(text.ok())
        assertEquals(Feedback["system_command.use_type"], text.hint())
        assertTrue(d.run("settings get system screen_off_timeout").ok())
        assertTrue(d.run("dumpsys window | grep mCurrentFocus").ok())
        assertEquals(listOf("input -d 7 tap 500 900", "input -d 7 text hi", "settings get system screen_off_timeout", "dumpsys window | grep mCurrentFocus"), screen.ran)
    }

    @Test fun textSharesAreAlwaysPointedToTheShareTool() = runTest {
        val screen = Counting()
        val r = toolDispatcher(screen).run("am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT hi -p com.example.chat")
        assertFalse(r.ok())
        assertEquals("use_phone_tool", r.error())
        val hint = r.hint()!!
        assertTrue(hint, Feedback["system_command.use_share"] in hint && "phone_share_text" in hint)
        assertTrue(screen.ran.isEmpty())
    }

    private class Shown(vararg val on: UiElement) : ScreenPort by FakeScreen() {
        val ran = mutableListOf<String>()
        override suspend fun peek() = ScreenSnapshot("p", "com.x", on.toList(), 1080, 2400)
        override suspend fun systemCommand(command: String): SystemCommandResult { ran += command; return SystemCommandResult(0, "out") }
    }

    private fun button(name: String) = UiElement("@e1", "button", name, 540, 1990, listOf(0, 800, 999, 860), null, true, false, false)
    private fun field() = UiElement("@e2", "edit", "", 540, 1990, listOf(0, 900, 999, 960), null, true, true, false)

    @Test fun aTouchOnAScreenWithSomethingToAgreeToIsRefusedAtOnce() = runTest {
        for (command in listOf("input -d 7 tap 540 1990", "/system/bin/input -d 7 tap 540 1990", "'input' -d 7 tap 540 1990", "sh -c \"input -d 7 tap 540 1990\"",
            "input -d 7 text hi; input -d 7 tap 540 1990", "input -d 7 keyevent 66")) {
            val screen = Shown(button("Pay now"))
            val r = toolDispatcher(screen).run(command)
            assertEquals(command, "use_phone_tool", r.error())
            assertTrue(command, screen.ran.isEmpty())
        }
        val chat = Shown(field())
        assertEquals("use_phone_tool", toolDispatcher(chat).run("input -d 7 keyevent 66").error())
        assertTrue(toolDispatcher(chat).run("input -d 7 tap 1 1").ok())
    }

    @Test fun aTouchOnTheOwnersScreenIsRefused() = runTest {
        for (command in listOf("input tap 1 1", "input -d 0 tap 1 1", "input touchscreen swipe 1 1 2 2", "input keyevent 66")) {
            val screen = Counting()
            assertEquals(command, "use_phone_tool", toolDispatcher(screen).run(command).error())
            assertTrue(command, screen.ran.isEmpty())
        }
    }

    @Test fun callsAreNeverPlacedFromTheShell() = runTest {
        for (command in listOf("am start -a android.intent.action.CALL -d tel:+15550100", "/system/bin/am start -a \"android.intent.action.CALL\" -d tel:+15550100",
            "cmd activity start-activity -a android.intent.action.CALL_PRIVILEGED -d tel:+15550100")) {
            val screen = Counting()
            val r = toolDispatcher(screen).run(command)
            assertEquals(command, "use_phone_tool", r.error())
            assertTrue(command, Feedback["system_command.use_call"] in r.hint()!!)
            assertTrue(screen.ran.isEmpty())
        }
        assertEquals(CommandSteer.Purpose.Launch, CommandSteer.purpose("am start -a android.intent.action.CALL_BUTTON"))
    }

    @Test fun removingAnAppIsAskedAboutLikeWithItsOwnTool() {
        fun ask(command: String) = PhoneCommand.approvalRisk(buildJsonObject { put("command", command) })?.ask
        for (command in listOf("pm uninstall com.example.app", "/system/bin/pm clear com.example.app", "cmd package uninstall -k com.example.app", "sleep 1; pm clear com.example.app"))
            assertEquals(command, command, ask(command)?.target)
        for (command in listOf("pm list packages", "pm path com.example.app", "dumpsys package com.example.app")) assertNull(command, ask(command))
    }

    @Test fun refusalStateIsPerRun() = runTest {
        toolDispatcher(Counting()).run("input -d 7 tap 1 1")
        val fresh = toolDispatcher(Counting()).run("input -d 7 tap 1 1")
        assertTrue(fresh.ok())
        assertEquals(Feedback["system_command.use_tap"], fresh.hint())
    }

    @Test fun repeatedFailuresAreSteeredUntilOneSucceeds() = runTest {
        val d = toolDispatcher(screen(1, 2, 0, 1))
        assertNull(d.run("pm path x").hint())
        assertEquals(Feedback["system_command.failed_again"], d.run("pm path y").hint())
        assertNull(d.run("pm path z").hint())
        assertNull(d.run("pm path w").hint())
        val d2 = toolDispatcher(screen(1, 1))
        d2.run("pm path x")
        val both = d2.run("input -d 7 keyevent 66").hint()!!
        assertTrue(both, Feedback["system_command.use_key"] in both && Feedback["system_command.failed_again"] in both)
        assertFalse(Feedback["system_command.use_type"] in both)
    }
}
