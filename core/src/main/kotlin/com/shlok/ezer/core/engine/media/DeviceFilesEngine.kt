package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.cap.devicefiles.DEVICE_FILES
import com.shlok.ezer.core.cap.devicefiles.DeviceFilesPort
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ArgError
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.tool.str
import com.shlok.ezer.core.tool.strArray
import com.shlok.ezer.core.workspace.DEVICE_DOWNLOAD_ROOT
import com.shlok.ezer.core.workspace.DeviceFileSearchQuery
import com.shlok.ezer.core.workspace.SandboxError
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.IOException

internal class DeviceFilesState(
    val port: DeviceFilesPort,
    val workspace: () -> String,
)

internal class DeviceFilesCapability(
    private val port: DeviceFilesPort,
    private val workspace: () -> String,
) : Capability {
    constructor(port: DeviceFilesPort, workspace: String) : this(port, { workspace })

    override val id: String = DEVICE_FILES
    override val dynamicAvailability: Boolean = true

    // Repair point 17: status is always Available and tools() is always the full list; only available(ctx) hides them.
    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = DeviceFilesGroup.tools

    override fun sections(env: PromptEnv): List<String> =
        MediaShared.capabilitySections(id, tools().mapTo(mutableSetOf()) { it.name }, env)

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = DeviceFilesState(port, workspace)
    }

    companion object {
        val KEY = CapabilityKey<DeviceFilesState>("engine_device_files_state")
    }
}

private val listDeviceFilesDef = ToolDef(
    name = "list_device_files",
    description = Prompts.tool("list_device_files"),
    props = linkedMapOf(
        "path" to str("Directory identifier from a previous listing; omit to list accessible roots."),
        "cursor" to str("Cursor returned by the preceding listing."),
        "limit" to int("Maximum entries, 1-100 (default 100).", min = 1, max = 100),
    ),
)

private val searchDeviceFilesDef = ToolDef(
    name = "search_device_files",
    description = Prompts.tool("search_device_files"),
    props = linkedMapOf(
        "path" to str("One listed directory. Omit both path and paths to search all local folders."),
        "paths" to strArray("Multiple listed directories, instead of path.", max = 64),
        "name" to str("Case-insensitive filename substring."),
        "extension" to str("File extension, with or without a leading dot."),
        "modified_after" to str("Inclusive Unix timestamp in milliseconds."),
        "modified_before" to str("Inclusive Unix timestamp in milliseconds."),
        "max_depth" to int("Maximum directory depth, 0-10 (default 3).", min = 0, max = 10),
        "max_entries" to int("Maximum visited entries, 1-5000 (default 1000).", min = 1, max = 5000),
        "timeout_ms" to int("Time budget in milliseconds, 1-5000 (default 2000).", min = 1, max = 5000),
    ),
)

private val copyDeviceFileDef = ToolDef(
    name = "copy_device_file",
    description = Prompts.tool("copy_device_file"),
    props = linkedMapOf(
        "path" to str("File path returned by a device folder listing or search."),
    ),
    required = listOf("path"),
)

private val updateDirDescDef = ToolDef(
    name = "update_device_directory_description",
    description = Prompts.tool("update_device_directory_description"),
    props = linkedMapOf(
        "path" to str("Existing directory identifier."),
        "description" to str("Short directory description."),
    ),
    required = listOf("path", "description"),
)

private fun isNonDownloadGrantedFolder(path: String?): Boolean {
    val p = path?.trim()?.trimEnd('/').orEmpty()
    if (p.isEmpty() || !p.startsWith("/folders/")) return false
    return p != DEVICE_DOWNLOAD_ROOT && !p.startsWith("$DEVICE_DOWNLOAD_ROOT/")
}

private fun parseTimestampMs(args: Args, field: String): Long? {
    val el = args.o[field] ?: return null
    if (el is JsonNull) return null
    val p = el as? JsonPrimitive ?: throw SandboxInvalid("must be a string of milliseconds")
    if (!p.isString) throw SandboxInvalid("must be a string of milliseconds")
    val trimmed = p.content.trim()
    if (trimmed.isEmpty() || trimmed.length > 19 || !trimmed.all { it in '0'..'9' }) {
        throw SandboxInvalid("$field must be a non-negative integer timestamp string (up to 19 digits)")
    }
    return trimmed.toLongOrNull() ?: throw SandboxInvalid("$field is out of range")
}

