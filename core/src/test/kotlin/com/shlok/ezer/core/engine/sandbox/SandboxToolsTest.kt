package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.sandbox.CommandResult
import com.shlok.ezer.core.sandbox.SandboxPort
import com.shlok.ezer.core.sandbox.SandboxStatus
import com.shlok.ezer.core.screen.vision.ImageOps
import com.shlok.ezer.core.screen.vision.JvmTestImageOps
import com.shlok.ezer.core.screen.vision.VisionService
import com.shlok.ezer.core.engine.tool.EvidenceLog
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.workspace.SandboxError
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SandboxToolsTest {
    private val box = TestBox()
    private val news = ArrayList<String>()
    private fun task(sees: Boolean = false, vision: ChatModel? = null, port: SandboxPort = box, folders: Boolean = true, waitMs: Long = 50) = TestTask(
        SandboxCapability(port, { "c" }, sees, SandboxNews({ news += it }, preparing = { news += "preparing" }), folders, waitMs = waitMs), vision?.let { VisionService(it, Ops) }, sees,
    )

    private operator fun ToolExecution.get(field: String) = content.text(field)

    /** Never through a link. */
    @After fun clean() { Files.walk(box.fake.root.toPath()).use { all -> all.sorted(Comparator.reverseOrder()).forEach(Files::delete) } }

    private suspend fun until(what: suspend () -> Boolean) {
        repeat(300) { if (what()) return; kotlinx.coroutines.delay(10) }
        throw AssertionError("did not happen")
    }

    @Test fun aJobIsStartedReadAndStopped() = runBlocking {
        box.jobEnds = false
        val task = task()
        val started = task.run("run_command", """{"command":"serve","background":true,"cwd":"/workspace/sub"}""")
        assertEquals("job1", started["jobId"]); assertEquals("running", started["status"])
        assertTrue(box.opened.single(), box.opened.single().startsWith("c [/bin/sh, -lc, serve] sub "))
        until { task.run("job_output", """{"jobId":" job1 "}""")["output"] == "hello\nworld" }
        val rest = task.run("job_output", """{"jobId":"job1","offset":6}""")
        assertEquals("world", rest["output"]); assertEquals("11", rest["nextOffset"])
        assertEquals("job_output job1", task.tool("job_output").observations(JsonObject(emptyMap()), rest, EvidenceLog()).single().place!!.name)
        assertEquals("running", task.run("job_status", "{}").content["jobs"]!!.let { it as JsonArray }.single().jsonObject.text("status"))
        assertEquals("stopped", task.run("job_stop", """{"jobId":"job1"}""")["status"])
    }

    @Test fun aJobThatEndedSaysHow() = runBlocking {
        val task = task()
        task.run("run_command", """{"command":"${"x".repeat(499)}😀","background":true}""")
        until { task.run("job_status", """{"jobId":"job1"}""")["exitCode"] == "3" }
        assertEquals("x".repeat(499) + "…", task.run("job_status", """{"jobId":"job1"}""")["command"])
        until { task.run("job_output", """{"jobId":"job1","offset":11}""")["eof"] == "true" }
        assertTrue("an empty piece proves nothing", task.tool("job_output").observations(JsonObject(emptyMap()), task.run("job_output", """{"jobId":"job1","offset":11}"""), EvidenceLog()).isEmpty())
    }

    @Test fun offsetsGoBeyondWhatAnIntCounts() = runBlocking {
        val task = task()
        task.run("run_command", """{"command":"x","background":true}""")
        val far = task.run("job_output", """{"jobId":"job1","offset":5000000000}""")
        assertEquals("true", far["ok"]); assertEquals("5000000000", far["offset"])
        for (bad in listOf("-1", "1.5", "1e300", "\"x\"", "true")) assertEquals(bad, "invalid_arguments", task.run("job_output", """{"jobId":"job1","offset":$bad}""")["error"])
        File(box.dir, "a").writeText("abc")
        assertEquals("true", task.run("read_file", """{"path":"a","offset":5000000000}""")["eof"])
    }

    @Test fun theEndOfTheTaskEndsItsJobs() = runBlocking {
        box.jobEnds = false
        val task = task()
        task.run("run_command", """{"command":"x","background":true}""")
        task.capability.onTaskEnd(task.ctx)
        until { box.processes.single().awaitExit(1) != null }
    }

    @Test fun jobsAreSeenAndStoppedWhileTheSandboxIsNotReady() = runBlocking {
        box.jobEnds = false
        val task = task()
        task.run("run_command", """{"command":"x","background":true}""")
        box.fake.status = SandboxStatus.Broken("bad")
        assertEquals("running", task.run("job_status", """{"jobId":"job1"}""")["status"])
        assertEquals("stopped", task.run("job_stop", """{"jobId":"job1"}""")["status"])
        assertEquals("sandbox_unavailable", task.run("run_command", """{"command":"x"}""")["error"])
    }

    @Test fun aDeviceWithoutBackgroundCommandsSaysSo() = runBlocking {
        val port = object : SandboxPort by box {
            override suspend fun openProcess(workspace: String, argv: List<String>, cwd: String?, environment: Map<String, String>, maxSeconds: Int) = throw SandboxError("sandbox_stdio_unsupported", "x", false)
        }
        val said = task(port = port).run("run_command", """{"command":"x","background":true}""")
        assertEquals("background_unsupported", said["error"]); assertEquals("true", said["recoverable"])
    }

    @Test fun scriptsReachOnlyTheToolsMeantForThem() = runBlocking {
        val task = task()
        task.run("run_command", """{"command":"x"}""")
        val phone = box.fake.phoneHandler!!
        val args = buildJsonObject { put("a", 1) }
        assertEquals("phone_type_text", phone.call("type", args).text("did"))
        assertEquals("phone_tap", phone.call("phone_tap", args).text("did"))
        for (no in listOf("screenshot", "run_command", "web_read", "", "phone_", "nope")) phone.call(no, args).let { assertEquals(no, "unknown_phone_command", it.text("error")); assertTrue(no in it.text("message")!!) }
        assertEquals(listOf("call7.phone1 phone_type_text {\"a\":1}", "call7.phone2 phone_tap {\"a\":1}"), task.phoneCalls)
        task.ctx.sub = null
        task.run("run_command", """{"command":"x"}""")
        assertNull(box.fake.phoneHandler)
    }

    @Test fun aPictureIsDescribedByTheVisionModel() = runBlocking {
        val png = byteArrayOf(-119, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1)
        File(box.dir, "p.jpg").writeBytes(png)
        val model = FakeModel(says("a grey square"), ModelError.QuotaExceeded())
        val task = task(vision = model)
        assertTrue("view_image" in task.offered())
        val seen = task.run("view_image", """{"path":"p.jpg","question":"What is it?"}""")
        assertEquals(listOf("true", "/workspace/p.jpg", "image/png", "a grey square"), listOf("ok", "path", "type", "seen").map { seen[it] })
        assertTrue(seen.images.isEmpty())
        assertEquals("vision_failed", task.run("view_image", """{"path":"p.jpg"}""")["error"])
        assertEquals("not_text", task.run("view_image", """{"path":"nope/../n.txt"}""".also { File(box.dir, "n.txt").writeText("hi") })["error"])
        assertEquals("file_not_found", task.run("view_image", """{"path":"gone.png"}""")["error"])
        assertEquals("vision_unavailable", task().run("view_image", """{"path":"p.jpg"}""")["error"])
        assertTrue("view_image" in task(sees = true, vision = model).offered())
    }

    @Test fun aBrokenPictureIsNotSentToTheModel() = runBlocking {
        File(box.dir, "b.png").writeBytes(byteArrayOf(-119, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0))
        val model = FakeModel(says("made up"))
        assertEquals("vision_failed", task(vision = model).run("view_image", """{"path":"b.png"}""")["error"])
        assertEquals("made up", VisionService(model, JvmTestImageOps).ask("s", "t", listOf(JvmTestImageOps.encode(4, 4) { _, _ -> 1 })))
    }

    @Test fun anOutputThatCannotBeSavedDoesNotHideThatTheCommandRan() = runBlocking {
        box.fake.next = { CommandResult(0, false, false, 1, "x".repeat(20_000), 0, false) }
        for (error in listOf(IOException("disk"), SandboxError("storage_low", "full", true))) {
            val port = object : SandboxPort by box { override fun saveOutput(workspace: String, text: String): String = throw error }
            val said = task(port = port).run("run_command", """{"command":"x"}""")
            assertEquals("true", said["ok"]); assertNull(said["fullOutputPath"]); assertTrue("could not be saved" in said["hint"]!!)
        }
    }

    @Test fun nothingHappensBeforeTheSandboxIsReady() = runBlocking {
        box.fake.status = SandboxStatus.NotInstalled
        val port = object : SandboxPort by box { override suspend fun awaitReady(timeoutMs: Long) = SandboxStatus.Installing(40, "unpack") }
        val said = task(port = port).run("run_command", """{"command":"x"}""")
        assertEquals("sandbox_unavailable", said["error"]); assertTrue("installing, 40%" in said["message"]!!)
        assertEquals(listOf("preparing"), news); assertTrue(box.fake.runs.isEmpty())
        box.fake.status = SandboxStatus.Unsupported("cpu")
        assertTrue(task().offered().isEmpty())
        assertEquals("false", task().run("read_file", """{"path":"a"}""")["recoverable"])
    }

    @Test fun aChangeOfTheNetworkIsToldOnce() = runBlocking {
        val task = task()
        suspend fun note() = task.run("list_files", "{}")["networkNote"]
        assertNull(note()); assertNull(note())
        box.fake.status = SandboxStatus.Ready(true)
        assertTrue("turned on" in note()!!); assertNull(note())
        box.fake.status = SandboxStatus.Ready(false)
        assertTrue("turned off" in note()!!)
    }

    @Test fun foldersStayClosedWhenTheTaskMayNotUseThem() = runBlocking {
        box.folderFiles.files["/folders/x/a"] = "secret".toByteArray()
        val task = task(folders = false)
        for ((tool, args) in listOf("read_file" to """{"path":"/folders/x/a"}""", "write_file" to """{"path":"/folders/x/a","content":"b"}""", "edit_file" to """{"path":"/folders/x/a","old":"s","new":"b"}""")) assertEquals("folder_access_denied", task.run(tool, args)["error"])
        assertEquals("secret", String(box.folderFiles.files["/folders/x/a"]!!))
        for (bad in listOf("/folders/x/../y", "/folders/x//a")) assertEquals(bad, "false", task().run("read_file", """{"path":"$bad"}""")["ok"])
    }

    @Test fun aScreenshotIsANewFileOrNothing() = runBlocking {
        val files = ScreenshotFiles(box) { "c" }
        suspend fun code(path: String, size: Int = 3) = try { files.save(path, ByteArray(size)); null } catch (e: SandboxError) { e.code }
        assertEquals("/workspace/s/a.PNG", files.save("s/a.PNG", ByteArray(700_000) { it.toByte() }))
        assertArrayEquals(ByteArray(700_000) { it.toByte() }, File(box.dir, "s/a.PNG").readBytes())
        assertEquals("file_exists", code("s/a.PNG")); assertEquals("invalid_arguments", code("a.jpg")); assertEquals("path_outside_workspace", code("/opt/ezer/skills/a.png")); assertEquals("file_too_large", code("big.png", (20 shl 20) + 1))
        Files.createSymbolicLink(File(box.dir, "l").toPath(), Files.createTempDirectory("outside"))
        assertTrue(code("l/a.png") != null)
        box.fake.free = (500L shl 20) + 2
        assertEquals("storage_low", code("n.png"))
        assertFalse(File(box.dir, "n.png").exists())
    }

    @Test fun aCancelledScreenshotLeavesNoHalfFile() = runBlocking {
        val job = Job()
        val files = ScreenshotFiles(object : SandboxPort by box { override fun workspaceBytes(workspace: String): Long { job.cancel(); return 0 } }) { "c" }
        val got = runCatching { async(job) { files.save("a.png", ByteArray(10)) }.await() }
        assertTrue(got.exceptionOrNull() is CancellationException)
        assertFalse(File(box.dir, "a.png").exists())
    }

    /** A picture ends with 1 when it is whole. */
    private object Ops : ImageOps by JvmTestImageOps {
        override fun toJpeg(img: ByteArray, maxSide: Int, quality: Int): ByteArray = if (img.last() == 1.toByte()) JvmTestImageOps.encode(8, 8) { _, _ -> 1 } else throw IllegalArgumentException("broken")
    }

    private fun says(text: String) = ModelReply(listOf(Part.Text(text)), StopReason.EndTurn, null)
}
