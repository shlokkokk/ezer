package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.engine.screen.sight.VisionService
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.sandbox.FolderFiles
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Concurrency
import com.shlok.ezer.core.tool.Entry
import com.shlok.ezer.core.engine.tool.EvidenceLog
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.workspace.SandboxError
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal object SandboxTools {
    val all: List<AgentTool> = listOf(
        RunCommandTool, RunScriptTool, ReadFileTool, WriteFileTool, EditFileTool, ListFilesTool, SearchFilesTool, ShareFileTool, ViewImageTool, JobStatusTool, JobOutputTool, JobStopTool,
    )
}

private val ToolContext.sandbox: SandboxCapability? get() = this[SandboxCapability.KEY]

internal sealed class SandboxTool(final override val def: ToolDef, final override val verb: Verb, final override val label: String, final override val risk: Risk) : AgentTool {
    final override val capability get() = SandboxCapability.ID
    final override val offScreen get() = true
    override val concurrency get() = if (risk == Risk.Read) Concurrency.ParallelSafe else Concurrency.Serial

    override fun available(ctx: ToolContext) = ctx.sandbox != null
    override fun offered(ctx: ToolContext) = available(ctx) && ctx.sandbox!!.session!!.supported

    protected abstract suspend fun work(a: Args, box: SandboxCapability, ctx: ToolContext): ToolExecution

    final override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val box = ctx.sandbox ?: return fail("sandbox_unavailable", "These tools are not part of this task.", recoverable = false)
        return try { work(a, box, ctx) } catch (e: SandboxError) { refusal(e) }
    }

    protected fun output(text: String, place: Place? = null) = listOf(Observation(ObsKind.Output, text, source = SandboxCapability.ID, place = place))
}

internal fun JsonObject.text(field: String): String? = (this[field] as? JsonPrimitive)?.contentOrNull

private fun Args.path(field: String = "path"): String = str(field, max = 4096)!!

/** Text that may be empty or only blanks, unlike [Args.str]. */
private fun Args.raw(field: String): String = (o[field] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw ArgError(field, "must be a string")

/** Files and outputs can be larger than an Int counts. */
private fun Args.position(field: String): Long {
    val number = number(field) ?: return 0
    if (number != Math.floor(number)) throw ArgError(field, "must be an integer")
    if (number < 0 || number > MAX_EXACT) throw ArgError(field, "must be 0 or more")
    return number.toLong()
}

private const val MAX_EXACT = 9.0e15

// Commands

internal object RunCommandTool : SandboxTool(runCommandDef, Verb.RunCommand, "Work with files", Risk.Write) {
    override val composite get() = true
    override val entry get() = Entry.Opens
    override val logged get() = true
    override val wideTarget get() = true

    override suspend fun work(a: Args, box: SandboxCapability, ctx: ToolContext): ToolExecution {
        val command = a.str("command", max = 20_000)!!
        val cwd = a.str("cwd", max = 1000)
        val timeoutSec = a.int("timeoutSec", 1, 600) ?: 60
        val commands = box.commands!!
        return if (a.bool("background", false)) commands.background(command, cwd) else commands.command(command, cwd, timeoutSec, commands.phone(ctx))
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = o.text("command")
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog) = ranAs("$name \"${o.text("command").orEmpty().takeWhole(200)}\"", o.text("command"), r)
}

/** [authored]: the words of the model itself. When an output repeats them, they prove nothing. */
private fun ranAs(label: String, authored: String?, r: ToolExecution): List<Observation> {
    val code = r.content.text("exitCode") ?: return emptyList()
    return listOf(Observation(ObsKind.Output, "Exit code $code:\n${r.content.text("output").orEmpty()}", source = SandboxCapability.ID, place = Place.command(label), authored = authored))
}

internal object RunScriptTool : SandboxTool(runBundledScriptDef, Verb.RunBundledScript, "Run built-in script", Risk.Write) {
    override val composite get() = true
    override val logged get() = true
    override val wideTarget get() = true

    override suspend fun work(a: Args, box: SandboxCapability, ctx: ToolContext): ToolExecution {
        val source = a.str("source", max = 300)!!
        val script = a.str("script", max = 500)!!
        val commands = box.commands!!
        return commands.script(source, script, arguments(a.o["args"]), a.int("timeoutSec", 1, 600) ?: 60, commands.phone(ctx))
    }

    private fun arguments(given: kotlinx.serialization.json.JsonElement?): List<String> {
        if (given == null || given is JsonNull) return emptyList()
        if (given !is JsonArray) throw ArgError("args", "must be an array of strings")
        if (given.size > MAX_ARGS) throw ArgError("args", "must have at most $MAX_ARGS items")
        return given.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString && p.content.length <= MAX_ARG }?.content ?: throw ArgError("args", "items must be strings up to $MAX_ARG characters") }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = "${o.text("source")}/${o.text("script")}"
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog) = ranAs("$name ${o.text("source")}/${o.text("script")}", o["args"]?.toString(), r)

    private const val MAX_ARGS = 50
    private const val MAX_ARG = 10_000
}

