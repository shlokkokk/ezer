package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.device.DeviceAccess
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.nio.charset.StandardCharsets
import java.util.Base64

class RemoteTaskApi(
    private val service: RemoteTaskService,
    private val serverVersion: String,
    private val device: DeviceAccess? = null,
    private val history: RemoteHistory? = null,
    private val companion: Boolean = false,
    private val phone: PhoneTools? = null,
) {
    private class ApiError(
        val status: Int,
        val code: String,
        message: String,
        val headers: Map<String, String> = emptyMap(),
    ) : Exception(message)

    private val json = Json { ignoreUnknownKeys = false }

    fun handle(req: HttpRequest): HttpResponse = try {
        route(req)
    } catch (e: ApiError) {
        error(e.status, e.code, e.message ?: e.code, e.headers)
    } catch (e: RemoteTaskError) {
        val status = when (e.code) {
            RemoteTaskError.Code.INVALID_ARGUMENT -> 400
            RemoteTaskError.Code.NOT_FOUND -> 404
            RemoteTaskError.Code.GONE -> 410
            RemoteTaskError.Code.CONFLICT -> 409
            RemoteTaskError.Code.UNAVAILABLE -> 503
        }
        val apiCode = (e as? RemoteTaskError.General)?.apiCode ?: e.code.name.lowercase()
        error(status, apiCode, e.message ?: apiCode)
    }

    private fun route(req: HttpRequest): HttpResponse {
        val rel = if (req.path == ROOT) "" else if (req.path.startsWith("$ROOT/")) req.path.removePrefix(ROOT) else {
            throw ApiError(404, "not_found", "No such endpoint")
        }
        val isExport = rel.startsWith("/tasks/") && rel.endsWith("/export")
        val accept = req.header("Accept")
        if (accept != null && !accepts(accept, allowNdjson = isExport)) {
            throw ApiError(406, "not_acceptable", "Accept must include application/json")
        }
        if (rel == "") {
            requireMethod(req, "GET")
            return HttpResponse.json(200, capabilities().toString())
        }
        if (rel == "/device") {
            requireMethod(req, "GET")
            val dev = device ?: throw ApiError(503, "device_unavailable", "Device state is unavailable")
            val res = runBlocking { DeviceTools(dev).call(DeviceTools.STATE, JsonObject(emptyMap())) }
            return HttpResponse.json(200, res.toString())
        }
        if (rel == "/tasks") {
            return when (req.method) {
                "GET" -> listTasks(req)
                "POST" -> startTask(req)
                else -> throw ApiError(405, "method_not_allowed", "Method not allowed", mapOf("Allow" to "GET, POST"))
            }
        }
        if (rel == "/uploads") {
            requireMethod(req, "POST")
            val body = parseJsonBody(req, setOf("name", "size"))
            val name = str(body, "name") ?: throw ApiError(400, "invalid_argument", "name is required")
            val size = long(body, "size") ?: throw ApiError(400, "invalid_argument", "size is required")
            val id = service.createUpload(name, size)
            return HttpResponse.json(201, buildJsonObject { put("upload_id", id) }.toString())
        }
        if (rel.startsWith("/uploads/")) {
            val rest = rel.removePrefix("/uploads/")
            return if (rest.endsWith("/discard")) {
                requireMethod(req, "POST")
                parseJsonBody(req, emptySet())
                service.discardUpload(rest.removeSuffix("/discard"))
                HttpResponse.json(200, buildJsonObject { put("discarded", true) }.toString())
            } else {
                requireMethod(req, "POST")
                val body = parseJsonBody(req, setOf("offset", "data"))
                val offset = long(body, "offset") ?: throw ApiError(400, "invalid_argument", "offset is required")
                val b64 = str(body, "data") ?: throw ApiError(400, "invalid_argument", "data is required")
                val bytes = try {
                    Base64.getDecoder().decode(b64)
                } catch (_: IllegalArgumentException) {
                    throw ApiError(400, "invalid_argument", "Invalid base64 data")
                }
                val next = service.appendUpload(rest, offset, bytes)
                HttpResponse.json(200, buildJsonObject { put("next_offset", next) }.toString())
            }
        }
        if (rel.startsWith("/tasks/")) {
            return routeTask(req, rel.removePrefix("/tasks/"))
        }
        if (rel.startsWith("/history/")) {
            return routeHistory(req, rel.removePrefix("/history/"))
        }
        val phoneRoute = PhoneTools.HTTP_ROUTES[rel]
        if (phoneRoute != null && phone != null && phone.has(phoneRoute.second)) {
            requireMethod(req, phoneRoute.first)
            val args = if (phoneRoute.first == "POST") parseJsonBody(req, allowedKeys = null) else JsonObject(emptyMap())
            val out = try {
                runBlocking { phone.call(phoneRoute.second, args) }
            } catch (e: RemoteToolError) {
                throw ApiError(400, "invalid_argument", e.message ?: "invalid_argument")
            }
            return HttpResponse.json(200, out.toString())
        }
        throw ApiError(404, "not_found", "No such endpoint")
    }

    private fun routeTask(req: HttpRequest, rest: String): HttpResponse {
        val parts = rest.split('/')
        val id = parts[0]
        if (id.isEmpty()) throw ApiError(404, "not_found", "No such endpoint")
        return when (parts.size) {
            1 -> {
                requireMethod(req, "GET")
                HttpResponse.json(200, RemoteStatus.describe(service.get(id)).toString())
            }
            2 -> when (parts[1]) {
                "wait" -> {
                    requireMethod(req, "POST")
                    val body = parseJsonBody(req, setOf("timeout_s"))
                    val timeoutS = int(body, "timeout_s") ?: RemoteTaskService.DEFAULT_WAIT_S
                    val w = runBlocking { service.wait(id, timeoutS) }
                    val obj = buildJsonObject {
                        RemoteStatus.describe(w.task).forEach { (k, v) -> put(k, v) }
                        put("changed", w.changed)
                    }
                    HttpResponse.json(200, obj.toString())
                }
                "answer" -> {
                    requireMethod(req, "POST")
                    val body = parseJsonBody(req, setOf("answer", "text"))
                    val text = str(body, "answer") ?: str(body, "text")
                        ?: throw ApiError(400, "invalid_argument", "answer is required")
                    service.answer(id, text)
                    HttpResponse.json(200, buildJsonObject { put("task_id", id); put("accepted", true) }.toString())
                }
                "steer" -> {
                    requireMethod(req, "POST")
                    val body = parseJsonBody(req, setOf("message", "text"))
                    val text = str(body, "message") ?: str(body, "text")
                        ?: throw ApiError(400, "invalid_argument", "message is required")
                    val receipt = service.steer(id, text)
                    HttpResponse.json(202, buildJsonObject {
                        put("task_id", receipt.taskId)
                        put("message_id", receipt.messageId)
                        put("accepted", true)
                    }.toString())
                }
                "cancel" -> {
                    requireMethod(req, "POST")
                    parseJsonBody(req, emptySet())
                    val c = service.cancel(id)
                    if (c.status != null && !c.accepted) {
                        HttpResponse.json(200, buildJsonObject {
                            put("task_id", c.taskId)
                            put("accepted", false)
                            put("status", c.status)
                        }.toString())
                    } else {
                        HttpResponse.json(202, buildJsonObject {
                            put("task_id", c.taskId)
                            put("accepted", c.accepted)
                        }.toString())
                    }
                }
                "export" -> {
                    requireMethod(req, "GET")
                    val q = parseQuery(req.query)
                    if (q.keys.any { it !in setOf("events", "offset") }) {
                        throw ApiError(400, "invalid_argument", "Unknown query parameter")
                    }
                    if (q["events"] != null && q["events"] != "jsonl") {
                        throw ApiError(400, "invalid_argument", "Invalid events format")
                    }
                    val jsonl = q["events"] == "jsonl"
                    val offsetStr = q["offset"]
                    if (offsetStr != null) {
                        val offset = offsetStr.toLongOrNull()
                            ?: throw ApiError(400, "invalid_argument", "Invalid export offset")
                        val chunk = service.exportChunk(id, jsonl, offset)
                        HttpResponse.json(200, exportChunk(chunk).toString())
                    } else {
                        val payload = service.export(id)
                        if (jsonl) {
                            HttpResponse(
                                200,
                                payload.jsonl.toByteArray(StandardCharsets.UTF_8),
                                mapOf("Content-Type" to "application/x-ndjson; charset=utf-8"),
                            )
                        } else {
                            HttpResponse.json(200, payload.json.toString())
                        }
                    }
                }
                else -> throw ApiError(404, "not_found", "No such endpoint")
            }
            3 -> if (parts[1] == "files") {
                requireMethod(req, "GET")
                val q = parseQuery(req.query)
                val offset = q["offset"]?.let {
                    it.toLongOrNull() ?: throw ApiError(400, "invalid_argument", "Invalid file offset")
                } ?: 0L
                HttpResponse.json(200, fileChunk(service.readFile(id, parts[2], offset)).toString())
            } else {
                throw ApiError(404, "not_found", "No such endpoint")
            }
            else -> throw ApiError(404, "not_found", "No such endpoint")
        }
    }

    private fun routeHistory(req: HttpRequest, rest: String): HttpResponse {
        requireMethod(req, "GET")
        val h = history ?: throw ApiError(404, "not_found", "No such history endpoint")
        val parts = rest.split('/')
        val q = parseQuery(req.query)
        if (q.keys.any { it !in setOf("offset", "limit") }) {
            throw ApiError(400, "invalid_argument", "Unknown query parameter")
        }
        val offset = q["offset"]?.let {
            it.toIntOrNull()?.takeIf { v -> v >= 0 } ?: throw ApiError(400, "invalid_argument", "offset must be >= 0")
        } ?: 0
        val out = try {
            when {
                parts.size == 1 && parts[0] == "conversations" ->
                    h.conversations(offset, limit(q, 20, 50))
                parts.size == 2 && parts[0] == "conversations" && ID_RE.matches(parts[1]) ->
                    h.turns(parts[1], offset, limit(q, 20, 50))
                parts.size == 4 && parts[0] == "conversations" && parts[2] == "runs" &&
                    ID_RE.matches(parts[1]) && ID_RE.matches(parts[3]) ->
                    h.run(parts[1], parts[3], offset, limit(q, 20, 50))
                parts.size == 6 && parts[0] == "conversations" && parts[2] == "runs" && parts[4] == "bodies" &&
                    ID_RE.matches(parts[1]) && ID_RE.matches(parts[3]) && SPAN_RE.matches(parts[5]) ->
                    h.body(parts[1], parts[3], parts[5], offset, limit(q, 3000, 3000))
                else -> throw ApiError(404, "not_found", "No such history endpoint")
            } ?: throw ApiError(404, "not_found", "The conversation, run or request is no longer available")
        } catch (e: ApiError) {
            throw e
        } catch (_: NoSuchElementException) {
            throw ApiError(404, "not_found", "The conversation, run or request is no longer available")
        } catch (_: Exception) {
            throw ApiError(503, "history_unavailable", "This record could not be read; try again")
        }
        return HttpResponse.json(200, out.toString())
    }

    private fun listTasks(req: HttpRequest): HttpResponse {
        val q = parseQuery(req.query)
        if (q.keys.any { it !in setOf("limit", "before") }) {
            throw ApiError(400, "invalid_argument", "Unknown query parameter")
        }
        val lim = limit(q, RemoteTaskService.DEFAULT_LIST, RemoteTaskService.MAX_LIST)
        val before = q["before"]
        val page = service.page(lim, before)
        return HttpResponse.json(200, buildJsonObject {
            put("tasks", buildJsonArray {
                for (t in page.tasks) add(RemoteStatus.describe(t))
            })
            page.nextBefore?.let { put("next_before", it) }
        }.toString())
    }

    private fun startTask(req: HttpRequest): HttpResponse {
        val body = parseJsonBody(req, setOf("goal", "conversation", "request_id", "attachments"))
        if ("request_id" in body && body["request_id"] is JsonNull) {
            throw ApiError(400, "invalid_argument", "request_id must be a canonical lowercase UUID")
        }
        val goal = str(body, "goal") ?: ""
        val conv = str(body, "conversation")
        val reqId = str(body, "request_id")
        val attachments = (body["attachments"] as? JsonArray)?.map {
            (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content
                ?: throw ApiError(400, "invalid_argument", "attachments must be strings")
        }.orEmpty()
        val task = service.start(goal, conv, reqId, attachments)
        return HttpResponse.json(201, RemoteStatus.describe(task).toString())
    }

    private fun capabilities(): JsonObject = buildJsonObject {
        put("api_version", 1)
        put("server_version", serverVersion)
        put("capabilities", buildJsonArray {
            add(JsonPrimitive("tasks"))
            add(JsonPrimitive("task_steer"))
            add(JsonPrimitive("task_recovery"))
            if (device != null) {
                add(JsonPrimitive("device_state"))
                add(JsonPrimitive("device_control"))
            }
            if (phone != null) {
                if (phone.has(CallTools.STATE)) add(JsonPrimitive("calls"))
                if (phone.has(MiniAppTools.LIST)) add(JsonPrimitive("miniapps"))
                if (phone.has(MiniAppTools.IMPORT)) add(JsonPrimitive("miniapp_import"))
            }
            if (service.fileAccess != null) add(JsonPrimitive("task_files"))
            if (service.exportEnabled) {
                add(JsonPrimitive("run_export"))
                add(JsonPrimitive("run_export_chunks"))
            }
            if (history != null) add(JsonPrimitive("history"))
            if (companion) {
                add(JsonPrimitive("conversations"))
                add(JsonPrimitive("running"))
            }
        })
        if (history != null) put("history_enabled", true)
        put("limits", buildJsonObject {
            put("max_wait_s", RemoteTaskService.MAX_WAIT_S)
            put("max_goal", RemoteTaskService.MAX_GOAL)
            put("max_answer", RemoteTaskService.MAX_ANSWER)
            put("max_steer", RemoteTaskService.MAX_STEER)
        })
    }

    private fun parseJsonBody(req: HttpRequest, allowedKeys: Set<String>?): JsonObject {
        val ct = req.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
        if (ct != "application/json") {
            throw ApiError(415, "unsupported_media_type", "Content-Type must be application/json")
        }
        val obj = try {
            val raw = if (req.body.isEmpty()) "{}" else req.body.toString(StandardCharsets.UTF_8)
            json.parseToJsonElement(raw).jsonObject
        } catch (_: Exception) {
            throw ApiError(400, "invalid_argument", "Body must be a JSON object")
        }
        if (allowedKeys != null && obj.keys.any { it !in allowedKeys }) {
            throw ApiError(400, "invalid_argument", "Unsupported request fields")
        }
        return obj
    }

    private fun parseQuery(raw: String): Map<String, String> = try {
        QueryParams.parse(raw, plusAsSpace = false)
    } catch (_: QueryParams.DuplicateParamException) {
        throw ApiError(400, "invalid_argument", "Duplicate query parameter")
    } catch (_: QueryParams.MalformedParamException) {
        throw ApiError(400, "invalid_argument", "Malformed query")
    }

    private fun limit(q: Map<String, String>, defaultVal: Int, maxVal: Int): Int =
        q["limit"]?.let {
            it.toIntOrNull()?.takeIf { v -> v in 1..maxVal }
                ?: throw ApiError(400, "invalid_argument", "limit must be between 1 and $maxVal")
        } ?: defaultVal

    private fun str(obj: JsonObject, key: String): String? =
        (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun long(obj: JsonObject, key: String): Long? =
        (obj[key] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

    private fun integer(obj: JsonObject, key: String): Int? =
        (obj[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

    private fun int(obj: JsonObject, key: String): Int? = integer(obj, key)

    private fun requireMethod(req: HttpRequest, expected: String) {
        if (req.method != expected) {
            throw ApiError(405, "method_not_allowed", "Method not allowed", mapOf("Allow" to expected))
        }
    }

    private fun accepts(accept: String, allowNdjson: Boolean): Boolean = accept.split(',').any { raw ->
        val media = raw.substringBefore(';').trim().lowercase()
        media == "application/json" || media == "application/*" || media == "*/*" ||
            (allowNdjson && media == "application/x-ndjson")
    }

    companion object {
        const val ROOT = "/api/v1"
        private val ID_RE = Regex("^[A-Za-z0-9_-]{1,80}$")
        private val SPAN_RE = Regex("^[a-f0-9]{16}$")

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
