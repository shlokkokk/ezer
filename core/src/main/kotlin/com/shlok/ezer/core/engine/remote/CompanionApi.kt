package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.miniapp.PageValues
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class CompanionApi(private val companion: RemoteCompanion) {
    private class ApiError(
        val status: Int,
        val code: String,
        message: String,
        val allow: String? = null,
    ) : Exception(message)

    fun handle(req: HttpRequest): HttpResponse = try {
        route(req)
    } catch (e: ApiError) {
        val headers = if (e.allow != null) mapOf("Allow" to e.allow) else emptyMap()
        RemoteTaskApi.error(e.status, e.code, e.message ?: e.code, headers)
    }

    private fun route(req: HttpRequest): HttpResponse {
        val accept = req.header("Accept")
        if (accept != null && !acceptsJson(accept)) {
            throw ApiError(406, "not_acceptable", "Accept must include application/json")
        }
        return when {
            req.path == CONVERSATIONS -> {
                if (req.method != "GET") throw ApiError(405, "method_not_allowed", "Method not allowed", "GET")
                val q = parseQuery(req.query)
                if (q.keys.any { it != "limit" }) {
                    throw ApiError(400, "invalid_argument", "Only limit is supported")
                }
                val limit = q["limit"]?.let {
                    it.toIntOrNull()?.takeIf { v -> v in 1..RemoteCompanion.MAX_LIST }
                        ?: throw ApiError(400, "invalid_argument", "limit must be between 1 and ${RemoteCompanion.MAX_LIST}")
                } ?: RemoteCompanion.DEFAULT_LIST
                val items = companion.conversations(limit)
                HttpResponse.json(200, buildJsonObject {
                    put("conversations", buildJsonArray {
                        for (c in items) {
                            add(buildJsonObject {
                                put("conversation", c.id)
                                put("title", RemoteText.clip(c.title, RemoteCompanion.MAX_TITLE).text)
                                put("updated_at_ms", c.updatedAtMs)
                                c.pinnedAtMs?.let { put("pinned_at_ms", it) }
                                put("turn_count", c.turnCount)
                            })
                        }
                    })
                }.toString())
            }
            req.path.startsWith("$CONVERSATIONS/") -> {
                if (req.method != "GET") throw ApiError(405, "method_not_allowed", "Method not allowed", "GET")
                val id = req.path.removePrefix("$CONVERSATIONS/")
                if (!CONV_ID_RE.matches(id)) {
                    throw ApiError(404, "not_found", "No such conversation")
                }
                val q = parseQuery(req.query)
                if (q.keys.any { it != "from" && it != "limit" }) {
                    throw ApiError(400, "invalid_argument", "Unsupported query parameter")
                }
                val from = if ("from" in q) {
                    val v = q["from"]?.toIntOrNull()
                    if (v == null || v < 0) throw ApiError(400, "invalid_argument", "from must be >= 0")
                    v
                } else {
                    RemoteCompanion.TAIL
                }
                val limit = q["limit"]?.let {
                    it.toIntOrNull()?.takeIf { v -> v in 1..RemoteCompanion.MAX_PAGE }
                        ?: throw ApiError(400, "invalid_argument", "limit must be between 1 and ${RemoteCompanion.MAX_PAGE}")
                } ?: RemoteCompanion.DEFAULT_PAGE
                val page = companion.conversation(id, from, limit)
                    ?: throw ApiError(404, "not_found", "No such conversation")
                HttpResponse.json(200, buildJsonObject {
                    put("conversation", page.id)
                    put("title", RemoteText.clip(page.title, RemoteCompanion.MAX_TITLE).text)
                    put("total", page.total)
                    put("from", page.from)
                    put("turns", buildJsonArray {
                        for (t in page.turns) {
                            add(buildJsonObject {
                                put("index", t.index)
                                put("user_text", PageValues.plain(RemoteText.clip(t.userText, RemoteCompanion.MAX_USER_TEXT).text))
                                t.outcome?.let { put("outcome", RemoteText.clip(it, RemoteCompanion.MAX_OUTCOME).text) }
                                put("status", t.status)
                                t.note?.let { put("note", RemoteText.clip(it, RemoteCompanion.MAX_NOTE).text) }
                                t.runId?.let { put("run_id", it) }
                                if (t.steers.isNotEmpty()) {
                                    put("steers", JsonArray(t.steers.take(RemoteCompanion.MAX_STEERS).map {
                                        JsonPrimitive(RemoteText.clip(it, RemoteCompanion.MAX_STEER).text)
                                    }))
                                }
                                put("truncated", t.truncated)
                            })
                        }
                    })
                }.toString())
            }
            req.path == RUNNING -> {
                if (req.method != "GET") throw ApiError(405, "method_not_allowed", "Method not allowed", "GET")
                if (req.query.isNotEmpty()) {
                    throw ApiError(400, "invalid_argument", "Query parameters are not supported")
                }
                val items = companion.running().take(RemoteCompanion.MAX_RUNNING)
                HttpResponse.json(200, buildJsonObject {
                    put("running", buildJsonArray {
                        for (r in items) {
                            add(buildJsonObject {
                                put("conversation_id", r.conversationId)
                                put("goal", r.goal)
                                put("status", r.status)
                                r.runId?.let { put("run_id", it) }
                                r.step?.let { put("step", it) }
                                r.progress?.let { put("progress", it) }
                                r.question?.let { put("question", it) }
                                if (r.options.isNotEmpty()) {
                                    put("options", JsonArray(r.options.map { JsonPrimitive(it) }))
                                }
                                put("needs_you", r.needsYou)
                                put("truncated", r.truncated)
                            })
                        }
                    })
                }.toString())
            }
            else -> throw ApiError(404, "not_found", "No such endpoint")
        }
    }

    private fun parseQuery(raw: String): Map<String, String> = try {
        QueryParams.parse(raw, plusAsSpace = false)
    } catch (e: QueryParams.DuplicateParamException) {
        throw ApiError(400, "invalid_argument", "Duplicate query parameter")
    } catch (_: QueryParams.MalformedParamException) {
        throw ApiError(400, "invalid_argument", "Malformed query")
    }

    private fun acceptsJson(accept: String): Boolean = accept.split(',').any { raw ->
        val media = raw.substringBefore(';').trim().lowercase()
        media == "application/json" || media == "application/*" || media == "*/*"
    }

    companion object {
        const val CONVERSATIONS = "/api/v1/conversations"
        const val RUNNING = "/api/v1/running"
        private val CONV_ID_RE = Regex("^[A-Za-z0-9_-]+$")

        fun owns(path: String): Boolean =
            path == CONVERSATIONS || path.startsWith("$CONVERSATIONS/") || path == RUNNING
    }
}
