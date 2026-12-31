package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.argStr
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.okObj
import com.shlok.ezer.core.tool.str
import com.shlok.ezer.core.tool.strArray
import com.shlok.ezer.core.workspace.DEVICE_DOWNLOAD_ROOT
import com.shlok.ezer.core.workspace.DeviceFileEntry
import com.shlok.ezer.core.workspace.DeviceFileSearchQuery
import com.shlok.ezer.core.workspace.DeviceFilesPort
import com.shlok.ezer.core.workspace.SandboxError
import java.io.IOException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val DEVICE_FILES = "device_files"
private const val PATH_LENGTH = 4_096

/** The folders of the phone that the user opened for tasks, and Download. [workspace] is asked at each copy: a task can move to another one. */
internal class DeviceFilesCapability(val port: DeviceFilesPort, val workspace: () -> String) : Capability {
    override val id get() = DEVICE_FILES

    /** Access can be taken away during a task. Only [AgentTool.available] hides the tools then. */
    override val dynamicAvailability get() = true
    override fun status() = CapabilityStatus.Available
    override fun tools(): List<AgentTool> = DeviceFilesGroup.tools
    override fun sections(env: PromptEnv): List<String> =
        if (env.isOpen(id) && tools().any { it.name in env.offered }) listOf(env.gate(Prompts.capability(id))) else emptyList()

    override fun onTaskStart(ctx: ToolContext) { ctx[KEY] = this }

    companion object { val KEY = CapabilityKey<DeviceFilesCapability>("engine_device_files") }
}

internal object DeviceFilesGroup {
    val tools: List<AgentTool> = listOf(ListDeviceFiles, SearchDeviceFiles, CopyDeviceFile, DescribeDeviceFolder)
}

internal sealed class DeviceFilesTool(
    toolName: String, final override val verb: Verb, final override val risk: Risk, final override val label: String?, fields: Map<String, JsonObject>, required: List<String> = emptyList(),
) : AgentTool {
    final override val def = ToolDef(toolName, Prompts.tool(toolName), fields, required)
    final override val capability get() = DEVICE_FILES
    final override val offScreen get() = true
    override fun toString() = name
    final override fun available(ctx: ToolContext): Boolean = ctx[DeviceFilesCapability.KEY]?.port?.available == true
    final override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = o.argStr("path")

    /** Only what a file access can end with is told here. A wrong argument and a fault in the app have their own words, further up. */
    final override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution = try {
        run(a, ctx[DeviceFilesCapability.KEY]!!)
    } catch (e: SandboxError) {
        fail(e.code, e.message ?: e.code, e.recoverable)
    } catch (e: SecurityException) {
        fail("device_access_denied", "Device file access was denied.")
    } catch (e: IOException) {
        fail("device_file_io", "Could not access or copy the file.")
    }

    protected abstract suspend fun run(a: Args, files: DeviceFilesCapability): ToolExecution
    protected fun Args.path(name: String = "path"): String? = str(name, max = PATH_LENGTH)

    /** A file in an opened folder can be read right where it is, one in Download has to be copied first. An empty folder still takes files. */
    protected fun reading(paths: List<String>): List<Verb> =
        if (paths.any { it.startsWith("/folders/") && it != DEVICE_DOWNLOAD_ROOT && !it.startsWith("$DEVICE_DOWNLOAD_ROOT/") }) listOf(Verb.ReadFile) else emptyList()

    protected fun List<DeviceFileEntry>.told(withSize: Boolean = false, more: JsonObjectBuilder.(DeviceFileEntry) -> Unit = {}) = JsonArray(map { e ->
        buildJsonObject { put("name", e.name); put("path", e.path); put("isDirectory", e.isDirectory); if (withSize) e.size?.let { put("size", it) }; put("writable", e.writable); more(e) }
    })
}

private object ListDeviceFiles : DeviceFilesTool(
    "list_device_files", Verb.ListDeviceFiles, Risk.Read, "Browse device files",
    linkedMapOf(
        "path" to str("Directory identifier from a previous listing; omit to list accessible roots."),
        "cursor" to str("Cursor returned by the preceding listing."),
        "limit" to int("Maximum entries, 1-100 (default 100).", 1, 100),
    ),
) {
    override suspend fun run(a: Args, files: DeviceFilesCapability): ToolExecution {
        val path = a.path()
        val page = files.port.list(path, a.path("cursor"), a.int("limit", 1, 100) ?: 100)
        return ToolExecution(okObj {
            put("entries", page.entries.told(withSize = true) { e ->
                e.displayLocation?.let { put("displayLocation", it) }
                e.description?.let { put("description", it); put("readable", true); put("recursive", e.recursive) }
            })
            put("truncated", page.truncated)
            page.nextCursor?.let { put("nextCursor", it) }
        }, followUpTools = reading(page.entries.map { it.path } + listOfNotNull(path)))
    }
}