// Files

internal object ReadFileTool : SandboxTool(readFileDef, Verb.ReadFile, "Read file", Risk.Read) {
    override suspend fun work(a: Args, box: SandboxCapability, ctx: ToolContext): ToolExecution {
        val path = a.path()
        val offset = a.position("offset")
        val limit = a.int("limit", 1, 262_144) ?: 65_536
        val startLine = a.int("startLine", 1, Int.MAX_VALUE)
        val lineCount = a.int("lineCount", 1, 5000)
        val session = box.session!!
        val folders = box.folders!!
        val pictures = box.pictures!!
        return session.onFiles { workspace ->
            if (FolderFiles.owns(path)) return@onFiles folders.read(path, offset, limit)
            val place = FilePlaces(session.port, workspace).find(path)
            val picture = if (session.seesPictures) pictures.open(place, seen = true) else null
            val reader = TextReader(session.port.files)
            picture ?: if (startLine != null || lineCount != null) reader.lines(place, startLine ?: 1, lineCount ?: 200) else reader.bytes(place, offset, limit)
        }
    }

    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        val path = r.content.text("path")
        return if (r.content.isDone() && path != null && path !in log.writtenPaths) r.content.text("content")?.let { output(it, Place.file("$name $path")) }.orEmpty() else emptyList()
    }
}

internal object WriteFileTool : SandboxTool(writeFileDef, Verb.WriteFile, "Write file", Risk.Write) {
    override val logged get() = true
    override val wideTarget get() = true

    override suspend fun work(a: Args, box: SandboxCapability, ctx: ToolContext): ToolExecution {
        val path = a.path()
        val content = a.raw("content")
        if (content.toByteArray().size > MAX_BYTES && !FolderFiles.owns(path)) throw ArgError("content", "must be at most 1 MB")
        val append = a.bool("append", false)
        val expected = a.str("expectedSha256", max = 128)
        val session = box.session!!
        val folders = box.folders!!
        return session.onFiles { workspace ->
            if (FolderFiles.owns(path)) folders.write(path, content.toByteArray(), append, expected)
            else TextWriter(session.port, workspace).write(FilePlaces(session.port, workspace).find(path, forWrite = true), content, append, expected).hinted(session.sizeHint(workspace))
        }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = o.text("path")
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        if (!r.content.isDone()) return emptyList()
        r.content.text("path")?.let { log.writtenPaths += it }
        return output("$name wrote ${r.content.text("path")} (${r.content.text("bytesWritten")} bytes, file is now ${r.content.text("size")} bytes)")
    }

    private const val MAX_BYTES = 1 shl 20
}

internal object EditFileTool : SandboxTool(editFileDef, Verb.EditFile, "Edit file", Risk.Write) {
    override val logged get() = true
    override val wideTarget get() = true

    override suspend fun work(a: Args, box: SandboxCapability, ctx: ToolContext): ToolExecution {
        val path = a.path()
        val old = a.raw("old").ifEmpty { throw ArgError("old", "must not be empty") }
        val new = a.raw("new")
        val count = a.int("count", 1, 10_000) ?: 1
        val expected = a.str("expectedSha256", max = 128)
        val session = box.session!!
        val folders = box.folders!!
        return session.onFiles { workspace ->
            if (FolderFiles.owns(path)) folders.edit(path, old, new, count, expected)
            else TextWriter(session.port, workspace).edit(FilePlaces(session.port, workspace).find(path, forWrite = true), old, new, count, expected).hinted(session.sizeHint(workspace))
        }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = o.text("path")
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        if (!r.content.isDone()) return emptyList()
        r.content.text("path")?.let { log.writtenPaths += it }
        return output("$name changed ${r.content.text("path")} (${r.content.text("replacements")} replacements, file is now ${r.content.text("size")} bytes)")
    }
}