private class SandboxInvalid(message: String) : Exception(message)

private fun mapDeviceFileError(e: Exception): ToolExecution = when (e) {
    is SandboxError -> fail(e.code, e.message ?: e.code, e.recoverable)
    is SandboxInvalid -> fail("invalid", e.message ?: "invalid arguments", true)
    is SecurityException -> fail("device_access_denied", e.message ?: "Permission denied for device folder.", false)
    is IOException -> fail("device_file_io", e.message ?: "Device file I/O failed.", true)
    else -> fail("device_file_io", e.message ?: "Device file operation failed.", true)
}

internal object ListDeviceFilesTool : AgentTool {
    override val def = listDeviceFilesDef
    override val verb = Verb.ListDeviceFiles
    override val capability = DEVICE_FILES
    override val offScreen = true
    override val risk = Risk.Read
    override val label: String = "Browse device files"

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        (o["path"] as? JsonPrimitive)?.contentOrNull

    override fun available(ctx: ToolContext): Boolean =
        ctx[DeviceFilesCapability.KEY]?.port?.available == true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[DeviceFilesCapability.KEY] ?: return fail("device_access_denied", "Device files unavailable.", false)
        if (!state.port.available) return fail("device_access_denied", "Device file access is unavailable.", false)
        val path = a.str("path", min = 1, max = 4096)
        val cursor = a.str("cursor", min = 1, max = 500)
        val limit = a.int("limit", 1, 100) ?: 100
        return try {
            val page = state.port.list(path, cursor, limit)
            val openReadFile = isNonDownloadGrantedFolder(path) || page.entries.any { isNonDownloadGrantedFolder(it.path) }
            ToolExecution(
                content = ok {
                    put(
                        "entries",
                        buildJsonArray {
                            for (e in page.entries) {
                                add(
                                    buildJsonObject {
                                        put("name", e.name)
                                        put("path", e.path)
                                        put("isDirectory", e.isDirectory)
                                        if (e.size != null) put("size", e.size)
                                        put("writable", e.writable)
                                        if (e.displayLocation != null) put("displayLocation", e.displayLocation)
                                        if (e.description != null) {
                                            put("description", e.description)
                                            put("readable", true)
                                            put("recursive", e.recursive)
                                        }
                                    },
                                )
                            }
                        },
                    )
                    put("truncated", page.truncated)
                    if (page.nextCursor != null) put("nextCursor", page.nextCursor)
                }.content,
                followUpTools = if (openReadFile) listOf(Verb.ReadFile) else emptyList(),
            )
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            mapDeviceFileError(e)
        }
    }
}

internal object SearchDeviceFilesTool : AgentTool {
    override val def = searchDeviceFilesDef
    override val verb = Verb.SearchDeviceFiles
    override val capability = DEVICE_FILES
    override val offScreen = true
    override val risk = Risk.Read
    override val label: String = "Search device files"

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        (o["path"] as? JsonPrimitive)?.contentOrNull

