package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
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
import com.shlok.ezer.core.workspace.DeviceFileImport
import com.shlok.ezer.core.workspace.DeviceFilePage
import com.shlok.ezer.core.workspace.DeviceFileSearchQuery
import com.shlok.ezer.core.workspace.DeviceFileSearchResult
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException

const val DEVICE_FILES = "device_files"

interface DeviceFilesPort {
    val available: Boolean get() = true
    suspend fun list(path: String?, cursor: String?, limit: Int): DeviceFilePage
    suspend fun importFile(path: String, workspace: String): DeviceFileImport
    suspend fun search(query: DeviceFileSearchQuery): DeviceFileSearchResult
    suspend fun updateDirectoryDescription(path: String, description: String): String {
        throw DeviceFilePortException("unsupported", "Directory descriptions are not supported.")
    }
}

class DeviceFilePortException(val code: String, message: String) : Exception(message)

internal class DeviceFilesState(
    val port: DeviceFilesPort,
    val workspace: String,
)

internal class DeviceFilesCapability(
    private val port: DeviceFilesPort,
    private val workspace: String,
) : Capability {
    override val id: String = DEVICE_FILES
    override val dynamicAvailability: Boolean = true

    override fun status(): CapabilityStatus =
        if (port.available) CapabilityStatus.Available
        else CapabilityStatus.Unavailable("device_access_denied")

    override fun tools(): List<AgentTool> =
        if (port.available) DeviceFilesGroup.tools else emptyList()

    override fun sections(env: PromptEnv): List<String> = emptyList()

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = DeviceFilesState(port, workspace)
    }

    companion object {
        val KEY = CapabilityKey<DeviceFilesState>("engine_device_files_state")
    }
}

private val listDeviceFilesDef = ToolDef(
    name = "list_device_files",
    description = "List granted device folders or files inside a granted folder.",
    props = mapOf(
        "path" to str("Optional granted folder path (omit to list roots)."),
        "cursor" to str("Optional pagination cursor."),
        "limit" to int("Page size (1-100, default 100).", min = 1, max = 100),
    ),
)

private val searchDeviceFilesDef = ToolDef(
    name = "search_device_files",
    description = "Search files inside granted device folders.",
    props = mapOf(
        "path" to str("Single granted folder path to search."),
        "paths" to strArray("Up to 64 granted folder paths to search.", max = 64),
        "name" to str("Substring match on filename (max 255 chars)."),
        "extension" to str("Optional file extension filter."),
        "modified_after" to str("Epoch ms as string."),
        "modified_before" to str("Epoch ms as string."),
        "max_depth" to int("Search depth (0-10, default 3).", min = 0, max = 10),
        "max_entries" to int("Max entries to visit (1-5000, default 1000).", min = 1, max = 5000),
        "timeout_ms" to int("Timeout in ms (1-5000, default 2000).", min = 1, max = 5000),
    ),
)

private val copyDeviceFileDef = ToolDef(
    name = "copy_device_file",
    description = "Copy a regular file from a granted device folder into /workspace/.",
    props = mapOf("path" to str("Granted device file path.")),
    required = listOf("path"),
)

private val updateDirDescDef = ToolDef(
    name = "update_device_directory_description",
    description = "Update or clear the description of a granted device folder.",
    props = mapOf(
        "path" to str("Granted device folder path."),
        "description" to str("New description (0-500 chars; empty string clears it)."),
    ),
    required = listOf("path", "description"),
)

private fun parseEpochMsString(args: Args, field: String): Long? {
    val el = args.o[field] ?: return null
    if (el is JsonNull) return null
    val p = el as? JsonPrimitive ?: throw ArgError(field, "must be a string of milliseconds")
    if (!p.isString) throw ArgError(field, "must be a string of milliseconds")
    val trimmed = p.content.trim()
    if (trimmed.isEmpty()) throw ArgError(field, "must not be blank")
    return trimmed.toLongOrNull() ?: throw ArgError(field, "must be a valid integer timestamp string")
}

