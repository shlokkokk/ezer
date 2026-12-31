package com.shlok.ezer.core.engine.record

import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.net.ProxyFailure
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.PersonText
import com.shlok.ezer.core.screen.observation.InputHints
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.Trust
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ChoiceOption
import com.shlok.ezer.core.screen.uistate.LaunchChoice
import com.shlok.ezer.core.screen.uistate.OpenedElsewhere
import com.shlok.ezer.core.screen.uistate.PageDialog
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UiTreeNode
import com.shlok.ezer.core.screen.uistate.UiWindowTree
import com.shlok.ezer.core.screen.uistate.Verification
import com.shlok.ezer.core.screen.uistate.WebInfo
import com.shlok.ezer.core.testing.fakeModel
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.Outcome
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import kotlin.concurrent.thread

class RunRecorderTest {
    @get:Rule val temp = TemporaryFolder()

    private val file by lazy { File(temp.root, "run.jsonl") }
    private fun args(json: String) = Json.parseToJsonElement(json) as JsonObject
    private fun result(text: String) = ToolExecution(buildJsonObject { put("ok", true); put("text", text) })
    private fun user(text: String) = listOf(Message(Role.User, listOf(Part.Text(text)), Author.User))

    private fun recorded(name: String = "run", target: File = file, use: suspend (RunRecorder) -> Unit): Recording {
        RunRecorder(target, name).use { runBlocking { use(it) } }
        return Recording.read(target)
    }

    private fun mismatch(run: suspend () -> Unit): String = assertThrows(ReplayMismatch::class.java) { runBlocking { run() } }.message!!

    @Test fun theOffTapeAddsNothing() {
        val model = fakeModel { }
        assertSame(model, RunTape.Off.model("main") { model })
        val clock = { 5L }
        assertSame(clock, RunTape.Off.clock(clock))
    }

    /** Only tests may use it for now. The app, too, would have to name this package to turn it on. */
    @Test fun nothingInTheAppRecords() {
        val sources = com.shlok.ezer.core.RepoSources()
        val users = sources.allKtFiles().filter { "engine.record" in it.readText() && "engine/record" !in it.invariantSeparatorsPath && "/test/" !in it.invariantSeparatorsPath }
        assertEquals(emptyList<File>(), users)
    }

    @Test fun aHalfWrittenLastLineIsLeftOut() {
        recorded { tape -> tape.given("goal") { "Hello 你好" }; tape.given("message") { "你" } }
        val bytes = file.readBytes()
        for (lost in 2..12) {
            file.writeBytes(bytes.copyOf(bytes.size - lost))
            val r = Recording.read(file)
            assertTrue(r.cut)
            assertFalse(r.complete)
            assertEquals("Hello 你好", RunReplay(r).given("goal") { "" })
        }
        file.writeBytes(bytes.copyOf(bytes.size - 1))
        assertFalse(Recording.read(file).cut)
    }

    @Test fun everyLineIsInTheFileAtOnce() {
        RunRecorder(file, "crash").use { tape ->
            runBlocking { tape.tools.call("wait", args("{}"), false) { result("a") } }
            assertEquals(listOf("recording", "tool", "result"), Recording.read(file).lines.map { it.type })
        }
    }

    @Test fun aRunThatBrokeOffInTheMiddleOfACallSaysSo() {
        recorded { tape -> tape.tools.call("wait", args("{}"), false) { result("a") } }
        file.writeText(file.readLines().dropLast(1).joinToString("\n"))
        val message = mismatch { RunReplay(Recording.read(file)).tools.call("wait", args("{}"), false) { result("b") } }
        assertTrue(message, "ends in the middle of call 1" in message)
    }

    @Test fun aBrokenLineInTheMiddleIsAnError() {
        recorded { tape -> tape.given("goal") { "a" }; tape.given("goal") { "b" } }
        file.writeText(file.readLines().mapIndexed { i, l -> if (i == 1) l.dropLast(3) else l }.joinToString("\n"))
        assertTrue(assertThrows(IllegalArgumentException::class.java) { Recording.read(file) }.message!!.startsWith("Line 2"))
    }

