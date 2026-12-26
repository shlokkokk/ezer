package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.FileChange
import com.shlok.ezer.core.miniapp.InstallResult
import com.shlok.ezer.core.miniapp.MiniAppPackage
import com.shlok.ezer.core.miniapp.MiniAppPort
import com.shlok.ezer.core.miniapp.PackageContent
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.SaveRequest
import com.shlok.ezer.core.prompt.Feedback
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayInputStream
import java.util.Base64

class MiniAppTools(
    private val port: MiniAppPort,
    private val install: (suspend (PackageContent) -> InstallResult)? = null,
) {
    val tools: List<RemoteTool> = buildList {
        add(RemoteTool(LIST, "List installed mini apps.", schema(emptySet()), readOnly = true))
        add(RemoteTool(QUERY, "Run a read-only query on a mini app.", schema(setOf("id", "action", "sql", "params"), listOf("id")), readOnly = true))
        add(RemoteTool(RUN, "Run an action on a mini app.", schema(setOf("id", "action", "params"), listOf("id", "action")), readOnly = false))
        add(RemoteTool(AUTHORING, "Load mini app authoring guide and examples.", schema(emptySet()), readOnly = true))
        add(RemoteTool(OPEN, "Read a mini app card or file.", schema(setOf("id", "path"), listOf("id")), readOnly = true))
        add(RemoteTool(SAVE, "Create or update a mini app.", schema(setOf("id", "base_version", "manifest", "manifest_patch", "files", "note", "confirm_destructive"), listOf("note")), readOnly = false))
        if (install != null) {
            add(RemoteTool(IMPORT, "Import a base64-encoded mini app package.", schema(setOf("package"), listOf("package")), readOnly = false))
        }
    }

    suspend fun call(name: String, args: JsonObject): JsonObject = when (name) {
        LIST -> {
            val apps = port.list().take(MAX_ITEMS)
            buildJsonObject {
                put("apps", buildJsonArray {
                    for (a in apps) {
                        add(buildJsonObject {
                            put("id", a.id)
                            put("name", a.name)
                            put("for_ezer", a.forEzer)
                            put("foreign", a.foreign)
                        })
                    }
                })
            }
        }
        QUERY -> {
            val id = requireStr(args, "id", MAX_ID)
            val action = optStr(args, "action", MAX_ACTION)
            val sql = optStr(args, "sql", MAX_SQL)
            if ((action == null) == (sql == null)) {
                throw RemoteToolError("Specify exactly one of action or sql")
            }
            val params = (args["params"] as? JsonObject) ?: JsonObject(emptyMap())
            renderAction(port.query(id, action, sql, params, forModel = true))
        }
        RUN -> {
            val id = requireStr(args, "id", MAX_ID)
            val action = requireStr(args, "action", MAX_ACTION)
            val params = (args["params"] as? JsonObject) ?: JsonObject(emptyMap())
            renderAction(port.run(id, action, params, source = SOURCE, allowAsk = false))
        }
        AUTHORING -> {
            val guide = resource("skills/miniapp-authoring/SKILL.md") ?: ""
            val names = (EXAMPLE_FILES + EXAMPLE_RE.findAll(guide).map { it.value }).toSortedSet()
            val examples = buildJsonObject {
                for (ex in names) {
                    resource("skills/miniapp-authoring/$ex")?.let { put(ex, it) }
                }
            }
            buildJsonObject {
                put("guide", guide)
                if (examples.isNotEmpty()) put("examples", examples)
            }
        }
        OPEN -> {
            val id = requireStr(args, "id", MAX_ID)
            val path = optStr(args, "path", MAX_PATH)
            if (path == null) {
                val card = port.card(id) ?: throw RemoteToolError("Mini app not found: $id")
                buildJsonObject { put("id", id); put("card", card) }
            } else {
                val content = port.file(id, path)
                    ?: throw RemoteToolError(Feedback.format("miniapp.no_file", "id" to id, "path" to path))
                buildJsonObject { put("id", id); put("path", path); put("content", content) }
            }
        }
        SAVE -> save(args)
        IMPORT -> importPackage(args)
        else -> throw RemoteToolError("Unknown tool: $name")
    }

    private suspend fun save(args: JsonObject): JsonObject {
        val id = optStr(args, "id", MAX_ID)
        val note = requireStr(args, "note", MAX_NOTE)
        val baseVersion = (args["base_version"] as? JsonPrimitive)?.intOrNull
        if (baseVersion != null && baseVersion < 1) {
            throw RemoteToolError("base_version must be >= 1")
        }
        val confirm = (args["confirm_destructive"] as? JsonPrimitive)?.booleanOrNull ?: false
        val manifest = if ("manifest" in args) {
            args["manifest"] as? JsonObject ?: throw RemoteToolError("manifest must be a JSON object")
        } else {
            null
        }
        val patch = args["manifest_patch"] as? JsonArray
        val files = parseFiles(args["files"] as? JsonArray)
        val req = SaveRequest(
            id = id,
            baseVersion = baseVersion,
            manifest = manifest,
            manifestPatch = patch,
            files = files,
            note = note,
            confirmDestructive = confirm,
            conversationId = null,
        )
        return renderSave(port.save(req))
    }

    private suspend fun importPackage(args: JsonObject): JsonObject {
        val installer = install ?: throw RemoteToolError("Mini app import is unavailable")
        val raw = requireStr(args, "package", MAX_PACKAGE_B64)
        val compact = raw.filterNot { it == ' ' || it == '\t' || it == '\r' || it == '\n' }
        val bytes = try {
            Base64.getDecoder().decode(compact)
        } catch (e: IllegalArgumentException) {
            throw RemoteToolError(Feedback.format("miniapp.bad_package", "detail" to "invalid base64"))
        }
        val read = MiniAppPackage.read(bytes)
        val content = read.getOrElse { e ->
            throw RemoteToolError(Feedback.format("miniapp.bad_package", "detail" to (e.message ?: "cannot be read")))
        }
        val installed = installer(content)
        return buildJsonObject {
            put("outcome", renderSave(installed.outcome))
            installed.dataRows?.let { put("data_rows", it) }
            installed.dataError?.let { put("data_error", it.name.lowercase()) }
        }
    }

    private fun parseFiles(arr: JsonArray?): List<FileChange> {
        if (arr == null) return emptyList()
        return arr.take(MAX_ITEMS).map { el ->
            val obj = el as? JsonObject ?: throw RemoteToolError("file entry must be a JSON object")
            val path = requireStr(obj, "path", MAX_PATH)
            val delete = (obj["delete"] as? JsonPrimitive)?.booleanOrNull ?: false
            if (delete) {
                FileChange(path = path, delete = true)
            } else {
                val content = (obj["content"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: ""
                FileChange(path = path, content = content)
            }
        }
    }

    private fun renderAction(res: ActionResult): JsonObject = buildJsonObject {
        when (res) {
            is ActionResult.Wrote -> {
                put("ok", true)
                put("batch", res.batch)
                put("op", res.op)
                put("rows", JsonArray(res.rows.map { JsonPrimitive(it) }))
                res.note?.let { put("note", it) }
            }
            is ActionResult.Rows -> {
                put("ok", true)
                put("columns", JsonArray(res.columns.map { JsonPrimitive(it) }))
                put("rows", JsonArray(res.rows.map { r -> JsonArray(r) }))
                put("total", res.total)
            }
            is ActionResult.Rejected -> {
                put("ok", false)
                put("code", res.code)
                put("message", res.message)
            }
            is ActionResult.Deferred -> {
                put("ok", false)
                put("code", "deferred")
                put("action", res.action)
            }
        }
    }

    private fun renderSave(outcome: SaveOutcome): JsonObject = buildJsonObject {
        when (outcome) {
            is SaveOutcome.Saved -> {
                put("saved", true)
                put("id", outcome.entry.id)
                put("version", outcome.entry.version)
                put("created", outcome.created)
            }
            is SaveOutcome.Invalid -> {
                put("saved", false)
                put("issues", JsonArray(outcome.issues.map { JsonPrimitive(it) }))
            }
            is SaveOutcome.NeedsConfirm -> {
                put("saved", false)
                put("needs_confirm", true)
                put("destructive", JsonArray(outcome.destructive.map { JsonPrimitive(it.toString()) }))
            }
            is SaveOutcome.Conflict -> {
                put("saved", false)
                put("conflict", outcome.current)
            }
            is SaveOutcome.ProbeFailed -> {
                put("saved", false)
                put("probe_errors", JsonArray(outcome.errors.map { JsonPrimitive(it) }))
            }
        }
    }

    private fun requireStr(obj: JsonObject, key: String, maxLen: Int): String {
        val v = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw RemoteToolError("$key is required")
        if (v.isBlank() || v.length > maxLen) throw RemoteToolError("Invalid $key")
        return v
    }

    private fun optStr(obj: JsonObject, key: String, maxLen: Int): String? {
        if (key !in obj) return null
        val v = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        if (v.length > maxLen) throw RemoteToolError("Invalid $key")
        return v
    }

    companion object {
        const val LIST = "ezer_miniapp_list"
        const val QUERY = "ezer_miniapp_query"
        const val RUN = "ezer_miniapp_run"
        const val AUTHORING = "ezer_miniapp_authoring"
        const val OPEN = "ezer_miniapp_open"
        const val SAVE = "ezer_miniapp_save"
        const val IMPORT = "ezer_miniapp_import"
        const val SOURCE = "mcp"

        private const val MAX_ID = 80
        private const val MAX_ACTION = 40
        private const val MAX_SQL = 4_000
        private const val MAX_PATH = 200
        private const val MAX_NOTE = 500
        private const val MAX_ITEMS = 200
        private const val MAX_PACKAGE_B64 = 8 * 1024 * 1024
        private val EXAMPLE_FILES = listOf(
            "examples/ledger.json",
            "examples/parcel-codes.json",
            "examples/price-watch.json",
        )
        private val EXAMPLE_RE = Regex("examples/[A-Za-z0-9_-]+\\.json")

        private fun schema(props: Set<String>, required: List<String> = emptyList()): JsonObject = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                for (p in props) put(p, buildJsonObject { put("type", if (p == "params") "object" else "string") })
            })
            if (required.isNotEmpty()) put("required", JsonArray(required.map { JsonPrimitive(it) }))
        }

        private fun resource(path: String): String? =
            MiniAppTools::class.java.classLoader?.getResourceAsStream(path)?.bufferedReader()?.use { it.readText() }
    }
}