internal object ListFilesTool : SandboxTool(listFilesDef, Verb.ListFiles, "List files", Risk.Read) {
    override suspend fun work(a: Args, box: SandboxCapability, ctx: ToolContext): ToolExecution {
        val path = a.str("path", max = 4096) ?: "/workspace"
        val glob = a.str("glob", max = 300)
        val recursive = a.bool("recursive", false)
        val most = a.int("maxEntries", 1, 1000) ?: 200
        val session = box.session!!
        return session.onFiles { workspace -> FileFinder(session.port.files).list(FilePlaces(session.port, workspace).find(path), glob, recursive, most) }
    }
}

internal object SearchFilesTool : SandboxTool(searchFilesDef, Verb.SearchFiles, "Search files", Risk.Read) {
    override suspend fun work(a: Args, box: SandboxCapability, ctx: ToolContext): ToolExecution {
        val pattern = a.str("pattern", max = 1000)!!
        val path = a.str("path", max = 4096) ?: "/workspace"
        val glob = a.str("glob", max = 300)
        val session = box.session!!
        return session.onFiles { workspace -> FileFinder(session.port.files).search(FilePlaces(session.port, workspace).find(path), pattern, glob) }
    }

    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        if (!r.content.isDone()) return emptyList()
        val hits = (r.content["matches"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        return if (hits.isEmpty()) emptyList() else output(hits.joinToString("\n") { "${it.text("file")}:${it.text("line")}: ${it.text("text")}" }, Place.command("$name \"${o.text("pattern")}\""))
    }
}

internal object ShareFileTool : SandboxTool(shareFileDef, Verb.ShareFile, "Hand over file", Risk.Write) {
    override val logged get() = true
    override val wideTarget get() = true

    override suspend fun work(a: Args, box: SandboxCapability, ctx: ToolContext): ToolExecution {
        val path = a.path()
        val name = a.str("name", min = 0, max = 200)
        val download = a.bool("download", false)
        val folder = a.str("folderPath", max = 4096)
        val expected = a.str("expectedSha256", max = 128)
        val session = box.session!!
        val sharing = box.sharing!!
        return session.onFiles { workspace -> sharing.share(workspace, path, name, download, folder, expected) }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = o.text("path")
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        if (!r.content.isDone()) return emptyList()
        return output(r.content.text("savedAs")?.let { "$name saved to $it" } ?: "$name handed to the user: ${r.content.text("shown")}")
    }
}

internal object ViewImageTool : SandboxTool(viewImageDef, Verb.ViewImage, "View image", Risk.Read) {
    override fun offered(ctx: ToolContext) = super.offered(ctx) && ctx.config.vision != null

    override suspend fun work(a: Args, box: SandboxCapability, ctx: ToolContext): ToolExecution {
        val path = a.path()
        val question = a.str("question", max = 300)
        val vision = ctx.config.vision ?: return fail("vision_unavailable", "No vision model is configured; read the image another way.")
        val session = box.session!!
        val pictures = box.pictures!!
        val found = session.onFiles { workspace -> pictures.openOrRefuse(FilePlaces(session.port, workspace).find(path)) }
        if (!found.content.isDone()) return found
        return PictureFiles.describe(found, VisionService.of(vision), question)
    }
}

// Background commands

internal object JobStatusTool : SandboxTool(jobStatusDef, Verb.JobStatus, "Check background command", Risk.Read) {
    override suspend fun work(a: Args, box: SandboxCapability, ctx: ToolContext) = box.jobs!!.status(a.str("jobId", max = 100)?.trim())
}

internal object JobOutputTool : SandboxTool(jobOutputDef, Verb.JobOutput, "Read background output", Risk.Read) {
    override suspend fun work(a: Args, box: SandboxCapability, ctx: ToolContext): ToolExecution {
        val id = a.str("jobId", max = 100)!!.trim()
        box.session!!.jobs.view(id)
        return box.jobs!!.output(id, a.position("offset"), a.int("limit", 1, 65_536) ?: 16_384, a.int("waitSec", 0, 30) ?: 0)
    }

    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog) =
        if (!r.content.isDone()) emptyList() else r.content.text("output")?.ifEmpty { null }?.let { output(it, Place.command("$name ${r.content.text("jobId")}")) }.orEmpty()
}

internal object JobStopTool : SandboxTool(jobStopDef, Verb.JobStop, "Stop background command", Risk.Write) {
    override suspend fun work(a: Args, box: SandboxCapability, ctx: ToolContext) = box.jobs!!.stop(a.str("jobId", max = 100)!!.trim())
    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = o.text("jobId")
}