    @Test fun unknownFieldsAndTypesAreIgnoredAndNewerVersionsAreNot() {
        val text = """{"type":"recording","version":1,"name":"x","colour":"red"}
            |{"type":"weather","call":7,"sun":true}
            |{"type":"given","kind":"goal","value":"Hi","mood":"good"}""".trimMargin()
        assertEquals("Hi", RunReplay(Recording.parse(text)).given("goal") { "" })
        assertThrows(IllegalArgumentException::class.java) { Recording.parse("""{"type":"recording","version":2,"name":"x"}""") }
        assertThrows(IllegalArgumentException::class.java) { Recording.parse("""{"type":"given"}""") }
        assertThrows(IllegalArgumentException::class.java) { Recording.parse("") }
    }

    @Test fun twoRecordersNeverShareAFile() {
        RunRecorder(file, "one").use {
            assertThrows(FileAlreadyExistsException::class.java) { RunRecorder(file, "two") }
        }
    }

    @Test fun twoRecordersAtOnceKeepTheirOwnRuns() {
        val files = List(2) { File(temp.root, "run$it.jsonl") }
        files.mapIndexed { n, f ->
            thread { RunRecorder(f, "run$n").use { tape -> runBlocking { repeat(200) { i -> tape.tools.call("wait", args("""{"n":$i}"""), false) { result("$n-$i") } } } } }
        }.forEach { it.join() }
        files.forEachIndexed { n, f ->
            val lines = Recording.read(f).lines
            assertEquals(401, lines.size)
            assertEquals((0 until 200).map { "$n-$it" }, lines.filter { it.type == "result" }.map { it.obj("content")!!.str("text") })
        }
    }

    @Test fun manyThreadsInOneRecorderWriteWholeLines() {
        RunRecorder(file, "threads").use { tape ->
            List(4) { n -> thread { runBlocking { repeat(100) { tape.tools.call("t$n", args("{}"), false) { result("x".repeat(500)) } } } } }.forEach { it.join() }
        }
        val lines = Recording.read(file).lines
        assertEquals((1..400).toList(), lines.filter { it.type == "tool" }.map { it.call })
        assertEquals(400, lines.filter { it.type == "result" }.map { it.call }.toSet().size)
    }

    @Test fun aVeryLargeResultIsKept() {
        val big = "0123456789ä😀".repeat(400_000)
        val recording = recorded { tape -> tape.tools.call("web_read_page", args("{}"), false) { result(big) } }
        val back = runBlocking { RunReplay(recording).tools.call("web_read_page", args("{}"), false) { result("") } }
        assertEquals(big, back.content.str("text"))
    }

    @Test fun aRunGoesOnWhenItCannotBeWrittenDown() {
        val tape = RunRecorder(file, "full")
        tape.close()
        assertEquals("a", runBlocking { tape.tools.call("wait", args("{}"), false) { result("a") } }.content.str("text"))
        assertEquals(1, Recording.read(file).lines.size)
    }

    // Replay

    @Test fun aRequestThatDiffersFailsAtOnceAndShowsWhere() {
        val recording = recorded { tape -> tape.model("main") { fakeModel { answer("a") } }.complete("Be kind", user("What time is it in Rome?"), emptyList()) }
        val replay = RunReplay(recording)
        val message = mismatch { replay.model("main").complete("Be kind", user("What time is it in Bern?"), emptyList()) }
        assertTrue(message, "Request 1" in message && "in Rome?" in message && "in Bern?" in message && "character 20" in message)
        assertEquals("The first difference stays", message, mismatch { replay.model("main").complete("Be kind", user("What time is it in Rome?"), emptyList()) })
        assertEquals(message, mismatch { replay.finish() })
        val system = mismatch { RunReplay(recording).model("main").complete("Be brief", user("What time is it in Rome?"), emptyList()) }
        assertTrue(system, "system text" in system)
    }

    @Test fun aSecondQuestionThatWasNotRecordedFails() {
        val recording = recorded { tape -> tape.model("main") { fakeModel { answer("a") } }.complete("s", user("x"), emptyList()) }
        val replay = RunReplay(recording)
        runBlocking { replay.model("main").complete("s", user("x"), emptyList()) }
        assertTrue("holds no more" in mismatch { replay.model("main").complete("s", user("x"), emptyList()) })
    }

