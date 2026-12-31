package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.engine.device.PhoneAccessEngine
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The HTTP interface for tasks. Errors come as `{"error":{"code","message"}}`. */
class RemoteTaskApi(
    private val service: RemoteTaskService,
    private val serverVersion: String,
    private val device: PhoneAccessEngine? = null,
    private val history: RemoteHistory? = null,
    private val companion: Boolean = false,
    private val phone: PhoneTools? = null,
) {
    fun handle(req: HttpRequest): HttpResponse = try {
        val r = ApiRequest(req)
        if (EXPORT.matches(req.path)) r.mustAccept("application/json", "application/x-ndjson") else r.mustAccept("application/json")
        route(r)
    } catch (e: ApiError) {
        error(e.status, e.code, e.message.orEmpty(), e.headers)
    } catch (e: RemoteToolError) {
        error(400, "invalid_argument", e.message.orEmpty())
    } catch (e: RemoteTaskError) {
        val status = when (e.code) {
            RemoteTaskError.Code.INVALID_ARGUMENT -> 400
            RemoteTaskError.Code.NOT_FOUND -> 404
            RemoteTaskError.Code.GONE -> 410
            RemoteTaskError.Code.CONFLICT -> 409
            RemoteTaskError.Code.UNAVAILABLE -> 503
        }
        error(status, (e as? RemoteTaskError.General)?.apiCode ?: e.code.name.lowercase(), e.message.orEmpty())
    }

    private fun route(r: ApiRequest): HttpResponse {
        r.query
        UPLOAD.matchEntire(r.path)?.let { return upload(r, it.groupValues[1], discard = it.groupValues[2].isNotEmpty()) }
        FILE.matchEntire(r.path)?.let { return file(r, it.groupValues[1], it.groupValues[2]) }
        if (r.path.startsWith("$ROOT/history/")) return history(r)
        if (r.path == "$ROOT/tasks") return tasks(r)
        if (EXPORT.matches(r.path)) return export(r, r.path.removePrefix("$ROOT/tasks/").removeSuffix("/export"))
        if (r.query.isNotEmpty()) invalid("This endpoint accepts no query parameters")
        if (r.path == ROOT) {
            r.method("GET")
            return ok(capabilities())
        }
        PhoneTools.HTTP_ROUTES[r.path.removePrefix(ROOT)]?.let { (method, tool) ->
            if (phone?.has(tool) != true) noEndpoint()
            r.method(method)
            val args = if (method == "GET") JsonObject(emptyMap()) else r.body()
            return ok(runBlocking { phone.call(tool, args) })
        }
        if (r.path == "$ROOT/device") {
            r.method("GET")
            val access = device ?: throw ApiError(503, "device_unavailable", "Device state is unavailable")
            return ok(runBlocking { DeviceTools(access).call(DeviceTools.STATE, JsonObject(emptyMap())) })
        }
        val task = TASK.matchEntire(r.path) ?: noEndpoint()
        return task(r, task.groupValues[1], task.groups[2]?.value)
    }

    private fun tasks(r: ApiRequest): HttpResponse = when (r.http.method) {
        "GET" -> {
            r.onlyQuery("limit", "before", otherwise = "Only limit and before are supported")
            val page = service.page(whole(r, "limit") ?: RemoteTaskService.DEFAULT_LIST, r.query["before"])
            ok(buildJsonObject {
                put("tasks", JsonArray(page.tasks.map(RemoteStatus::describe)))
                page.nextBefore?.let { put("next_before", it) }
            })
        }
        "POST" -> {
            if (r.query.isNotEmpty()) invalid("Task submission accepts no query parameters")
            val body = r.body(setOf("goal", "conversation", "attachments", "request_id"))
            val uploads = body["attachments"]?.let { list ->
                (list as? JsonArray ?: invalid("attachments must be an array")).map {
                    (it as? JsonPrimitive)?.takeIf { id -> id.isString }?.content ?: invalid("Expected upload IDs")
                }
            }.orEmpty()
            // A null here is a mistake: without its id, a repeated request would start the task twice.
            val requestId = if ("request_id" in body) body.text("request_id").orEmpty() else null
            ok(RemoteStatus.describe(service.start(body.text("goal").orEmpty(), body.text("conversation"), requestId, uploads)), 201)
        }
        else -> r.method("GET, POST").let { noEndpoint() }
    }

    private fun task(r: ApiRequest, id: String, action: String?): HttpResponse {
        if (action == null) {
            r.method("GET")
            return ok(RemoteStatus.describe(service.get(id)))
        }
        if (action !in setOf("wait", "answer", "steer", "cancel")) noEndpoint()
        r.method("POST")
        return when (action) {
            "wait" -> {
                val seconds = r.body(setOf("timeout_s")).number("timeout_s") ?: RemoteTaskService.DEFAULT_WAIT_S.toLong()
                val wait = runBlocking { service.wait(id, seconds.coerceIn(-1L, Int.MAX_VALUE.toLong()).toInt()) }
                ok(JsonObject(RemoteStatus.describe(wait.task) + ("changed" to JsonPrimitive(wait.changed))))
            }
            "answer" -> {
                val text = r.body(setOf("text")).text("text").orEmpty()
                ok(buildJsonObject {
                    put("task_id", service.answer(id, text))
                    put("accepted", true)
                })
            }
            "steer" -> {
                val receipt = service.steer(id, r.body(setOf("text")).text("text").orEmpty())
                ok(buildJsonObject {
                    put("task_id", receipt.taskId)
                    put("message_id", receipt.messageId)
                    put("accepted", true)
                }, 202)
            }
            else -> {
                r.body(emptySet())
                val end = service.cancel(id)
                ok(buildJsonObject {
                    put("task_id", end.taskId)
                    put("accepted", end.accepted)
                    end.status?.let { put("status", it) }
                }, if (end.accepted) 202 else 200)
            }
        }
    }

    private fun export(r: ApiRequest, id: String): HttpResponse {
        if (!service.exportEnabled) noEndpoint()
        r.method("GET")
        r.onlyQuery("events", "offset", otherwise = "Only events and offset are supported")
        val lines = r.query["events"]
        if (lines != null && lines != "jsonl") invalid("events must be jsonl")
        r.query["offset"]?.let {
            return ok(exportChunk(service.exportChunk(id, lines != null, it.toLongOrNull() ?: invalid("Invalid export offset"))))
        }
        val payload = service.export(id)
        return if (lines == null) ok(payload.json)
        else HttpResponse(200, payload.jsonl.toByteArray(StandardCharsets.UTF_8), mapOf("Content-Type" to "application/x-ndjson; charset=utf-8"))
    }

    private fun file(r: ApiRequest, taskId: String, fileId: String): HttpResponse {
        r.method("GET")
        if (r.query.keys != setOf("offset")) invalid("An offset is required")
        val offset = r.query["offset"]?.toLongOrNull() ?: invalid("Invalid file offset")
        return ok(fileChunk(service.readFile(taskId, fileId, offset)))
    }

    private fun upload(r: ApiRequest, id: String, discard: Boolean): HttpResponse {
        if (r.query.isNotEmpty()) invalid("Uploads do not accept query parameters")
        r.method("POST")
        if (id.isEmpty()) {
            val body = r.body(setOf("name", "size"))
            val name = body.text("name") ?: invalid("A file name is required")
            val size = body.number("size") ?: invalid("A file size is required")
            return ok(buildJsonObject { put("upload_id", service.createUpload(name, size)) }, 201)
        }
        if (discard) {
            r.body(emptySet())
            service.discardUpload(id)
            return ok(buildJsonObject { put("discarded", true) })
        }
        val body = r.body(setOf("offset", "data"))
        val offset = body.number("offset") ?: invalid("An offset is required")
        val data = body.text("data") ?: invalid("A file chunk is required")
        val bytes = runCatching { Base64.getDecoder().decode(data) }.getOrNull() ?: invalid("Invalid file chunk")
        return ok(buildJsonObject { put("next_offset", service.appendUpload(id, offset, bytes)) })
    }

    private fun history(r: ApiRequest): HttpResponse {
        r.method("GET")
        val source = history ?: noEndpoint("History is not supported by this phone")
        r.onlyQuery("offset", "limit", otherwise = "Only offset and limit are supported")
        val parts = r.path.removePrefix("$ROOT/history/").split('/')
        if (parts[0] != "conversations" || parts.drop(1).any { !HISTORY_ID.matches(it) }) noEndpoint("No such history endpoint")
        val runs = parts.getOrNull(2) == "runs"
        val body = parts.size == 6 && runs && parts[4] == "bodies"
        val max = if (body) MAX_BODY_CHARS else MAX_ENTRIES
        val offset = whole(r, "offset") ?: 0
        val limit = whole(r, "limit") ?: if (body) max else DEFAULT_ENTRIES
        if (offset !in 0..Int.MAX_VALUE - max || limit !in 1..max) invalid("Invalid page bounds")
        val found = try {
            when {
                parts.size == 1 -> source.conversations(offset, limit)
                parts.size == 2 -> source.turns(parts[1], offset, limit)
                parts.size == 4 && runs -> source.run(parts[1], parts[3], offset, limit)
                body && SPAN_ID.matches(parts[5]) -> source.body(parts[1], parts[3], parts[5], offset, limit)
                else -> noEndpoint("No such history endpoint")
            }
        } catch (_: IOException) {
            throw ApiError(503, "history_unavailable", "This record could not be read; try again")
        }
        return ok(found ?: noEndpoint("The conversation, run or request is no longer available"))
    }

    private fun capabilities(): JsonObject = buildJsonObject {
        put("api_version", 1)
        put("server_version", serverVersion)
        put("capabilities", JsonArray(buildList {
            addAll(listOf("tasks", "task_steer", "task_recovery"))
            if (device != null) add("device_state")
            for ((tool, capability) in PHONE_CAPABILITIES) if (phone?.has(tool) == true) add(capability)
            if (service.fileAccess != null) add("task_files")
            if (service.exportEnabled) addAll(listOf("run_export", "run_export_chunks"))
            if (history != null) add("history")
            if (companion) addAll(listOf("conversations", "running"))
        }.map(::JsonPrimitive)))
        if (history != null) put("history_enabled", true)
        put("limits", buildJsonObject {
            put("max_wait_s", RemoteTaskService.MAX_WAIT_S)
            put("max_goal", RemoteTaskService.MAX_GOAL)
            put("max_answer", RemoteTaskService.MAX_ANSWER)
            put("max_steer", RemoteTaskService.MAX_STEER)
        })
    }

    private fun whole(r: ApiRequest, key: String): Int? = r.query[key]?.let { it.toIntOrNull() ?: invalid("$key must be an integer") }

    private fun ok(body: JsonObject, status: Int = 200) = HttpResponse.json(status, body.toString())

    companion object {
        const val ROOT = "/api/v1"

        private const val MAX_ENTRIES = 50
        private const val DEFAULT_ENTRIES = 20
        private const val MAX_BODY_CHARS = 3_000
        private val TASK = Regex("$ROOT/tasks/([A-Za-z0-9_-]+)(?:/([^/]*))?")
        private val EXPORT = Regex("$ROOT/tasks/[A-Za-z0-9_-]+/export")
        private val FILE = Regex("$ROOT/tasks/([A-Za-z0-9_-]+)/files/([A-Za-z0-9_-]+)")
        private val UPLOAD = Regex("$ROOT/uploads(?:/([A-Za-z0-9_-]+)(/discard)?)?")
        private val HISTORY_ID = Regex("[A-Za-z0-9_-]{1,80}")
        private val SPAN_ID = Regex("[a-f0-9]{16}")
        private val PHONE_CAPABILITIES = listOf(
            DeviceTools.WAKE to "device_control",
            CallTools.STATE to "calls",
            MiniAppTools.LIST to "miniapps",
            MiniAppTools.IMPORT to "miniapp_import",
        )

        fun fileChunk(c: RemoteFileChunk): JsonObject = buildJsonObject {
            put("offset", c.offset)
            put("size", c.size)
            put("next_offset", c.nextOffset)
            put("data", Base64.getEncoder().encodeToString(c.bytes))
        }

        fun exportChunk(c: RemoteExportChunk): JsonObject = buildJsonObject {
            fileChunk(c.chunk).forEach { (k, v) -> put(k, v) }
            put("sha256", c.sha256)
        }

        fun error(
            status: Int,
            code: String,
            message: String,
            headers: Map<String, String> = emptyMap(),
        ): HttpResponse = HttpResponse.json(
            status,
            buildJsonObject {
                put("error", buildJsonObject {
                    put("code", code)
                    put("message", message)
                })
            }.toString(),
            headers,
        )
    }
}
