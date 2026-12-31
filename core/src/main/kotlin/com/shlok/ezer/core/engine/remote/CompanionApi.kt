package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.engine.miniapp.PageValues
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Lets a computer look at the chats on the phone and at what is running. It cannot change anything. */
class CompanionApi(private val companion: RemoteCompanion) {
    fun handle(req: HttpRequest): HttpResponse = try {
        val r = ApiRequest(req)
        r.mustAccept("application/json")
        r.query
        HttpResponse.json(200, when (r.path) {
            CONVERSATIONS -> conversations(r)
            RUNNING -> running(r)
            else -> conversation(r)
        }.toString())
    } catch (e: ApiError) {
        RemoteTaskApi.error(e.status, e.code, e.message.orEmpty(), e.headers)
    }

    private fun conversations(r: ApiRequest): JsonObject {
        r.method("GET")
        r.onlyQuery("limit", otherwise = "Only limit is supported")
        val found = companion.conversations(limit(r, RemoteCompanion.DEFAULT_LIST, RemoteCompanion.MAX_LIST))
        return of("conversations", found) { c ->
            buildJsonObject {
                put("conversation", c.id)
                put("title", c.title)
                put("updated_at_ms", c.updatedAtMs)
                c.pinnedAtMs?.let { put("pinned_at_ms", it) }
                put("turn_count", c.turnCount)
            }
        }
    }

    private fun running(r: ApiRequest): JsonObject {
        r.method("GET")
        if (r.query.isNotEmpty()) invalid("This endpoint accepts no query parameters")
        return of("running", companion.running()) { run ->
            buildJsonObject {
                put("conversation", run.conversationId)
                put("goal", run.goal)
                put("status", run.status)
                run.runId?.let { put("run_id", it) }
                run.step?.let { put("step", it) }
                run.progress?.let { put("progress", it) }
                run.question?.let { put("question", it) }
                if (run.options.isNotEmpty()) put("options", texts(run.options))
                put("needs_you", run.needsYou)
                put("truncated", run.truncated)
            }
        }
    }

    private fun conversation(r: ApiRequest): JsonObject {
        val id = r.path.removePrefix("$CONVERSATIONS/")
        if (!ID.matches(id)) noEndpoint()
        r.method("GET")
        r.onlyQuery("from", "limit", otherwise = "Only from and limit are supported")
        val from = r.query["from"]?.let { it.toIntOrNull()?.takeIf { at -> at >= 0 } ?: invalid("from must be a non-negative integer") }
        val limit = limit(r, RemoteCompanion.DEFAULT_PAGE, RemoteCompanion.MAX_PAGE)
        val page = companion.conversation(id, from ?: RemoteCompanion.TAIL, limit) ?: noEndpoint("No such conversation")
        val turns = of("turns", page.turns) { turn ->
            buildJsonObject {
                put("index", turn.index)
                put("user_text", PageValues.plain(turn.userText))
                put("outcome", turn.outcome)
                put("status", turn.status)
                turn.note?.let { put("note", it) }
                turn.runId?.let { put("run_id", it) }
                if (turn.steers.isNotEmpty()) put("steers", texts(turn.steers))
                put("truncated", turn.truncated)
            }
        }
        return JsonObject(buildJsonObject {
            put("conversation", page.id)
            put("title", page.title)
            put("total", page.total)
            put("from", page.from)
        } + turns)
    }

    private fun limit(r: ApiRequest, usual: Int, max: Int): Int {
        val limit = r.query["limit"]?.let { it.toIntOrNull()?.takeIf { n -> n >= 1 } ?: invalid("limit must be a positive integer") } ?: usual
        if (limit > max) invalid("limit must be between 1 and $max")
        return limit
    }

    private fun <T> of(name: String, items: List<T>, line: (T) -> JsonObject) = JsonObject(mapOf(name to JsonArray(items.map(line))))

    private fun texts(values: List<String>) = JsonArray(values.map(::JsonPrimitive))

    companion object {
        const val CONVERSATIONS = "${RemoteTaskApi.ROOT}/conversations"
        const val RUNNING = "${RemoteTaskApi.ROOT}/running"
        private val ID = Regex("[A-Za-z0-9_-]+")

        fun owns(path: String): Boolean = path == CONVERSATIONS || path == RUNNING || path.startsWith("$CONVERSATIONS/")
    }
}