    @Test fun toolCallsHaveToBeTheRecordedOnes() {
        val recording = recorded { tape ->
            tape.tools.call("phone_tap", args("""{"ref":"@e1"}"""), true) { result("a") }
            tape.tools.call("phone_back", args("{}"), true) { result("b") }
        }
        assertTrue("phone_back" in mismatch { RunReplay(recording).tools.call("phone_back", args("{}"), true) { result("a") } })
        val other = mismatch { RunReplay(recording).tools.call("phone_tap", args("""{"ref":"@e2"}"""), true) { result("a") } }
        assertTrue(other, "@e1" in other && "@e2" in other)
        val checked = mismatch { RunReplay(recording, ToolReplay.Checked).tools.call("phone_tap", args("""{"ref":"@e1"}"""), true) { result("z") } }
        assertTrue(checked, "another result" in checked)
        val replay = RunReplay(recording)
        runBlocking { replay.tools.call("phone_tap", args("""{"ref":"@e1"}"""), true) { error("must not run") } }
        val left = mismatch { replay.finish() }
        assertTrue(left, "1 more steps" in left && "phone_back" in left)
    }

    @Test fun whatHappenedInsideOfACallIsSkippedWithIt() {
        val recording = recorded { tape ->
            tape.tools.call("spawn_agent", args("{}"), true) {
                tape.model("child") { fakeModel { answer("b") } }.complete("s", user("x"), emptyList())
                tape.tools.call("wait", args("{}"), false) { result("inner") }
                result("outer")
            }
        }
        val replay = RunReplay(recording)
        assertEquals("outer", runBlocking { replay.tools.call("spawn_agent", args("{}"), true) { error("must not run") } }.content.str("text"))
        replay.finish()
    }

    @Test fun errorsOfToolsComeBack() {
        val recording = recorded { tape ->
            for (e in listOf(IOException("no line"), IllegalStateException("odd"))) try { tape.tools.call("x", args("{}"), false) { throw e } } catch (caught: Exception) { assertEquals(e.toString(), caught.toString()) }
        }
        val replay = RunReplay(recording)
        assertEquals("no line", assertThrows(IOException::class.java) { runBlocking { replay.tools.call("x", args("{}"), false) { result("") } } }.message)
        assertEquals("IllegalStateException", assertThrows(RecordedError::class.java) { runBlocking { replay.tools.call("x", args("{}"), false) { result("") } } }.kind)
    }

    @Test fun clockAndRandomValuesComeBack() {
        var time = 100L
        val recording = recorded { tape ->
            val clock = tape.clock { time }
            clock(); clock(); time = 200; clock()
            tape.made("id") { "abc" }
            time = 300; clock()
        }
        val replay = RunReplay(recording)
        val clock = replay.clock { error("no real clock") }
        assertEquals(listOf(100L, 100L, 200L, 200L), List(4) { clock() })
        assertEquals("abc", replay.made("id") { "other" })
        assertEquals(listOf(300L, 300L), List(2) { clock() })
        replay.finish()
    }

    // What is written has to come back whole

    @Test fun allModelErrorsComeBack() {
        val errors = listOf(
            ModelError.Auth(), ModelError.IllegalHeader("h"), ModelError.QuotaExceeded(), ModelError.ProactiveBudgetExceeded(1, 2, true),
            ModelError.TaskLimitReached(3, 4), ModelError.RateLimited(500), ModelError.RateLimited(null), ModelError.ContextTooLong(),
            ModelError.ModelNotFound("m", "d"), ModelError.ModelNotAvailable("m", "d", 403), ModelError.ToolsUnsupported("m"), ModelError.Network(),
            ModelError.Proxy(ProxyFailure.AuthFailed), ModelError.StreamCut(), ModelError.Server(500, "d"), ModelError.ContentRefused(),
            ModelError.ReasoningEffortRejected("d"), ModelError.ServiceTierRejected("d"), ModelError.ChatGptLimitReached(), ModelError.ChatGptNotEligible("d"),
            ModelError.SignInExpired("a"), ModelError.AccountPlanNotAllowed("a", "d"), ModelError.BadResponse("d", inStream = true),
            ModelError.ChainFailed(ModelError.Auth(), listOf("a" to ModelError.Auth(), "b" to ModelError.Server(502))),
            ModelError.GroupUnavailable("g", "d"), ModelError.GroupExhausted("g", "d"),
        )
        assertEquals("A new kind of model error needs a place in ErrorJson and here", ModelError::class.java.classes.size, errors.map { it::class }.toSet().size)
        for (e in errors) {
            val back = ErrorJson.read(ErrorJson.write(e))
            assertEquals(e::class, back::class)
            assertEquals(e.message, back.message)
            assertEquals(ErrorJson.write(e), ErrorJson.write(back))
        }
        val denied = ErrorJson.read(ErrorJson.write(AppAccessDenied("app_blocked", "com.x"))) as AppAccessDenied
        assertEquals("app_blocked" to "com.x", denied.code to denied.packageName)
    }

