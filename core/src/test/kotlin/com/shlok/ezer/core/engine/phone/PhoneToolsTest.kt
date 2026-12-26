package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.SkipNode
import com.shlok.ezer.core.screen.uistate.SkipScan
import com.shlok.ezer.core.screen.uistate.SystemAction
import com.shlok.ezer.core.screen.uistate.SystemActionResult
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UiTreeNode
import com.shlok.ezer.core.screen.uistate.UiWindowTree
import com.shlok.ezer.core.screen.uistate.tools.ScreenTool
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.SubActions
import com.shlok.ezer.core.tool.execute
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the phone tools do better than before. That the rest is the same is in PhoneToolsOldNewTest. */
class PhoneToolsTest {
    /** One screen of rows from top to bottom. [read]: whether the window can be read at all. */
    private class Phone(vararg rows: UiTreeNode, private val dialog: List<UiTreeNode> = emptyList(), var read: Boolean = true) : ScreenPort by FakeScreen() {
        private val rows = rows.mapIndexed { i, n -> n.copy(bounds = listOf(0, i * 50, 900, i * 50 + 40)) }
        private var n = 0
        var skips = 0
        val did = ArrayList<String>()
        private fun shot(id: String): ScreenSnapshot {
            val windows = listOf(UiWindowTree(1, "application", 1, "Shop", "com.shop", true, true, rows)) +
                if (dialog.isEmpty()) emptyList() else listOf(UiWindowTree(2, "system", 2, "Sure", "com.shop", true, true, dialog))
            val flat = windows.flatMap { it.nodes }.filter { it.ref != null }
                .map { UiElement(it.ref!!, it.role.substringAfterLast('.'), it.text.orEmpty(), it.bounds[0] + 450, it.bounds[1] + 20, it.bounds, it.resourceId, it.clickable, it.editable, false) }
            return ScreenSnapshot(id, "com.shop", flat, 1000, 1000, windows = windows)
        }
        override suspend fun snapshot() = shot("s${++n}")
        override suspend fun peek() = if (read) shot("peek") else error("no window")
        private fun done(what: String): ActionResult { did += what; return ActionResult.Ok(changed = true) }
        override suspend fun tapRef(ref: String, snapshotId: String) = done("tap $ref")
        override suspend fun tapXY(x: Int, y: Int) = done("tap $x,$y")
        override suspend fun back() = done("back")
        override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean) = done("scroll")
        override suspend fun openApp(packageName: String, cold: Boolean) = done("open $packageName")
        override suspend fun waitFor(condition: String, value: String?, timeoutMs: Long) = false.also { delay(timeoutMs) }
        override suspend fun systemAction(action: SystemAction): SystemActionResult = SystemActionResult(done("$action"))
        override suspend fun skipScan(thorough: Boolean, ids: List<String>): SkipScan { skips++; return SkipScan("com.shop", emptyList<SkipNode>(), 1000, 1000) }
    }

    private class Task(val phone: ScreenPort) {
        val tools = taskWith(PhoneCapability(phone, true, screenTools = ScreenTool.of(PHONE_FAMILY)))
        private var n = 0
        private val sub: SubActions = SubActions { step -> tools.execute(step, null, sub()) }
        private fun sub(): SubActions = sub
        suspend fun call(name: String, args: String): JsonObject = tools.execute(Part.ToolCall("c${++n}", name, args), null, sub).content
    }

    private fun button(text: String?, ref: String?, role: String = "android.widget.Button") = UiTreeNode(role, listOf(0, 0, 900, 40), text = text, clickable = ref != null, ref = ref)

    @Test fun anItemCanBeNamedByTheShortRole() = runTest {
        val phone = Phone(button("One", "@e1"), button("Two", "@e2"), button("Three", "@e3", "android.widget.ImageButton"))
        val r = Task(phone).call("do_each", """{"item":{"role":"button"},"body":[{"op":"tap","targetText":"@item"},{"op":"back"}],"reveal":"none"}""")
        assertEquals(listOf("tap @e1", "back", "tap @e2", "back"), phone.did)
        assertEquals(2, r.whole("done"))
    }

    @Test fun anItemWithoutARefIsTouchedInItsMiddle() = runTest {
        val phone = Phone(button("One", null))
        assertTrue(Task(phone).call("do_each", """{"item":{"text":"one"},"body":[{"op":"tap","targetText":"@item"}],"reveal":"none"}""").flag("ok"))
        assertEquals(listOf("tap 450,20"), phone.did)
    }

    @Test fun aListThatNeverEndsIsLeft() = runTest {
        val phone = Phone(button("One", "@e1"))
        val endless = object : ScreenPort by phone {
            var at = 0
            override suspend fun snapshot() = phone.snapshot().let { s -> s.copy(windows = s.windows.map { it.copy(nodes = listOf(button("Row ${at++}", "@e1"))) }) }
        }
        val r = Task(endless).call("do_each", """{"item":{"text":"zzz"},"body":[{"op":"back"}]}""")
        assertEquals(0, r.whole("done"))
        assertEquals(10, phone.did.count { it == "scroll" })
    }

    @Test fun aMistakeInTheLastStepIsFoundBeforeTheFirst() = runTest {
        for (last in listOf("""{"op":"fly"}""", """{"op":"type"}""", """{"op":"scroll","direction":"in"}""", """{"op":"swipe","startX":1,"startY":2,"endX":3,"endY":1000}""", """{"op":"wait"}""")) {
            val phone = Phone(button("One", "@e1"))
            val r = Task(phone).call("phone_run", """{"commands":[{"op":"tap","targetText":"One"},$last]}""")
            assertEquals(last, "invalid_arguments", r.text("error"))
            assertTrue(last, r.text("message").orEmpty().startsWith("commands[1]"))
            assertEquals(last, emptyList<String>(), phone.did)
        }
    }

    @Test fun nothingIsGoneFromAScreenThatCannotBeRead() = runTest {
        val gone = """{"commands":[{"op":"assert","text":"Loading","present":false}]}"""
        val phone = Phone(button("One", "@e1"))
        assertTrue(Task(phone).call("phone_run", gone).flag("ok"))
        phone.read = false
        assertEquals("condition_unmet", Task(phone).call("phone_run", gone).text("reason"))
        assertEquals("condition_unmet", Task(phone).call("phone_run", gone.replace("false", "true")).text("reason"))
    }

    @Test fun twoButtonsWithTheSameWordsAreBothShown() = runTest {
        val phone = Phone(button("One", "@e1"), dialog = listOf(button("OK", "@e2"), button("OK", "@e3"), button("Cancel", "@e4")))
        val task = Task(phone)
        assertEquals(listOf("@e2", "@e3", "@e4"), task.call("phone_dialog", "{}").list("buttons").map { it.text("ref") })
        assertEquals("ambiguous_button", task.call("phone_dialog", """{"buttonText":"OK"}""").text("error"))
        assertEquals(emptyList<String>(), phone.did)
        assertTrue(task.call("phone_dialog", """{"buttonText":" cancel "}""").flag("ok"))
        assertEquals(listOf("tap @e4"), phone.did)
    }

    @Test fun aWordThatMeansNothingIsNotTakenForTheFirstChoice() = runTest {
        val task = Task(Phone(button("One", "@e1")))
        for ((tool, args) in listOf("phone_extract" to """{"mode":"table"}""", "phone_event" to """{"kind":"sound"}""", "phone_event" to """{"kind":"any","mode":"forever"}""", "phone_wait" to """{"condition":"vanish","value":"x"}"""))
            assertEquals("$tool $args", "invalid_arguments", task.call(tool, args).text("error"))
    }

    @Test fun aListIsCutOnlyWhenSomethingIsLeftOut() = runTest {
        val task = Task(Phone(button("One", "@e1"), button("Two", "@e2")))
        assertFalse(task.call("phone_extract", """{"mode":"text","maxItems":2}""").flag("truncated"))
        assertTrue(task.call("phone_extract", """{"mode":"text","maxItems":1}""").flag("truncated"))
    }

    @Test fun whatASecretFieldHoldsIsSaidNowhere() = runTest {
        val task = Task(Phone(UiTreeNode("android.widget.EditText", listOf(0, 0, 900, 40), text = "hunter2", hintText = "Password", editable = true, secret = true, ref = "@e1")))
        val calls = listOf("phone_extract" to """{"mode":"text"}""", "phone_extract" to """{"mode":"list"}""", "phone_extract" to """{"mode":"form"}""", "phone_collect" to "{}", "phone_query" to """{"role":"EditText"}""", "phone_find" to """{"role":"EditText"}""")
        for ((tool, args) in calls) assertFalse("$tool $args", "hunter2" in task.call(tool, args).toString())
        assertFalse("hunter2" in task.call("phone_query", """{"text":"hunter2"}""").list("matches").toString())
    }

    @Test fun aWholeDayHasNoTime() = runTest {
        val phone = Phone(button("One", "@e1"))
        val task = Task(phone)
        for (start in listOf("2026-11-02T14:30", "2026-11-31", "tomorrow")) {
            assertEquals(start, "invalid_arguments", task.call("phone_add_calendar_event", """{"title":"Trip","start":"$start","allDay":true}""").text("error"))
            assertEquals(start, "invalid_arguments", task.call("phone_calendar_bulk_insert", """{"events":[{"title":"Trip","start":"$start","allDay":true}]}""").text("error"))
        }
        assertEquals(emptyList<String>(), phone.did)
        assertTrue(task.call("phone_add_calendar_event", """{"title":"Trip","start":"2026-11-02","allDay":true}""").flag("ok"))
    }

    @Test fun anAlarmForOtherDaysIsLookedForOnThoseDays() {
        // Monday, 07:00.
        val now = Instant.parse("2026-11-02T07:00:00Z").toEpochMilli()
        fun check(next: String?, vararg days: Int) = AlarmCheck.of(8, 0, SystemActionResult(ActionResult.Ok(), nextAlarmAfter = next?.let { Instant.parse(it).toEpochMilli() }, alarmReadable = true), ZoneOffset.UTC, now, days.toList())
        // Set for Friday, and one on Tuesday rings before it.
        assertEquals(AlarmCheck.Status.EARLIER_FIRST, check("2026-11-03T06:00:00Z", 6))
        // Set for today, and the next one the phone knows is tomorrow.
        assertEquals(AlarmCheck.Status.NOT_SEEN, check("2026-11-03T06:00:00Z", 2))
        assertEquals(AlarmCheck.Status.NOT_SEEN, check("2026-11-03T06:00:00Z"))
        assertEquals(AlarmCheck.Status.VERIFIED, check("2026-11-06T08:00:00Z", 6))
        assertEquals(AlarmCheck.Status.NOT_SEEN, check(null, 6))
    }

    @Test fun nobodyLooksForAdsAfterTheTask() = runTest {
        val phone = Phone(button("One", "@e1"))
        val task = Task(phone)
        task.call("phone_launch_app", """{"package":"com.shop"}""")
        delay(1_000)
        task.tools.taskEnded()
        val before = phone.skips
        assertTrue(before > 0)
        delay(60_000)
        assertEquals(before, phone.skips)
    }

    @Test fun removingAnAppByTheShellIsAskedAbout() {
        fun ask(command: String) = PhoneCommand.approvalRisk(buildJsonObject { put("command", command) })?.ask
        for (command in listOf("pm uninstall com.example.app", " pm clear com.example.app", "sleep 1; pm clear com.example.app")) assertEquals(command, command.trim(), ask(command)?.target)
        assertEquals(null, ask("pm list packages"))
    }
}