private fun mapDeviceFileError(e: Exception): ToolExecution = when (e) {
    is DeviceFilePortException -> fail(e.code, e.message ?: "Device file error.", true)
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

    override fun available(ctx: ToolContext): Boolean =
        ctx[DeviceFilesCapability.KEY]?.port?.available == true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[DeviceFilesCapability.KEY] ?: return fail("device_access_denied", "Device files unavailable.", false)
        if (!state.port.available) return fail("device_access_denied", "Device file access is unavailable.", false)
        val path = a.str("path", min = 1, max = 500)
        val cursor = a.str("cursor", min = 1, max = 500)
        val limit = a.int("limit", 1, 100) ?: 100
        return try {
            val page = state.port.list(path, cursor, limit)
            ok {
                put(
                    "entries",
                    buildJsonArray {
                        for (e in page.entries) {
                            add(
                                buildJsonObject {
                                    // Never expose internal `e.identity` to the model.
                                    put("name", e.name)
                                    put("path", e.path)
                                    put("isDirectory", e.isDirectory)
                                    if (e.size != null) put("size", e.size)
                                    put("writable", e.writable)
                                    if (e.displayLocation != null) put("displayLocation", e.displayLocation)
                                    if (e.description != null) {
                                        put("description", e.description)
                                        put("recursive", e.recursive)
                                    }
                                },
                            )
                        }
                    },
                )
                put("truncated", page.truncated)
                if (page.nextCursor != null) put("nextCursor", page.nextCursor)
            }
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

    override fun available(ctx: ToolContext): Boolean =
        ctx[DeviceFilesCapability.KEY]?.port?.available == true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[DeviceFilesCapability.KEY] ?: return fail("device_access_denied", "Device files unavailable.", false)
        if (!state.port.available) return fail("device_access_denied", "Device file access is unavailable.", false)
        val path = a.str("path", min = 1, max = 500)
        val paths = MediaShared.optionalStringList(a.o, "paths", maxItems = 64, itemMax = 500).orEmpty()
        if (path != null && paths.isNotEmpty()) {
            return fail("invalid", "Provide either 'path' or 'paths', not both.", true)
        }
        val name = a.str("name", min = 1, max = 255)
        val extension = a.str("extension", min = 1, max = 32)
        val after = parseEpochMsString(a, "modified_after")
        val before = parseEpochMsString(a, "modified_before")
        if (after != null && before != null && after > before) {
            return fail("invalid", "modified_after must be less than or equal to modified_before.", true)
        }
        val maxDepth = a.int("max_depth", 0, 10) ?: 3
        val maxEntries = a.int("max_entries", 1, 5000) ?: 1000
        val timeoutMs = a.int("timeout_ms", 1, 5000) ?: 2000

        return try {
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
            // Report ok=true if at least one folder succeeded or results were found (spec K.9 fix).
            val anySucceeded = res.searched.isNotEmpty() || res.entries.isNotEmpty() || res.failed.isEmpty()
            ok {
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
                                    // Never expose internal `e.identity`.
                                    put("name", e.name)
                                    put("path", e.path)
                                    put("isDirectory", e.isDirectory)
                                    put("writable", e.writable)
                                },
                            )
                        }
                    },
                )
            }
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

    override fun available(ctx: ToolContext): Boolean =
        ctx[DeviceFilesCapability.KEY]?.port?.available == true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[DeviceFilesCapability.KEY] ?: return fail("device_access_denied", "Device files unavailable.", false)
        if (!state.port.available) return fail("device_access_denied", "Device file access is unavailable.", false)
        val path = a.str("path", min = 1, max = 500)!!
        return try {
            val imported = state.port.importFile(path, state.workspace)
            ok {
                put("path", imported.path)
                put("bytesCopied", imported.size)
            }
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

    override fun available(ctx: ToolContext): Boolean =
        ctx[DeviceFilesCapability.KEY]?.port?.available == true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[DeviceFilesCapability.KEY] ?: return fail("device_access_denied", "Device files unavailable.", false)
        if (!state.port.available) return fail("device_access_denied", "Device file access is unavailable.", false)
        val path = a.str("path", min = 1, max = 500)!!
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
