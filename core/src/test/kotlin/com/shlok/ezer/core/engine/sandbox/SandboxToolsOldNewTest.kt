package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.engine.mcpclient.face
import com.shlok.ezer.core.engine.knowledge.ScriptEntry
import com.shlok.ezer.core.sandbox.CommandResult
import com.shlok.ezer.core.sandbox.FolderFiles
import com.shlok.ezer.core.sandbox.SandboxStatus
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.core.cap.sandbox.SandboxCapability as OldCapability

/** The commands, scripts, jobs, folders and sharing of the old and the new tools side by side. */
class SandboxToolsOldNewTest {
    private class Side(new: Boolean, sees: Boolean) {
        val box = TestBox()
        val news = ArrayList<String>()
        val task = TestTask(
            if (new) SandboxCapability(box, { "c" }, sees, SandboxNews({ news += "command $it" }, { news += "progress $it" }, { news += "preparing" }, { news += "script $it" }), true, 100_000)
            else OldCapability(box, { "c" }, sees, { news += "command $it" }, { news += "progress $it" }, { news += "preparing" }, { news += "script $it" }, true, 100_000),
            sees = sees,
        )

        /** A folder of its own: a link in a test never points at something real, because clearing up could follow it. */
        private val outside = Files.createTempDirectory("outside").toFile().also { File(it, "hosts").writeText("x") }

        /** Links first, and never through them. */
        fun clear() {
            for (dir in listOf(box.fake.root, outside)) Files.walk(dir.toPath()).use { all -> all.sorted(Comparator.reverseOrder()).forEach(Files::delete) }
        }

        init {
            File(box.dir, "a.txt").writeText("one\ntwo\n"); File(box.dir, "p.png").writeBytes(PNG); File(box.dir, "sub").mkdirs(); File(box.dir, "bin").writeBytes(byteArrayOf(0, 1))
            RandomAccessFile(File(box.dir, "big.bin"), "rw").use { it.setLength((100L shl 20) + 1) }
            RandomAccessFile(File(box.dir, "mid.txt"), "rw").use { it.setLength((1L shl 20) + 1) }
            File(box.dir, "large.png").writeBytes(PNG); RandomAccessFile(File(box.dir, "large.png"), "rw").use { it.setLength((5L shl 20) + 1) }
            Files.createSymbolicLink(File(box.dir, "ln").toPath(), File("a.txt").toPath()); Files.createSymbolicLink(File(box.dir, "out").toPath(), outside.toPath())
            for (s in listOf("scripts/a.py", "t.py", "i.py", "b.bash", "n.sh", "c.mjs")) File(box.fake.skillsDir, "skills/doc/$s").apply { parentFile.mkdirs(); writeText("x") }
            box.fake.manifests["skills/doc"] = listOf(
                ScriptEntry("scripts/a.py", true), ScriptEntry("n.sh", true, network = true), ScriptEntry("t.py", true), ScriptEntry("i.py", true, interpreter = "/x/py"), ScriptEntry("b.bash", true),
                ScriptEntry("c.mjs", true), ScriptEntry("no.py", false, reason = "missing x"), ScriptEntry("x.rb", true), ScriptEntry("gone.py", true),
            )
            box.fake.tampered += "skills/doc/t.py"
            box.folderFiles.files["/folders/x/y.txt"] = "héy\nyou".toByteArray(); box.folderFiles.files["/folders/x/b"] = byteArrayOf(0, 1)
        }

        fun told() = "news=$news runs=${box.fake.runs.map { "${it.workspace} ${it.argv} ${it.cwd?.ifEmpty { null }} ${it.timeoutMs}" }} opened=${box.opened} shared=${box.fake.shared.map { it.first.name + "/" + it.second }} ${box.fake.downloaded} " +
            "folders=${box.folderFiles.files.mapValues { String(it.value) }}"
    }