    @Test fun aWholeToolResultComesBackAndPicturesOnlyAsMarks() {
        val outcomes = listOf(null, Outcome.Failure("m", "blocked", true), Outcome.Takeover("login", "m", "i", "a", "b"), Outcome.Input("p", listOf("a", "b")),
            Outcome.Confirm(ConfirmationRequest(IrrevAction.send, "t", "c", "$1", "com.x", listOf(PersonText("a", "b"))), "com.x", true, false, true))
        for (outcome in outcomes) {
            val r = ToolExecution(result("a").content, changed = false, outcome = outcome, frame = byteArrayOf(9), images = listOf(byteArrayOf(1, 2, 3)),
                record = args("""{"a":1}"""), screenElements = JsonArray(listOf(JsonPrimitive("x"))), imageIds = listOf(null, 4),
                observations = listOf(Observation(ObsKind.Read, "t", "s", Place.app("com.x"), "title", listOf(1), Trust.Untrusted, "me", InputHints(listOf("n"), "f"), 3, 4, 5)),
                place = Place.site("example.com"), waitMs = 7, followUpTools = listOf(Verb.Tap), committed = true)
            val json = ToolJson.write(r)
            val back = ToolJson.read(json)
            assertEquals(json, ToolJson.write(back))
            assertEquals(r.outcome, back.outcome)
            assertEquals(r.observations, back.observations)
            assertEquals(r.place, back.place)
            assertFalse(json.toString(), "AQID" in json.toString())
        }
    }

    @Test fun aWholeScreenComesBack() {
        val opened = OpenedElsewhere("com.y", "Y", true, "main", true, true, true, true)
        val shot = ScreenSnapshot("s1", "com.x", listOf(UiElement("@e1", "button", "OK", 1, 2, listOf(1, 2, 3, 4), "id", true, true, true, true, true, listOf("k"), true, "p", true, setOf("checked"), "h", true)),
            10, 20, true, true, false, WebInfo("u", "t", "1", 200, true, 3, PageDialog("alert", "m", "d")), "app",
            listOf(UiWindowTree(1, "app", 2, "t", "com.x", true, true, listOf(UiTreeNode("a", listOf(1), "r", "t", "d", "h", "i", true, true, true, true, true, true, false, true, true, true, true,
                listOf(UiTreeNode("b", listOf(2))))))), opened, "e")
        assertEquals(shot, PhoneJson.snapshot(PhoneJson.snapshot(shot)))
        val done = ActionResult.Ok(true, "a", true, "b", true, Verification.MATCH, "h", true, false, "c", LaunchChoice("com.x", listOf(ChoiceOption("l", true))), opened, "p", 1, 2)
        for (r in listOf(done, ActionResult.Ok(), ActionResult.Failed("r", "h"))) assertEquals(r, PhoneJson.action(PhoneJson.action(r)))
    }

    @Test fun aRecordedScreenNeedsNoPhone() {
        val recording = recorded { tape ->
            val s = FakeScreen().through(tape)
            s.snapshot(); s.tapXY(1, 2); s.typeText(null, null, "a"); s.listApps(); s.screenshotPng(); s.checkScreen(); s.waitStable(5); s.systemCommand("x")
        }
        val live = FakeScreen()
        val replay = RunReplay(recording)
        val s = screenOf(replay)
        runBlocking {
            assertEquals(live.snapshot(), s.snapshot())
            assertEquals(ActionResult.Ok(), s.tapXY(1, 2))
            assertEquals(ActionResult.Ok(), s.typeText(null, null, "a"))
            assertEquals(live.listApps(), s.listApps())
            assertEquals(Pictures.mark(live.png!!), Pictures.mark(s.screenshotPng()!!))
            assertEquals(null, s.checkScreen())
            assertEquals(true, s.waitStable(5))
            assertEquals(null, s.systemCommand("x"))
        }
        replay.finish()
        assertTrue("tapXY" in mismatch { screenOf(RunReplay(recording)).tapXY(1, 3) })
    }
}
