package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSummary
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

sealed interface RunExportLookup {
    data object Missing : RunExportLookup
    data class Gone(val taskId: String, val runId: String) : RunExportLookup
    data class Found(val record: RunExportRecord) : RunExportLookup
}

data class RunExportRecord(
    val taskId: String?,
    val conversationId: String?,
    val runId: String?,
    val summary: RunSummary?,
    val events: List<RunEvent>,
) {
    init {
        require((runId == null) == (summary == null))
    }
}

interface RunExportSource {
    fun scope(owner: String): RunExportSource = this
    fun load(id: String): RunExportLookup
}

object RunRecordExport {
    const val FORMAT = 1
    val RUN_ID = Regex("""\d{8}-\d{6}-[a-z0-9]{6}""")

    data class Payload(val json: JsonObject, val jsonl: String)

    private val pageDataKeys = setOf("argsJson", "resultJson", "detailJson")

    fun of(record: RunExportRecord): Payload {
        val partial = record.summary?.endedAtMs == null && record.events.none { it is RunEvent.TaskEnded }
        val eventEls = record.events.map { encodeEvent(it) }
        val header = buildJsonObject {
            put("exportFormat", FORMAT)
            put("partial", partial)
            put("includesScreenshots", false)
            put("task_id", record.taskId)
            put("conversation_id", record.conversationId)
            put("run_id", record.runId)
            put("run", if (record.summary != null) {
                redact(RunEvent.json.encodeToJsonElement(RunSummary.serializer(), record.summary))
            } else {
                kotlinx.serialization.json.JsonNull
            })
        }
        val full = buildJsonObject {
            header.forEach { (k, v) -> put(k, v) }
            put("events", JsonArray(eventEls))
        }
        val jsonl = buildString {
            append(header.toString())
            append('\n')
            for (ev in eventEls) {
                append(ev.toString())
                append('\n')
            }
        }
        return Payload(full, jsonl)
    }

    fun redact(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> buildJsonObject {
            for ((k, v) in element) {
                if (k in pageDataKeys && v is JsonPrimitive && v.isString) {
                    put(k, Redactor.pageData(v.content))
                } else {
                    put(k, redact(v))
                }
            }
        }
        is JsonArray -> buildJsonArray {
            element.forEach { add(redact(it)) }
        }
        is JsonPrimitive -> if (element.isString) JsonPrimitive(Redactor.text(element.content)) else element
    }

    private fun encodeEvent(event: RunEvent): JsonElement {
        if (event is RunEvent.Media) {
            return buildJsonObject {
                put("type", "media")
                put("atMs", event.atMs)
                put("mediaId", event.mediaId)
                put("step", event.step)
            }
        }
        return redact(RunEvent.json.encodeToJsonElement(RunEvent.serializer(), event))
    }
}