    private fun plain(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.filterKeys { it !in setOf("runtimeMs", "mtime") }.mapValues { plain(it.value) })
        is JsonArray -> JsonArray(e.map(::plain))
        else -> e
    }

    private val hash = FolderFiles.hash("héy\nyou".toByteArray())

    private val calls: List<Pair<String, String>> = listOf(
        "run_command" to """{"command":"ls  -l\nid","reason":"why"}""", "run_command" to """{"command":" "}""", "run_command" to """{"command":"${"x".repeat(300)}","timeoutSec":600}""", "run_command" to """{"command":"${"x".repeat(20_001)}"}""",
        "run_command" to """{"command":"x","timeoutSec":0}""", "run_command" to """{"command":"x","timeoutSec":601}""", "run_command" to """{"command":"x","cwd":"sub/../y"}""", "run_command" to """{"command":"x","cwd":"/workspace"}""", "run_command" to """{"command":"x","cwd":"/etc"}""",
        "run_command" to """{"command":"x","cwd":"/opt/ezer/skills/a"}""", "run_command" to """{"command":"x","other":1}""", "run_command" to "{}", "run_command" to """{"command":"srv","background":true,"cwd":"sub"}""",
        "run_bundled_script" to """{"source":"skills/doc","script":"scripts/a.py","args":["a b",""," x"]}""", "run_bundled_script" to """{"source":"/opt/ezer/skills/skills/doc/","script":"./scripts/a.py","timeoutSec":7}""",
        "run_bundled_script" to """{"source":"skills/doc","script":"t.py"}""", "run_bundled_script" to """{"source":"skills/doc","script":"i.py"}""", "run_bundled_script" to """{"source":"skills/doc","script":"b.bash"}""", "run_bundled_script" to """{"source":"skills/doc","script":"n.sh"}""",
        "run_bundled_script" to """{"source":"skills/doc","script":"c.mjs"}""", "run_bundled_script" to """{"source":"skills/doc","script":"no.py"}""", "run_bundled_script" to """{"source":"skills/doc","script":"x.rb"}""", "run_bundled_script" to """{"source":"skills/doc","script":"gone.py"}""",
        "run_bundled_script" to """{"source":"skills/doc","script":"../doc/scripts/a.py"}""", "run_bundled_script" to """{"source":"skills/doc","script":"../../a.py"}""", "run_bundled_script" to """{"source":"/workspace/x","script":"a.py"}""", "run_bundled_script" to """{"source":"/opt/ezer/skills","script":"a.py"}""",
        "run_bundled_script" to """{"source":"skills/none","script":"a.py"}""", "run_bundled_script" to """{"source":"skills/doc","script":"scripts/a.py","args":"x"}""", "run_bundled_script" to """{"source":"skills/doc","script":"scripts/a.py","args":[1]}""",
        "run_bundled_script" to """{"source":"skills/doc","script":"scripts/a.py","args":[${List(51) { "\"a\"" }.joinToString(",")}]}""",
        "job_status" to """{"jobId":"job9"}""", "job_output" to """{"jobId":"job9"}""", "job_stop" to """{"jobId":"job9"}""", "job_output" to "{}", "job_output" to """{"jobId":"job1","waitSec":31}""", "job_output" to """{"jobId":"job1","offset":-1}""",
        "read_file" to """{"path":"a.txt"}""", "read_file" to """{"path":"p.png"}""", "read_file" to """{"path":"large.png"}""", "read_file" to """{"path":"p.png","startLine":1}""",
        "read_file" to """{"path":"/folders/x/y.txt"}""", "read_file" to """{"path":"/folders/x/y.txt","offset":2,"limit":3}""", "read_file" to """{"path":"/folders/x/y.txt","offset":99}""", "read_file" to """{"path":"/folders/x/b"}""", "read_file" to """{"path":"/folders/x/no"}""", "read_file" to """{"path":"/folders/x/y.txt","startLine":2}""",
        "write_file" to """{"path":"n.txt","content":"hi"}""", "write_file" to """{"path":"n.txt","content":"  "}""", "write_file" to """{"path":"n.txt"}""", "write_file" to """{"path":"n.txt","content":5}""", "write_file" to """{"path":"/folders/x/y.txt","content":"new"}""",
        "write_file" to """{"path":"/folders/x/y.txt","content":"!","append":true,"expectedSha256":"$hash"}""", "write_file" to """{"path":"/folders/x/n.txt","content":"new"}""", "write_file" to """{"path":"/folders/download/y.txt","content":"new"}""", "write_file" to """{"path":"/folders/x/n2","content":"${"x".repeat(1_048_577)}"}""",
        "edit_file" to """{"path":"/folders/x/y.txt","old":"you","new":"me"}""", "edit_file" to """{"path":"/folders/x/y.txt","old":"zz","new":"me"}""", "edit_file" to """{"path":"/folders/x/y.txt","old":"me","new":"us","expectedSha256":"$hash"}""", "edit_file" to """{"path":"/folders/x/b","old":"a","new":"b"}""", "edit_file" to """{"path":"a.txt","old":"one","new":"1"}""",
        "edit_file" to """{"path":"a.txt","old":"","new":"1"}""", "search_files" to """{"pattern":"1|two"}""", "list_files" to """{"path":"sub"}""",
        "share_file" to """{"path":"a.txt"}""", "share_file" to """{"path":"a.txt","name":"b.md","download":true}""", "share_file" to """{"path":"nope"}""", "share_file" to """{"path":"ln"}""", "share_file" to """{"path":"out/hosts"}""", "share_file" to """{"path":"a.txt","name":" "}""", "share_file" to """{"path":"a.txt","name":"a/b"}""",
        "share_file" to """{"path":"a.txt","name":"${"n".repeat(190)}ä.txt"}""", "share_file" to """{"path":"a.txt","name":"${"n".repeat(201)}"}""", "share_file" to """{"path":"/opt/ezer/skills/x"}""", "share_file" to """{"path":"sub"}""", "share_file" to """{"path":"big.bin"}""", "share_file" to """{"path":"a.txt","folderPath":"/folders/x/s.txt"}""",
        "share_file" to """{"path":"bin","folderPath":"/folders/x/p"}""", "share_file" to """{"path":"mid.txt","folderPath":"/folders/x/p"}""", "share_file" to """{"path":"a.txt","folderPath":"/workspace/x"}""", "share_file" to """{"path":"a.txt","folderPath":"/folders/download/k"}""", "share_file" to """{"path":"a.txt","folderPath":"/folders/x/s.txt"}""",
        "view_image" to """{"path":"p.png"}""",
    )

    /** What may differ and why. Everything else has to be equal to the letter. */
    private fun intended(name: String, args: String, was: JsonObject, now: JsonObject): String? = when {
        was["error"] == JsonPrimitive("not_text") && now["error"] == JsonPrimitive("not_text") && "/folders/" !in args.substringAfter("folderPath", "") -> "words of not_text"
        name == "run_bundled_script" && ".rb" in args && was["error"] == now["error"] -> "the list of script kinds names .cjs too"
        name == "job_output" && "-1" in args && was["error"] == now["error"] -> "an offset has no upper end"
        else -> null
    }

    private fun compare(sees: Boolean, change: (Side) -> Unit = {}): List<String> = runBlocking {
        val old = Side(false, sees); val new = Side(true, sees)
        change(old); change(new)
        val wrong = ArrayList<String>()
        for ((name, args) in calls) {
            val (was, now) = listOf(old, new).map { it.task.run(name, args) }
            val (a, b) = listOf(was, now).map { plain(it.content).jsonObject }
            val given = Json.parseToJsonElement(args).jsonObject
            if (JsonObject(a - "status") != JsonObject(b - "status") && intended(name, args, a, b) == null) wrong += "$name ${args.take(150)}\n  old ${a.toString().take(600)}\n  new ${b.toString().take(600)}"
            fun side(s: Side, r: com.shlok.ezer.core.tool.ToolExecution) = s.task.tool(name).let { t -> "${t.observations(given, r, s.task.ctx.evidence)} ${t.logTarget(given, r, s.task.ctx)} images=${r.images.size} next=${r.followUpTools}" }
            if (side(old, was) != side(new, now)) wrong += "$name ${args.take(150)}\n  old ${side(old, was).take(500)}\n  new ${side(new, now).take(500)}"
        }
        if (old.told() != new.told()) wrong += "around the calls\n  old ${old.told()}\n  new ${new.told()}"
        for (s in listOf(old, new)) { s.task.capability.onTaskEnd(s.task.ctx); s.clear() }
        wrong
    }

    private fun same(wrong: List<String>) = assertTrue("${wrong.size} differences:\n" + wrong.joinToString("\n"), wrong.isEmpty())

    @Test fun theSameCallsGiveTheSameAnswers() = same(compare(sees = false))
    @Test fun aModelThatSeesGetsThePictures() = same(compare(sees = true))
    @Test fun withTheNetworkOn() = same(compare(false) { it.box.fake.status = SandboxStatus.Ready(true) })
    @Test fun whenLittleSpaceIsLeft() = same(compare(false) { it.box.fake.free = (500L shl 20) - 1 })
    @Test fun whenTheWorkspaceIsHalfFull() = same(compare(false) { it.box.fake.used = (2L shl 30) + 1 })
    @Test fun whenCommandsFail() = same(
        listOf(
            CommandResult(137, false, true, 9, "k", 0, true), CommandResult(124, true, false, 9, "", 0, false), CommandResult(1, true, true, 9, "both", 3, true), CommandResult(0, true, false, 9, "late", 0, true),
            CommandResult(0, false, false, 9, "x".repeat(16_000), 0, true), CommandResult(0, false, false, 9, "😀".repeat(9_000), 7, true),
        ).flatMap { r -> compare(false) { it.box.fake.next = { r } } },
    )

    @Test fun theToolsLookTheSame() {
        val (old, new) = listOf(Side(false, false), Side(true, false))
        assertEquals(old.task.capability.tools().map { it.name }, new.task.capability.tools().map { it.name })
        for ((a, b) in old.task.capability.tools() zip new.task.capability.tools()) assertEquals(face(a, JsonObject(emptyMap())), face(b, JsonObject(emptyMap())))
        for (s in listOf(old, new)) assertTrue("view_image" !in s.task.offered() && s.task.offered().size == 11)
        for (s in listOf(old, new)) s.clear()
    }

    @Test fun thePromptSaysTheSame() {
        val names = SandboxTools.all.map { it.name }.toSet()
        for (status in listOf(SandboxStatus.Ready(false), SandboxStatus.Ready(true), SandboxStatus.NotInstalled, SandboxStatus.Installing(40, "unpack"), SandboxStatus.Broken("bad"), SandboxStatus.Unsupported("cpu"))) for (workspace in listOf("c", "p:abc")) {
            val box = TestBox().also { it.fake.status = status }
            val old = OldCapability(box, { workspace }, false, {}, {}, {}, null, false, 1000); val new = SandboxCapability(box, { workspace })
            for (env in listOf(PromptEnv(names, false), PromptEnv(setOf("read_file"), true), PromptEnv(emptySet(), false), PromptEnv(names, false, open = emptySet()), PromptEnv(names, false, open = setOf("sandbox")))) assertEquals("$status $workspace", old.sections(env), new.sections(env))
            assertEquals(old.status(), new.status()); assertEquals(old.folds, new.folds); assertEquals(old.id, new.id); assertEquals(old.dynamicAvailability, new.dynamicAvailability)
            for (t in listOf("see /workspace/x", "/workspace", "/opt/ezer/skills/a", "")) assertEquals(old.preload(t), new.preload(t))
            assertEquals(old.scripts!!.offered(), new.scripts.offered()); assertEquals(runBlocking { old.scripts!!.ready() }, runBlocking { new.scripts.ready() })
            box.fake.manifests["s"] = listOf(ScriptEntry("a.py", true), ScriptEntry("b.sh", true, network = true), ScriptEntry("c.rb", true), ScriptEntry("d.py", false, reason = "why"))
            assertEquals(old.scripts!!.scripts("s"), new.scripts.scripts("s"))
            Files.walk(box.fake.root.toPath()).use { all -> all.sorted(Comparator.reverseOrder()).forEach(Files::delete) }
        }
    }

    private companion object {
        val PNG = byteArrayOf(-119, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0)
    }
}
