package com.shlok.ezer.core.remote

import com.shlok.ezer.core.run.record.Redactor
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSummary
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object RunRecordExport {
    const val FORMAT = 1

    
    val RUN_ID = Regex("""\d{8}-\d{6}-[a-z0-9]{6}""")

    
    private val JSON_TEXT = setOf("argsJson", "resultJson", "detailJson")

    data class Payload(val json: JsonObject, val jsonl: String)

    fun of(record: RunExportRecord): Payload {
        val events = record.events.map { event ->
            if (event is RunEvent.Media) buildJsonObject {
                put("type", "media"); put("atMs", event.atMs); put("mediaId", event.mediaId); put("step", event.step)
            } else redact(RunEvent.json.parseToJsonElement(RunEvent.encode(event)))
        }
        val summary = record.summary?.let { redact(RunEvent.json.parseToJsonElement(RunEvent.json.encodeToString(RunSummary.serializer(), it))) }
        val partial = record.summary?.endedAtMs == null && record.events.none { it is RunEvent.TaskEnded }
        val header = buildJsonObject {
            put("exportFormat", FORMAT)
            put("partial", partial)
            put("includesScreenshots", false)
            putNullable("task_id", record.taskId)
            putNullable("conversation_id", record.conversationId)
            putNullable("run_id", record.runId)
            put("run", summary ?: JsonNull)
        }
        val json = JsonObject(header + ("events" to JsonArray(events)))
        val jsonl = buildString {
            append(header.toString())
            append('\n')
            events.forEach {
                append(it.toString())
                append('\n')
            }
        }
        return Payload(json, jsonl)
    }

    
    fun redact(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.mapValues { (key, value) ->
            if (key in JSON_TEXT && value is JsonPrimitive && value.isString) JsonPrimitive(Redactor.pageData(value.content))
            else redact(value)
        })
        is JsonArray -> JsonArray(element.map(::redact))
        is JsonPrimitive -> if (element.isString) JsonPrimitive(Redactor.text(element.content)) else element
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putNullable(key: String, value: String?) {
        if (value == null) put(key, JsonNull) else put(key, value)
    }
}

interface RunExportSource {
    fun scope(owner: String): RunExportSource = this
    fun load(id: String): RunExportLookup
}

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
    init { require((runId == null) == (summary == null)) }
}