private object SearchDeviceFiles : DeviceFilesTool(
    "search_device_files", Verb.SearchDeviceFiles, Risk.Read, "Search device files",
    linkedMapOf(
        "path" to str("One listed directory. Omit both path and paths to search all local folders."),
        "paths" to strArray("Multiple listed directories, instead of path.", 64),
        "name" to str("Case-insensitive filename substring."), "extension" to str("File extension, with or without a leading dot."),
        "modified_after" to str("Inclusive Unix timestamp in milliseconds."), "modified_before" to str("Inclusive Unix timestamp in milliseconds."),
        "max_depth" to int("Maximum directory depth, 0-10 (default 3).", 0, 10),
        "max_entries" to int("Maximum visited entries, 1-5000 (default 1000).", 1, 5_000),
        "timeout_ms" to int("Time budget in milliseconds, 1-5000 (default 2000).", 1, 5_000),
    ),
) {
    override suspend fun run(a: Args, files: DeviceFilesCapability): ToolExecution {
        val path = a.path()
        val paths = if ((a.o["paths"] as? JsonArray)?.isEmpty() == true) emptyList() else a.strList("paths", 1, 64, PATH_LENGTH).orEmpty()
        if (path != null && paths.isNotEmpty()) wrong("Provide either path or paths, not both.")
        val after = a.moment("modified_after")
        val before = a.moment("modified_before")
        if (after != null && before != null && after > before) wrong("modified_after must not be later than modified_before.")
        val found = files.port.search(DeviceFileSearchQuery(
            path, a.str("name", max = 255), a.str("extension", max = 255), after, before,
            a.int("max_depth", 0, 10) ?: 3, a.int("max_entries", 1, 5_000) ?: 1_000, a.int("timeout_ms", 1, 5_000) ?: 2_000, paths = paths,
        ))
        return ToolExecution(buildJsonObject {
            // One folder that could not be read takes nothing from what the others gave.
            put("ok", found.failed.isEmpty() || found.searched.isNotEmpty() || found.entries.isNotEmpty())
            put("visited", found.visited)
            put("truncated", found.truncated)
            put("searched", JsonArray(found.searched.map(::JsonPrimitive)))
            put("skipped", JsonObject(found.skipped.mapValues { JsonPrimitive(it.value) }))
            put("failed", JsonObject(found.failed.mapValues { JsonPrimitive(it.value) }))
            found.reason?.let { put("reason", it) }
            put("entries", found.entries.told())
        }, followUpTools = reading(found.entries.map { it.path } + found.searched))
    }

    private fun Args.moment(name: String): Long? =
        str(name)?.let { given -> given.trim().toLongOrNull()?.takeIf { it >= 0 } ?: wrong("$name must be a time in milliseconds since 1970, like 1767225600000.") }

    private fun wrong(what: String): Nothing = throw SandboxError("invalid", what, true)
}

private object CopyDeviceFile : DeviceFilesTool(
    "copy_device_file", Verb.CopyDeviceFile, Risk.Write, "Copy device file", mapOf("path" to str("File path returned by a device folder listing or search.")), listOf("path"),
) {
    override val logged get() = true
    override val wideTarget get() = true
    override suspend fun run(a: Args, files: DeviceFilesCapability): ToolExecution {
        val copy = files.port.importFile(a.path()!!, files.workspace())
        return ToolExecution(okObj { put("path", copy.path); put("bytesCopied", copy.size) }, followUpTools = listOf(Verb.ReadFile))
    }
}

private object DescribeDeviceFolder : DeviceFilesTool(
    "update_device_directory_description", Verb.UpdateDeviceDirectoryDescription, Risk.Write, null,
    linkedMapOf("path" to str("Existing directory identifier."), "description" to str("Short directory description.")), listOf("path", "description"),
) {
    override suspend fun run(a: Args, files: DeviceFilesCapability): ToolExecution {
        val path = a.path()!!
        // An empty text takes the description away.
        val saved = files.port.updateDirectoryDescription(path, a.str("description", min = 0, max = 500)!!)
        return ToolExecution(okObj { put("path", path); put("description", saved) })
    }
}