    override fun available(ctx: ToolContext): Boolean =
        ctx[DeviceFilesCapability.KEY]?.port?.available == true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[DeviceFilesCapability.KEY] ?: return fail("device_access_denied", "Device files unavailable.", false)
        if (!state.port.available) return fail("device_access_denied", "Device file access is unavailable.", false)
        return try {
            val path = a.str("path", min = 1, max = 4096)
            val paths = MediaShared.optionalStringList(a.o, "paths", maxItems = 64, itemMax = 4096).orEmpty()
            if (path != null && paths.isNotEmpty()) {
                return fail("invalid", "Provide either 'path' or 'paths', not both.", true)
            }
            val name = a.str("name", min = 1, max = 255)
            val extension = a.str("extension", min = 1, max = 255)
            val after = parseTimestampMs(a, "modified_after")
            val before = parseTimestampMs(a, "modified_before")
            if (after != null && before != null && after > before) {
                return fail("invalid", "modified_after must be less than or equal to modified_before.", true)
            }
            val maxDepth = a.int("max_depth", 0, 10) ?: 3
            val maxEntries = a.int("max_entries", 1, 5000) ?: 1000
            val timeoutMs = a.int("timeout_ms", 1, 5000) ?: 2000

            val res = state.port.search(
                DeviceFileSearchQuery(
                    path = path,
                    name = name,
                    extension = extension,
                    modifiedAfter = after,
                    modifiedBefore = before,
                    maxDepth = maxDepth,
                    maxEntries = maxEntries,
                    timeoutMs = timeoutMs,
                    paths = paths,
                ),
            )
            val anySucceeded = res.searched.isNotEmpty() || res.entries.isNotEmpty() || res.failed.isEmpty()
            val openReadFile = isNonDownloadGrantedFolder(path) ||
                paths.any(::isNonDownloadGrantedFolder) ||
                res.searched.any(::isNonDownloadGrantedFolder) ||
                res.entries.any { isNonDownloadGrantedFolder(it.path) }
            ToolExecution(
                content = ok {
                    put("ok", anySucceeded)
                    put("visited", res.visited)
                    put("truncated", res.truncated)
                    put("searched", buildJsonArray { res.searched.forEach { add(JsonPrimitive(it)) } })
                    put("skipped", buildJsonObject { res.skipped.forEach { (k, v) -> put(k, v) } })
                    put("failed", buildJsonObject { res.failed.forEach { (k, v) -> put(k, v) } })
                    if (res.reason != null) put("reason", res.reason)
                    put(
                        "entries",
                        buildJsonArray {
                            for (e in res.entries) {
                                add(
                                    buildJsonObject {
                                        put("name", e.name)
                                        put("path", e.path)
                                        put("isDirectory", e.isDirectory)
                                        put("writable", e.writable)
                                    },
                                )
                            }
                        },
                    )
                }.content,
                followUpTools = if (openReadFile) listOf(Verb.ReadFile) else emptyList(),
            )
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            mapDeviceFileError(e)
        }
    }
}

internal object CopyDeviceFileTool : AgentTool {
    override val def = copyDeviceFileDef
    override val verb = Verb.CopyDeviceFile
    override val capability = DEVICE_FILES
    override val offScreen = true
    override val risk = Risk.Write
    override val logged: Boolean = true
    override val wideTarget: Boolean = true
    override val label: String = "Copy device file"

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        (o["path"] as? JsonPrimitive)?.contentOrNull

    override fun available(ctx: ToolContext): Boolean =
        ctx[DeviceFilesCapability.KEY]?.port?.available == true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[DeviceFilesCapability.KEY] ?: return fail("device_access_denied", "Device files unavailable.", false)
        if (!state.port.available) return fail("device_access_denied", "Device file access is unavailable.", false)
        val path = a.str("path", min = 1, max = 4096)!!
        return try {
            // Repair point 15: query workspace dynamically at copy time.
            val imported = state.port.importFile(path, state.workspace())
            ToolExecution(
                content = ok {
                    put("path", imported.path)
                    put("bytesCopied", imported.size)
                }.content,
                followUpTools = listOf(Verb.ReadFile),
            )
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            mapDeviceFileError(e)
        }
    }
}

internal object UpdateDeviceDirectoryDescriptionTool : AgentTool {
    override val def = updateDirDescDef
    override val verb = Verb.UpdateDeviceDirectoryDescription
    override val capability = DEVICE_FILES
    override val offScreen = true
    override val risk = Risk.Write
    override val logged: Boolean = false

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        (o["path"] as? JsonPrimitive)?.contentOrNull

    override fun available(ctx: ToolContext): Boolean =
        ctx[DeviceFilesCapability.KEY]?.port?.available == true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[DeviceFilesCapability.KEY] ?: return fail("device_access_denied", "Device files unavailable.", false)
        if (!state.port.available) return fail("device_access_denied", "Device file access is unavailable.", false)
        val path = a.str("path", min = 1, max = 4096)!!
        val el = a.o["description"] as? JsonPrimitive ?: throw ArgError("description", "required")
        if (!el.isString) throw ArgError("description", "must be a string")
        val desc = el.content
        if (desc.length > 500) throw ArgError("description", "must be at most 500 characters")
        return try {
            val updated = state.port.updateDirectoryDescription(path, desc)
            ok {
                put("path", path)
                put("description", updated)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            mapDeviceFileError(e)
        }
    }
}

internal object DeviceFilesGroup {
    val tools: List<AgentTool> = listOf(
        ListDeviceFilesTool,
        SearchDeviceFilesTool,
        CopyDeviceFileTool,
        UpdateDeviceDirectoryDescriptionTool,
    )
}
